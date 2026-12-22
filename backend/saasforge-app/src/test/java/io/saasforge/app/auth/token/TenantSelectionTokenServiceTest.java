package io.saasforge.app.auth.token;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Set;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TenantSelectionTokenServiceTest {

    private static final Instant NOW = Instant.parse("2026-07-07T00:00:00Z");
    private static final String SECRET = "unit-test-secret-with-enough-length";

    private final ObjectMapper objectMapper = new tools.jackson.databind.json.JsonMapper().rebuild().findAndAddModules().build();
    private final AuthProperties properties = new AuthProperties(
            SECRET,
            Duration.ofMinutes(30),
            Duration.ofMinutes(5)
    );
    private final TenantSelectionTokenService tokenService = new TenantSelectionTokenService(
            objectMapper,
            properties,
            Clock.fixed(NOW, ZoneOffset.UTC)
    );

    @Test
    void selectionPreservesExternalAuthorityAndCannotOutliveOriginalCredential() {
        var origin = io.saasforge.authsession.domain.SessionAuthenticationOrigin.externalIdentity("employees", 31L, 2L);
        var deadline = NOW.plusSeconds(30);
        var claims = new TenantSelectionClaims(1001L, 2L, "app-b", "app-b-web", Set.of(1L, 2L), origin, deadline);
        var token = tokenService.issue(claims);
        assertThat(token.expiresAt()).isEqualTo(deadline);
        assertThat(tokenService.parse(token.selectionToken())).isEqualTo(claims);
        var expiredService = new TenantSelectionTokenService(objectMapper, properties, Clock.fixed(deadline, ZoneOffset.UTC));
        assertThatThrownBy(() -> expiredService.parse(token.selectionToken())).isInstanceOf(AuthTokenException.class);
        assertThatThrownBy(() -> tokenService.issue(new TenantSelectionClaims(1001L, 2L, "app-b", "app-b-web", Set.of(1L), origin, NOW)))
                .isInstanceOf(AuthTokenException.class);
    }

    @Test
    void issuesTypedShortLivedTokenWithAppClientAndAllowedTenantClaims() throws Exception {
        TenantSelectionClaims claims = new TenantSelectionClaims(
                1001L,
                2L,
                "app-b",
                "app-b-web",
                Set.of(1L, 2L), io.saasforge.authsession.domain.SessionAuthenticationOrigin.nativeAuthentication(), null
        );
        IssuedTenantSelectionToken token = tokenService.issue(claims);

        assertThat(token.tokenType()).isEqualTo("TENANT_SELECTION");
        assertThat(token.expiresAt()).isEqualTo(NOW.plus(Duration.ofMinutes(5)));
        assertThat(tokenService.parse(token.selectionToken())).isEqualTo(claims);
        assertThat(tokenService.parseUserId(token.selectionToken())).isEqualTo(1001L);

        String payloadPart = token.selectionToken().split("\\.")[1];
        JsonNode payload = objectMapper.readTree(Base64.getUrlDecoder().decode(payloadPart));
        assertThat(payload.path("tokenType").asText()).isEqualTo("TENANT_SELECTION");
        assertThat(payload.path("userId").asLong()).isEqualTo(1001L);
        assertThat(payload.path("appId").asLong()).isEqualTo(2L);
        assertThat(payload.path("appCode").asText()).isEqualTo("app-b");
        assertThat(payload.path("clientCode").asText()).isEqualTo("app-b-web");
        assertThat(payload.path("allowedTenantIds")).extracting(JsonNode::asLong)
                .containsExactlyInAnyOrder(1L, 2L);
        assertThat(objectMapper.treeToValue(payload.path("issuedAt"), Instant.class)).isEqualTo(NOW);
        assertThat(objectMapper.treeToValue(payload.path("expiresAt"), Instant.class))
                .isEqualTo(NOW.plus(Duration.ofMinutes(5)));
    }

    @Test
    void rejectsTamperedAndExpiredSelectionTokens() {
        String token = tokenService.issue(new TenantSelectionClaims(
                1001L, 1L, "platform", "platform-admin-web", Set.of(1L, 2L), io.saasforge.authsession.domain.SessionAuthenticationOrigin.nativeAuthentication(), null
        )).selectionToken();
        String tampered = token.substring(0, token.length() - 1)
                + (token.endsWith("a") ? "b" : "a");
        TenantSelectionTokenService expiredReader = new TenantSelectionTokenService(
                objectMapper,
                properties,
                Clock.fixed(NOW.plus(Duration.ofMinutes(6)), ZoneOffset.UTC)
        );

        assertThatThrownBy(() -> tokenService.parse(tampered))
                .isInstanceOf(AuthTokenException.class)
                .hasMessage("invalid tenant selection token");
        assertThatThrownBy(() -> expiredReader.parse(token))
                .isInstanceOf(AuthTokenException.class)
                .hasMessage("tenant selection token expired");
    }

    @Test
    void rejectsBearerAccessTokenAsSelectionToken() {
        AuthTokenService bearerService = new AuthTokenService(
                objectMapper,
                properties,
                Clock.fixed(NOW, ZoneOffset.UTC)
        );
        String bearerToken = bearerService.issueToken(new SecurityContext(
                new TenantContext(1L, "platform", "PLATFORM", "Platform", 1),
                new io.saasforge.security.AppContext(1L, "app-one", "App One", 0L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 1001L, "Admin", "INTERNAL"),
                Set.of(),
                Set.of(),
                List.of(),
                "trace"
        ).withSessionId(9001L)).accessToken();

        assertThatThrownBy(() -> tokenService.parse(bearerToken))
                .isInstanceOf(AuthTokenException.class)
                .hasMessage("invalid tenant selection token");
    }

    @Test
    void rejectsSignedTokenWithMissingOrInvalidRequiredClaims() throws Exception {
        String missingAllowedTenantIds = signedToken(Map.of(
                "tokenType", "TENANT_SELECTION",
                "userId", 1001L,
                "appId", 1L,
                "appCode", "platform",
                "clientCode", "platform-admin-web",
                "issuedAt", NOW,
                "expiresAt", NOW.plus(Duration.ofMinutes(5))
        ));
        String blankClientCode = signedToken(Map.of(
                "tokenType", "TENANT_SELECTION",
                "userId", 1001L,
                "appId", 1L,
                "appCode", "platform",
                "clientCode", " ",
                "allowedTenantIds", List.of(1L),
                "issuedAt", NOW,
                "expiresAt", NOW.plus(Duration.ofMinutes(5))
        ));

        assertThatThrownBy(() -> tokenService.parse(missingAllowedTenantIds))
                .isInstanceOf(AuthTokenException.class)
                .hasMessage("invalid tenant selection token");
        assertThatThrownBy(() -> tokenService.parse(blankClientCode))
                .isInstanceOf(AuthTokenException.class)
                .hasMessage("invalid tenant selection token");
    }

    private String signedToken(Map<String, Object> payload) throws Exception {
        String header = base64UrlJson(Map.of("alg", "HS256", "typ", "JWT"));
        String payloadPart = base64UrlJson(payload);
        String signingInput = header + "." + payloadPart;
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(SECRET.getBytes(java.nio.charset.StandardCharsets.UTF_8), "HmacSHA256"));
        String signature = Base64.getUrlEncoder().withoutPadding().encodeToString(
                mac.doFinal(signingInput.getBytes(java.nio.charset.StandardCharsets.UTF_8))
        );
        return signingInput + "." + signature;
    }

    private String base64UrlJson(Object value) throws Exception {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(objectMapper.writeValueAsBytes(value));
    }
}
