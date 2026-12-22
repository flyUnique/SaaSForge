package io.saasforge.app.auth.dingtalk;

import io.saasforge.app.auth.client.AppClientContext;
import io.saasforge.app.auth.token.AuthTokenException;
import io.saasforge.authsession.domain.RefreshClientType;
import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.iam.core.directory.DirectorySourceKey;
import io.saasforge.security.AppContext;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DingtalkSsoTokenDecoderTest {
    private static final Instant NOW = Instant.parse("2026-10-14T00:00:00Z");
    private final DingtalkSsoTokenDecoder decoder = new DingtalkSsoTokenDecoder(Clock.fixed(NOW, ZoneOffset.UTC));
    private final DingtalkSsoPolicy policy = policy(new DirectorySourceKey("employees", "company-a"));

    @Test
    void readsUserIdWithoutSignatureVerificationOrIssuerClaims() {
        String payload = encode("{\"userId\":\"-101\",\"exp\":" + NOW.plusSeconds(60).getEpochSecond() + "}");
        String token = encode("{\"alg\":\"none\",\"typ\":\"JWT\"}") + "." + payload + ".";
        var decoded = decoder.decode(token, policy);
        assertThat(decoded.externalUuid()).isEqualTo("-101");
        assertThat(decoded.sourceKey()).isEqualTo(policy.sourceKey());
        assertThat(decoded.expiresAt()).isEqualTo(NOW.plusSeconds(60));
    }

    @Test
    void acceptsChangedPayloadsAndSignaturesWithoutSelectingAnAlgorithmOrIssuer() throws Exception {
        for (String algorithm : List.of("HS256", "none", "HS512", "RS256")) {
            var payload = new HashMap<>(payload("-102", NOW.plusSeconds(60).getEpochSecond()));
            payload.put("iss", "unverified-issuer");
            payload.put("gsId", "unverified-company");
            String token = token(algorithm, payload);
            assertThat(decoder.decode(token, policy).externalUuid()).isEqualTo("-102");
            assertThat(decoder.decode(token.substring(0, token.lastIndexOf('.') + 1), policy).externalUuid()).isEqualTo("-102");
        }
    }

    @Test
    void rejectsNumericOrNoncanonicalUserIdAndInvalidOrExpiredExpiry() throws Exception {
        for (Object uuid : List.of(-101, "-01", " 1", "+1", "", "01", "1".repeat(81))) {
            String token = token("HS256", payload(uuid, NOW.plusSeconds(60).getEpochSecond()));
            assertThatThrownBy(() -> decoder.decode(token, policy)).isInstanceOf(AuthTokenException.class);
        }
        for (Object expiry : List.of("1791955580", 1.25, -1, NOW.getEpochSecond(), new java.math.BigInteger("999999999999999999999999"))) {
            String token = token("HS256", payload("-101", expiry));
            assertThatThrownBy(() -> decoder.decode(token, policy)).isInstanceOf(AuthTokenException.class);
        }
        for (var payload : List.of(Map.of("userId", "-101"), Map.of("exp", NOW.plusSeconds(60).getEpochSecond()))) {
            String token = token("HS256", payload);
            assertThatThrownBy(() -> decoder.decode(token, policy)).isInstanceOf(AuthTokenException.class);
        }
    }

    @Test
    void rejectsMalformedAmbiguousOrOversizedTokens() {
        String header = encode("{\"alg\":\"HS256\"}");
        String payload = encode("{\"userId\":\"-101\",\"exp\":" + NOW.plusSeconds(60).getEpochSecond() + "}");
        for (String token : List.of("", header + "." + payload, header + "." + payload + ".sig.extra", header + "." + payload + ".!",
                header + "." + encode("[]") + ".sig", encode("[]") + "." + payload + ".sig",
                header + "." + encode("{\"userId\":\"-101\",\"userId\":\"-102\",\"exp\":" + NOW.plusSeconds(60).getEpochSecond() + "}") + ".sig",
                header + "." + encode("{") + ".sig", "x".repeat(8193))) {
            assertThatThrownBy(() -> decoder.decode(token, policy)).isInstanceOf(AuthTokenException.class);
        }
        assertThatThrownBy(() -> decoder.decode(null, policy)).isInstanceOf(AuthTokenException.class);
    }

    @Test
    void ignoresClientSuppliedScopeAndRolesWhileKeepingLargeExternalUuidStrings() throws Exception {
        var payload = new HashMap<>(payload("-1234567890123456789012345", NOW.plusSeconds(60).getEpochSecond()));
        payload.put("phone", "synthetic-phone");
        payload.put("userName", "unused-name");
        payload.put("tenantId", "2");
        payload.put("appId", "2");
        payload.put("sourceCode", "other-source");
        payload.put("roles", List.of("SUPER_ADMIN"));
        var decoded = decoder.decode(token("HS256", payload), policy);
        assertThat(decoded.externalUuid()).isEqualTo("-1234567890123456789012345");
        assertThat(decoded.sourceKey()).isEqualTo(policy.sourceKey());
    }

    @Test
    void selectsDirectoryScopeOnlyByRegisteredAppAndClient() {
        var other = new DingtalkSsoPolicy(2L, 2L, "tenant-b", "tenant-b-dingtalk", "admin-b-web", new DirectorySourceKey("employees-b", "company-b"),
                policy.scanPageUri(), policy.callbackBaseUri(), policy.frontendCallbackUri(), policy.channel(), policy.externalAppId());
        var registry = new DingtalkSsoPolicyRegistry(List.of(policy, other));
        assertThat(registry.entries(2L, "admin-b-web")).singleElement().extracting(DingtalkSsoPolicy::sourceKey)
                .isEqualTo(other.sourceKey());
        assertThat(registry.find(2L, "platform-admin-web")).isEmpty();
        assertThatThrownBy(() -> new DingtalkSsoPolicyRegistry(List.of(policy, policy))).isInstanceOf(IllegalArgumentException.class);
        var app = new AppContext(1L, "platform", "Platform", 0L);
        assertThat(registry.find(new AppClientContext(app, "platform-admin-web", RefreshClientType.BUSINESS_WEB))).contains(policy);
        assertThat(registry.find(new AppClientContext(app, "platform-admin-web", RefreshClientType.MINIAPP))).isEmpty();
    }

    static DingtalkSsoPolicy policy(DirectorySourceKey source) {
        return new DingtalkSsoPolicy(1L, 1L, "tenant-a", "tenant-a-dingtalk", "platform-admin-web", source,
                URI.create("https://sso.example.test/login-ding.html#/login"), URI.create("https://api.example.test/"),
                URI.create("https://web.example.test/login/external/dingtalk/callback"), "saasforge", "synthetic-external-app");
    }

    static Map<String, Object> payload(Object uuid, Object expiry) {
        return Map.of("userId", uuid, "exp", expiry);
    }

    static String token(String algorithm, Map<String, ?> payload) throws Exception {
        var mapper = JsonContractSupport.strictMapper();
        return encode(mapper.writeValueAsString(Map.of("alg", algorithm, "typ", "JWT"))) + "."
                + encode(mapper.writeValueAsString(payload)) + ".ignored-signature";
    }

    private static String encode(String json) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(json.getBytes(StandardCharsets.UTF_8));
    }
}
