package com.upcpocket.xiaoshizi.identity;

import com.upcpocket.xiaoshizi.api.ApiException;
import com.upcpocket.xiaoshizi.api.RequestRateLimiter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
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
        assertThat(CasTicketValidator.parseSubject(success)).isEqualTo("test-only-subject");

        var failure = xml("<cas:authenticationFailure code=\"INVALID_TICKET\"/>");
        assertThatThrownBy(() -> CasTicketValidator.parseSubject(failure)).isInstanceOf(IOException.class);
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
        assertThatThrownBy(() -> CasTicketValidator.parseSubject(assertion)).isInstanceOf(SAXException.class);
    }

    @Test
    void bindsAuthorizedCallbackToAnAppVerifier() throws Exception {
        var controller = new CasController(
                mock(SchoolSessionIssuer.class), mock(CasTicketValidator.class), new RequestRateLimiter(), true, "https://cas.example.invalid/login",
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

    @Test
    void issuesDiningSessionOnlyAfterVerifiedCallbackAndMatchingVerifier() throws Exception {
        var issuer = mock(SchoolSessionIssuer.class);
        var tickets = mock(CasTicketValidator.class);
        var validator = URI.create("https://cas.example.invalid/serviceValidate");
        var callback = "https://dining.example.invalid/auth/callback";
        var controller = new CasController(issuer, tickets, new RequestRateLimiter(), true,
                "https://cas.example.invalid/login", validator.toString(), callback,
                Base64.getEncoder().encodeToString(new byte[32]));
        String verifier = "c".repeat(43);
        String challenge = Base64.getUrlEncoder().withoutPadding().encodeToString(
                MessageDigest.getInstance("SHA-256").digest(verifier.getBytes(StandardCharsets.US_ASCII)));
        var started = (Map<?, ?>) controller.start(new CasController.StartRequest(challenge),
                new MockHttpServletRequest()).get("data");
        String flowId = (String) started.get("flowId");
        when(tickets.validatedSubject(validator, callback + "?state=" + flowId, "ST-test-only"))
                .thenReturn("local-synthetic-cas-subject");
        when(issuer.issueForVerifiedCas(anyString())).thenReturn(Map.of("accessToken", "fake-dining-token"));

        var request = new MockHttpServletRequest();
        request.setParameter("state", flowId);
        request.setParameter("ticket", "ST-test-only");
        assertThat(controller.callback(request).getStatusCode().value()).isEqualTo(200);
        assertThatThrownBy(() -> controller.exchange(new CasController.ExchangeRequest(flowId, "x".repeat(43))))
                .isInstanceOf(ApiException.class);
        verifyNoInteractions(issuer);
        assertThat(controller.exchange(new CasController.ExchangeRequest(flowId, verifier)).get("data"))
                .isEqualTo(Map.of("status", "COMPLETE", "session", Map.of("accessToken", "fake-dining-token")));
        var keyedSubject = ArgumentCaptor.forClass(String.class);
        verify(issuer).issueForVerifiedCas(keyedSubject.capture());
        assertThat(keyedSubject.getValue()).matches("[a-f0-9]{64}");
        assertThatThrownBy(() -> controller.exchange(new CasController.ExchangeRequest(flowId, verifier)))
                .isInstanceOf(ApiException.class);
    }

    private static byte[] xml(String assertion) {
        return ("<cas:serviceResponse xmlns:cas=\"http://www.yale.edu/tp/cas\">" + assertion + "</cas:serviceResponse>")
                .getBytes(StandardCharsets.UTF_8);
    }
}
