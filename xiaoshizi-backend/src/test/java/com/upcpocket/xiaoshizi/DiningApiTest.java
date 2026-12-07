package com.upcpocket.xiaoshizi;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:xsz-acceptance;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE",
        "xiaoshizi.demo-catalog=true",
        "xiaoshizi.local-registration=true"
})
@AutoConfigureMockMvc
class DiningApiTest {
    private static final String API = "/api/xiaoshizi/v1";
    private static final String REVIEWS = API + "/food/stalls/tdw_hcy_f1_w01/reviews";

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate database;

    @Test
    void submitsOneScorePerUserAndReturnsServerAggregatesUntilOwnerDeletes() throws Exception {
        JsonNode author = register("test_author");
        JsonNode viewer = register("test_viewer");
        String body = """
                {"rating":4,"content":"本地联调","tags":["清淡"]}
                """;
        mvc.perform(post(REVIEWS).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isUnauthorized());
        var posted = mvc.perform(post(REVIEWS).header(HttpHeaders.AUTHORIZATION, bearer(author))
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.rating").value(4))
                .andReturn();
        String reviewPath = API + "/food/reviews/" + json.readTree(posted.getResponse().getContentAsByteArray())
                .path("data").path("id").asText();
        mvc.perform(post(REVIEWS).header(HttpHeaders.AUTHORIZATION, bearer(author))
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("ALREADY_REVIEWED"));
        mvc.perform(get(API + "/food/stalls").param("q", "HCY-1-01"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].reviewCount").value(1))
                .andExpect(jsonPath("$.data.items[0].averageRating").value(4))
                .andExpect(jsonPath("$.data.items[0].topTags[0]").value("清淡"));

        mvc.perform(put(reviewPath + "/like").header(HttpHeaders.AUTHORIZATION, bearer(viewer)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.likeCount").value(1));
        mvc.perform(put(reviewPath + "/like").header(HttpHeaders.AUTHORIZATION, bearer(viewer)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.likeCount").value(1));
        mvc.perform(get(REVIEWS).param("sort", "MOST_LIKED").header(HttpHeaders.AUTHORIZATION, bearer(viewer)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].isLiked").value(true));
        mvc.perform(delete(reviewPath).header(HttpHeaders.AUTHORIZATION, bearer(viewer)))
                .andExpect(status().isForbidden());
        mvc.perform(delete(reviewPath).header(HttpHeaders.AUTHORIZATION, bearer(author)))
                .andExpect(status().isOk());
        mvc.perform(get(API + "/food/stalls").param("q", "HCY-1-01"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].reviewCount").value(0))
                .andExpect(jsonPath("$.data.items[0].averageRating").value(org.hamcrest.Matchers.nullValue()));
    }

    @Test
    void logoutRevokesRefreshAfterAccessExpiresAndProtectsOtherSessions() throws Exception {
        JsonNode first = register("logout_first");
        JsonNode second = register("logout_second");
        String secondRefreshBody = refreshBody(second);

        mvc.perform(post(API + "/auth/logout").header(HttpHeaders.AUTHORIZATION, bearer(first))
                        .contentType(MediaType.APPLICATION_JSON).content(secondRefreshBody))
                .andExpect(status().isOk());
        var rotated = mvc.perform(post(API + "/auth/refresh")
                        .contentType(MediaType.APPLICATION_JSON).content(secondRefreshBody))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode current = json.readTree(rotated.getResponse().getContentAsByteArray()).path("data");

        database.update("UPDATE xsz_sessions SET access_expiry_ms = 0 WHERE user_id = ?",
                current.path("user").path("id").asText());
        mvc.perform(post(API + "/auth/logout").header(HttpHeaders.AUTHORIZATION, bearer(current))
                        .contentType(MediaType.APPLICATION_JSON).content(refreshBody(current)))
                .andExpect(status().isOk());
        mvc.perform(post(API + "/auth/refresh")
                        .contentType(MediaType.APPLICATION_JSON).content(refreshBody(current)))
                .andExpect(status().isUnauthorized());
        mvc.perform(get(API + "/users/me").header(HttpHeaders.AUTHORIZATION, bearer(first)))
                .andExpect(status().isOk());
    }

    @Test
    void preservesPublicApiContractAndUsesOneServerRequestIdForSuccessAndFailure() throws Exception {
        var catalog = mvc.perform(get(API + "/food/catalog").header("X-Request-Id", "external-id"))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.data.demo").value(true))
                .andExpect(jsonPath("$.data.stalls.length()").value(210))
                .andReturn().getResponse();
        assertThat(catalog.getHeader("X-Request-Id")).isNotEqualTo("external-id")
                .isEqualTo(json.readTree(catalog.getContentAsByteArray()).path("requestId").asText());

        var unauthorized = mvc.perform(get(REVIEWS).header(HttpHeaders.AUTHORIZATION, "Bearer not-a-dining-session"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("UNAUTHORIZED"))
                .andReturn().getResponse();
        assertThat(unauthorized.getHeader("X-Request-Id")).isNotEqualTo(catalog.getHeader("X-Request-Id"))
                .isEqualTo(json.readTree(unauthorized.getContentAsByteArray()).path("requestId").asText());
    }

    @Test
    void disabledCasPreservesTheExistingResponseWithoutContactingAnyProvider() throws Exception {
        mvc.perform(post(API + "/auth/cas/start").contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("challenge", "a".repeat(43)))))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.error.code").value("CAS_DISABLED"));
    }

    private JsonNode register(String username) throws Exception {
        String body = json.writeValueAsString(Map.of("username", username, "password", "local-test-password"));
        var result = mvc.perform(post(API + "/auth/register").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated())
                .andReturn();
        return json.readTree(result.getResponse().getContentAsByteArray()).path("data");
    }

    private String refreshBody(JsonNode session) throws Exception {
        return json.writeValueAsString(Map.of("refreshToken", session.path("refreshToken").asText()));
    }

    private static String bearer(JsonNode session) {
        return "Bearer " + session.path("accessToken").asText();
    }
}
