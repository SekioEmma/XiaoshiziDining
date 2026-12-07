package com.upcpocket.xiaoshizi;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import java.io.IOException;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.xml.sax.SAXException;

class CasControllerTest {
    @Test
    void validatesDirectCasSubjectAndRejectsFailure() throws Exception {
        var success = xml("""
                <cas:authenticationSuccess>
                  <cas:user>test-only-subject</cas:user>
                </cas:authenticationSuccess>
                """);
        assertThat(CasController.parseSubject(success)).isEqualTo("test-only-subject");

        var failure = xml("<cas:authenticationFailure code=\"INVALID_TICKET\"/>");
        assertThatThrownBy(() -> CasController.parseSubject(failure)).isInstanceOf(IOException.class);
    }

    @Test
    void rejectsDoctypeBeforeResolvingAnyEntity() {
        var assertion = """
                <!DOCTYPE cas:serviceResponse [
                  <!ENTITY external SYSTEM "file:///unused-test-only-path">
                ]>
                <cas:serviceResponse xmlns:cas="http://www.yale.edu/tp/cas">
                  <cas:authenticationSuccess><cas:user>&external;</cas:user></cas:authenticationSuccess>
                </cas:serviceResponse>
                """.getBytes(StandardCharsets.UTF_8);
        assertThatThrownBy(() -> CasController.parseSubject(assertion)).isInstanceOf(SAXException.class);
    }

    @Test
    void bindsAuthorizedCallbackToAnAppVerifier() throws Exception {
        var controller = new CasController(
                mock(AuthService.class), new AuthRateLimiter(), true, "https://cas.example.invalid/login",
                "https://cas.example.invalid/serviceValidate", "https://dining.example.invalid/auth/callback",
                Base64.getEncoder().encodeToString(new byte[32]));
        String verifier = "a".repeat(43);
        var digest = MessageDigest.getInstance("SHA-256").digest(verifier.getBytes(StandardCharsets.US_ASCII));
        var challenge = Base64.getUrlEncoder().withoutPadding().encodeToString(digest);

        var data = (Map<?, ?>) controller.start(new CasController.StartRequest(challenge), new MockHttpServletRequest())
                .get("data");
        var flowId = (String) data.get("flowId");
        var loginUrl = URI.create((String) data.get("loginUrl"));
        assertThat(loginUrl.getHost()).isEqualTo("cas.example.invalid");
        assertThat(URLDecoder.decode(loginUrl.getRawQuery(), StandardCharsets.UTF_8))
                .isEqualTo("service=https://dining.example.invalid/auth/callback?state=" + flowId);
        assertThatThrownBy(() -> controller.exchange(new CasController.ExchangeRequest(flowId, "b".repeat(43))))
                .isInstanceOf(ApiException.class);
        assertThat(controller.exchange(new CasController.ExchangeRequest(flowId, verifier)).get("data"))
                .isEqualTo(Map.of("status", "PENDING"));
    }

    private static byte[] xml(String assertion) {
        return ("<cas:serviceResponse xmlns:cas=\"http://www.yale.edu/tp/cas\">" + assertion + "</cas:serviceResponse>")
                .getBytes(StandardCharsets.UTF_8);
    }
}
