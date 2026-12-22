package io.saasforge.app.auth.token;

import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityDataScope;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AuthTokenServiceTest {

    private final Clock clock = Clock.fixed(Instant.parse("2026-07-07T00:00:00Z"), ZoneOffset.UTC);
    private final ObjectMapper objectMapper = new tools.jackson.databind.json.JsonMapper().rebuild().findAndAddModules().build();
    private final AuthTokenService tokenService = new AuthTokenService(
            objectMapper,
            new AuthProperties("unit-test-secret-with-enough-length", Duration.ofMinutes(30)),
            clock
    );

    @Test
    void issuesCompactSignedTokenAndParsesOnlyIdentityClaims() throws Exception {
        SecurityContext context = securityContext();

        IssuedAuthToken token = tokenService.issueToken(context);
        AccessTokenClaims claims = tokenService.parse(token.accessToken());
        ObjectNode payload = payloadNode(token.accessToken());

        assertThat(token.tokenType()).isEqualTo("Bearer");
        assertThat(token.expiresAt()).isEqualTo(Instant.parse("2026-07-07T00:30:00Z"));
        assertThat(claims.appId()).isEqualTo(1L);
        assertThat(claims.appCode()).isEqualTo("app-one");
        assertThat(claims.tenantId()).isEqualTo(1L);
        assertThat(claims.principalType()).isEqualTo(PrincipalType.SYS_USER);
        assertThat(claims.principalId()).isEqualTo(1001L);
        assertThat(claims.sessionId()).isEqualTo(9001L);
        assertThat(claims.issuedAt()).isEqualTo(Instant.parse("2026-07-07T00:00:00Z"));
        assertThat(claims.expiresAt()).isEqualTo(Instant.parse("2026-07-07T00:30:00Z"));

        assertThat(payload.has("appId")).isTrue();
        assertThat(payload.has("appCode")).isTrue();
        assertThat(payload.has("tenantId")).isTrue();
        assertThat(payload.has("principalType")).isTrue();
        assertThat(payload.has("principalId")).isTrue();
        assertThat(payload.has("sessionId")).isTrue();
        assertThat(payload.has("issuedAt")).isTrue();
        assertThat(payload.has("expiresAt")).isTrue();
        assertThat(payload.has("tenant")).isFalse();
        assertThat(payload.has("app")).isFalse();
        assertThat(payload.has("tenantIds")).isFalse();
        assertThat(payload.has("principal")).isFalse();
        assertThat(payload.has("roleCodes")).isFalse();
        assertThat(payload.has("permissionCodes")).isFalse();
        assertThat(payload.has("dataScopes")).isFalse();
        assertThat(payload.has("primaryOrgId")).isFalse();
        assertThat(payload.has("orgIds")).isFalse();
        assertThat(payload.has("positionIds")).isFalse();
        assertThat(payload.has("traceId")).isFalse();
    }

    @Test
    void compactTokenDoesNotPreserveAvailableTenantIdsOrPermissions() throws Exception {
        SecurityContext context = new SecurityContext(
                new TenantContext(1L, "platform", "PLATFORM", "平台租户", 1),
                new io.saasforge.security.AppContext(1L, "app-one", "App One", 0L),
                Set.of(1L, 2L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 1001L, "Admin", "INTERNAL"),
                Set.of("ADMIN"),
                Set.of("order:read"),
                List.of(new SecurityDataScope("order:order", DataScopeType.ALL, null)),
                2001L,
                Set.of(2001L),
                Set.of(3001L),
                "trace-1"
        ).withSessionId(9002L);

        ObjectNode payload = payloadNode(tokenService.issueToken(context).accessToken());

        assertThat(payload.has("tenantIds")).isFalse();
        assertThat(payload.has("permissionCodes")).isFalse();
        assertThat(payload.has("roleCodes")).isFalse();
        assertThat(payload.has("orgIds")).isFalse();
    }

    @Test
    void issuedTokenCarriesSessionId() {
        SecurityContext context = securityContext().withSessionId(9001L);

        IssuedAuthToken token = tokenService.issueToken(context);
        AccessTokenClaims restored = tokenService.parse(token.accessToken());

        assertThat(restored.sessionId()).isEqualTo(9001L);
    }

    @Test
    void rejectsTokenIssueWithoutSessionId() {
        assertThatThrownBy(() -> tokenService.issueToken(securityContext().withSessionId(null)))
                .isInstanceOf(AuthTokenException.class)
                .hasMessage("auth token sessionId required");
    }

    @Test
    void rejectsTokenPayloadWithoutAppContext() throws Exception {
        String[] parts = tokenService.issueToken(securityContext()).accessToken().split("\\.");
        ObjectNode payload = (ObjectNode) objectMapper.readTree(Base64.getUrlDecoder().decode(parts[1]));
        payload.remove("appId");
        String payloadPart = Base64.getUrlEncoder()
                .withoutPadding()
                .encodeToString(objectMapper.writeValueAsBytes(payload));
        String signingInput = parts[0] + "." + payloadPart;

        assertThatThrownBy(() -> tokenService.parse(signingInput + "." + sign(signingInput)))
                .isInstanceOf(AuthTokenException.class)
                .hasMessage("invalid auth token");
    }

    @Test
    void rejectsTamperedToken() {
        IssuedAuthToken token = tokenService.issueToken(securityContext());
        String tampered = token.accessToken() + "x";

        assertThatThrownBy(() -> tokenService.parse(tampered))
                .isInstanceOf(AuthTokenException.class)
                .hasMessage("invalid auth token");
    }

    @Test
    void rejectsExpiredToken() {
        AuthTokenService shortLivedService = new AuthTokenService(
                new tools.jackson.databind.json.JsonMapper().rebuild().findAndAddModules().build(),
                new AuthProperties("unit-test-secret-with-enough-length", Duration.ofSeconds(1)),
                Clock.fixed(Instant.parse("2026-07-07T00:00:00Z"), ZoneOffset.UTC)
        );
        String token = shortLivedService.issueToken(securityContext()).accessToken();
        AuthTokenService expiredReader = new AuthTokenService(
                new tools.jackson.databind.json.JsonMapper().rebuild().findAndAddModules().build(),
                new AuthProperties("unit-test-secret-with-enough-length", Duration.ofSeconds(1)),
                Clock.fixed(Instant.parse("2026-07-07T00:00:02Z"), ZoneOffset.UTC)
        );

        assertThatThrownBy(() -> expiredReader.parse(token))
                .isInstanceOf(AuthTokenException.class)
                .hasMessage("auth token expired");
    }

    private SecurityContext securityContext() {
        return new SecurityContext(
                new TenantContext(1L, "platform", "PLATFORM", "平台租户", 1),
                new io.saasforge.security.AppContext(1L, "app-one", "App One", 0L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 1001L, "Admin", "INTERNAL"),
                Set.of("ADMIN"),
                Set.of("order:read"),
                List.of(new SecurityDataScope("order:order", DataScopeType.ALL, null)),
                2001L,
                Set.of(2001L),
                Set.of(3001L),
                "trace-1"
        ).withSessionId(9001L);
    }

    private ObjectNode payloadNode(String token) throws Exception {
        String[] parts = token.split("\\.");
        return (ObjectNode) objectMapper.readTree(Base64.getUrlDecoder().decode(parts[1]));
    }

    private String sign(String signingInput) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(
                "unit-test-secret-with-enough-length".getBytes(StandardCharsets.UTF_8),
                "HmacSHA256"
        ));
        return Base64.getUrlEncoder()
                .withoutPadding()
                .encodeToString(mac.doFinal(signingInput.getBytes(StandardCharsets.UTF_8)));
    }
}
