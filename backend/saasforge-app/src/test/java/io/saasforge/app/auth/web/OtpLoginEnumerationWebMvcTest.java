package io.saasforge.app.auth.web;

import tools.jackson.databind.JsonNode;
import io.saasforge.app.auth.client.AppClientContext;
import io.saasforge.app.auth.client.AppClientResolver;
import io.saasforge.app.web.AbstractWebMvcSliceTest;
import io.saasforge.authsession.domain.RefreshClientType;
import io.saasforge.error.ErrorType;
import io.saasforge.iam.application.IamOtpLoginCandidate;
import io.saasforge.iam.application.IamOtpLoginChannel;
import io.saasforge.security.AppContext;
import io.saasforge.verification.application.VerificationApplicationService;
import io.saasforge.verification.application.VerificationException;
import io.saasforge.verification.application.result.VerificationChallengeResult;
import io.saasforge.verification.domain.VerificationChannel;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;

import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anySet;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(
        controllers = AuthController.class,
        properties = {
                "saasforge.auth.token-secret=otp-enumeration-token-secret-with-at-least-32-bytes",
                "saasforge.auth.token-ttl=30m",
                "saasforge.auth.otp-login-secret=otp-enumeration-attempt-secret-with-at-least-32-bytes"
        }
)
class OtpLoginEnumerationWebMvcTest extends AbstractWebMvcSliceTest {

    @MockitoBean
    private VerificationApplicationService verificationApplicationService;

    @MockitoBean
    private AppClientResolver appClientResolver;

    @BeforeEach
    void resolveRegisteredAdminClient() {
        when(appClientResolver.resolve(any(), anySet(), nullable(String.class))).thenReturn(new AppClientContext(
                new AppContext(1L, "app-one", "App One", 0L),
                "platform-admin-web",
                RefreshClientType.ADMIN_WEB
        ));
    }

    @Test
    void adminCandidateAndMissingAccountHaveEquivalentRepeatedStartAndWrongCodeContracts() throws Exception {
        Instant expiresAt = Instant.now().plusSeconds(600);
        when(authenticationService.findOtpLoginCandidate(IamOtpLoginChannel.EMAIL, "known@example.com"))
                .thenReturn(Optional.of(new IamOtpLoginCandidate(
                        1001L,
                        IamOtpLoginChannel.EMAIL,
                        "known@example.com"
                )));
        when(authenticationService.findOtpLoginCandidate(IamOtpLoginChannel.EMAIL, "missing@example.com"))
                .thenReturn(Optional.empty());
        when(verificationApplicationService.createChallenge(any()))
                .thenReturn(new VerificationChallengeResult(
                        7001L,
                        VerificationChannel.EMAIL,
                        "k***@example.com",
                        expiresAt
                ))
                .thenThrow(sendLimitExceeded());
        when(authenticationService.findOtpLoginCandidateById(1001L, IamOtpLoginChannel.EMAIL))
                .thenReturn(Optional.of(new IamOtpLoginCandidate(
                        1001L,
                        IamOtpLoginChannel.EMAIL,
                        "known@example.com"
                )));
        when(verificationApplicationService.verifyChallenge(any())).thenThrow(VerificationException.codeInvalid());

        JsonNode firstCandidate = start("/api/v1/auth/login-verifications", "known@example.com");
        JsonNode repeatedCandidate = start("/api/v1/auth/login-verifications", "known@example.com");
        start("/api/v1/auth/login-verifications", "missing@example.com");
        JsonNode repeatedMissing = start("/api/v1/auth/login-verifications", "missing@example.com");

        assertEquivalentStartContracts(repeatedCandidate, repeatedMissing);
        assertEquivalentFailureContracts(
                complete("/api/v1/auth/otp-login", firstCandidate.path("data").path("loginAttemptToken").asText()),
                complete("/api/v1/auth/otp-login", repeatedMissing.path("data").path("loginAttemptToken").asText())
        );
    }

    private JsonNode start(String path, String account) throws Exception {
        String clientCode = clientCode(path);
        MvcResult result = mockMvc.perform(post(path)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "account": "%s",
                                  "channel": "EMAIL",
                                  "deviceId": "browser-1",
                                  "clientCode": "%s"
                                }
                                """.formatted(account, clientCode)))
                .andExpect(status().isOk())
                .andReturn();
        return objectMapper.readTree(result.getResponse().getContentAsString());
    }

    private JsonNode complete(String path, String token) throws Exception {
        String clientCode = clientCode(path);
        MvcResult result = mockMvc.perform(post(path)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "loginAttemptToken": "%s",
                                  "code": "000000",
                                  "clientCode": "%s"
                                }
                                """.formatted(token, clientCode)))
                .andReturn();
        return objectMapper.readTree(result.getResponse().getContentAsString());
    }

    private static void assertEquivalentStartContracts(JsonNode candidate, JsonNode missing) {
        assertThat(candidate.path("success")).isEqualTo(missing.path("success"));
        assertThat(candidate.path("code")).isEqualTo(missing.path("code"));
        assertThat(candidate.path("data").path("recipientMask").asText()).isEqualTo("***");
        assertThat(fieldNames(candidate.path("data")))
                .containsExactlyInAnyOrderElementsOf(fieldNames(missing.path("data")));
        assertThat(candidate.path("data").has("challengeId")).isFalse();
        assertThat(candidate.path("data").has("loginAllowed")).isFalse();
    }

    private static void assertEquivalentFailureContracts(JsonNode candidate, JsonNode missing) {
        assertThat(candidate.path("success")).isEqualTo(missing.path("success"));
        assertThat(candidate.path("code").asText()).isEqualTo("OTP_LOGIN_INVALID");
        assertThat(candidate.path("code")).isEqualTo(missing.path("code"));
        assertThat(candidate.path("message")).isEqualTo(missing.path("message"));
        assertThat(candidate.path("data")).isEqualTo(missing.path("data"));
    }

    private static Set<String> fieldNames(JsonNode node) {
        Set<String> names = new LinkedHashSet<>();
        node.propertyNames().iterator().forEachRemaining(names::add);
        return names;
    }

    private static String clientCode(String path) {
        return path.startsWith("/api/v1/customer/") ? "app-a-miniapp" : "platform-admin-web";
    }

    private static VerificationException sendLimitExceeded() {
        return new VerificationException(
                ErrorType.BUSINESS,
                "VERIFICATION_EMAIL_SEND_LIMIT_EXCEEDED",
                "email send limit exceeded"
        );
    }

}
