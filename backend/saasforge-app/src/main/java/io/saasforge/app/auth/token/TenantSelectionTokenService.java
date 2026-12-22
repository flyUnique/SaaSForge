package io.saasforge.app.auth.token;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Instant;
import java.util.Base64;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

public class TenantSelectionTokenService {

    private static final Logger log = LoggerFactory.getLogger(TenantSelectionTokenService.class);

    private static final String TOKEN_TYPE = "TENANT_SELECTION";
    private static final Base64.Encoder BASE64_URL_ENCODER = Base64.getUrlEncoder().withoutPadding();
    private static final Base64.Decoder BASE64_URL_DECODER = Base64.getUrlDecoder();

    private final ObjectMapper objectMapper;
    private final AuthProperties properties;
    private final Clock clock;

    public TenantSelectionTokenService(ObjectMapper objectMapper, AuthProperties properties, Clock clock) {
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper must not be null");
        this.properties = Objects.requireNonNull(properties, "properties must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    public IssuedTenantSelectionToken issue(TenantSelectionClaims claims) {
        Objects.requireNonNull(claims, "claims must not be null");
        Instant issuedAt = clock.instant();
        Instant expiresAt = issuedAt.plus(properties.selectionTokenTtl());
        if (claims.externalCredentialExpiresAt() != null && claims.externalCredentialExpiresAt().isBefore(expiresAt)) {
            expiresAt = claims.externalCredentialExpiresAt();
        }
        if (!issuedAt.isBefore(expiresAt)) { throw invalidToken(); }
        SelectionTokenPayload payload = new SelectionTokenPayload(
                TOKEN_TYPE,
                claims.userId(),
                claims.appId(),
                claims.appCode(),
                claims.clientCode(),
                claims.allowedTenantIds(),
                issuedAt,
                expiresAt, claims.origin(), claims.externalCredentialExpiresAt()
        );
        String headerPart = base64UrlJson(Map.of("alg", "HS256", "typ", "JWT"));
        String payloadPart = base64UrlJson(payload);
        String signingInput = headerPart + "." + payloadPart;
        log.info(
                "tenantSelectionTokenIssued userId={} appId={} clientCode={} expiresAt={}",
                claims.userId(), claims.appId(), claims.clientCode(), expiresAt
        );
        return new IssuedTenantSelectionToken(
                TOKEN_TYPE,
                signingInput + "." + sign(signingInput),
                expiresAt
        );
    }

    public TenantSelectionClaims parse(String token) {
        SelectionTokenPayload payload = parsePayload(token);
        TenantSelectionClaims claims;
        try {
            claims = new TenantSelectionClaims(
                    payload.userId(),
                    payload.appId(),
                    payload.appCode(),
                    payload.clientCode(),
                    payload.allowedTenantIds(), payload.origin(), payload.externalCredentialExpiresAt()
            );
        } catch (IllegalArgumentException exception) {
            log.warn("tenantSelectionTokenParseFailed reason=invalid_payload");
            throw invalidToken();
        }
        if (payload.issuedAt() == null) {
            log.warn("tenantSelectionTokenParseFailed reason=invalid_payload");
            throw invalidToken();
        }
        if (payload.expiresAt() == null || !payload.expiresAt().isAfter(clock.instant())) {
            log.warn("tenantSelectionTokenParseFailed reason=expired userId={} expiresAt={}",
                    claims.userId(), payload.expiresAt());
            throw new AuthTokenException("tenant selection token expired");
        }
        log.info(
                "tenantSelectionTokenParsed userId={} appId={} clientCode={} expiresAt={}",
                claims.userId(), claims.appId(), claims.clientCode(), payload.expiresAt()
        );
        return claims;
    }

    public Long parseUserId(String token) {
        return parse(token).userId();
    }

    private SelectionTokenPayload parsePayload(String token) {
        if (token == null || token.isBlank()) {
            log.warn("tenantSelectionTokenParseFailed reason=missing");
            throw invalidToken();
        }
        String[] parts = token.split("\\.");
        if (parts.length != 3) {
            log.warn("tenantSelectionTokenParseFailed reason=malformed");
            throw invalidToken();
        }
        String signingInput = parts[0] + "." + parts[1];
        if (!MessageDigest.isEqual(
                sign(signingInput).getBytes(StandardCharsets.UTF_8),
                parts[2].getBytes(StandardCharsets.UTF_8)
        )) {
            log.warn("tenantSelectionTokenParseFailed reason=bad_signature");
            throw invalidToken();
        }
        SelectionTokenPayload payload;
        try {
            payload = readPayload(parts[1]);
        } catch (AuthTokenException exception) {
            log.warn("tenantSelectionTokenParseFailed reason=invalid_payload");
            throw exception;
        }
        if (!TOKEN_TYPE.equals(payload.tokenType())) {
            log.warn("tenantSelectionTokenParseFailed reason=invalid_payload");
            throw invalidToken();
        }
        return payload;
    }

    private String base64UrlJson(Object value) {
        try {
            return BASE64_URL_ENCODER.encodeToString(objectMapper.writeValueAsBytes(value));
        } catch (JacksonException exception) {
            throw new IllegalStateException("failed to serialize tenant selection token", exception);
        }
    }

    private SelectionTokenPayload readPayload(String payloadPart) {
        try {
            return objectMapper.readValue(BASE64_URL_DECODER.decode(payloadPart), SelectionTokenPayload.class);
        } catch (RuntimeException exception) {
            throw new AuthTokenException("invalid tenant selection token", exception);
        }
    }

    private String sign(String signingInput) {
        return io.saasforge.common.crypto.HmacSha256Signatures.signBase64Url(
                properties.tokenSecret().getBytes(StandardCharsets.UTF_8), signingInput);
    }

    private static AuthTokenException invalidToken() {
        return new AuthTokenException("invalid tenant selection token");
    }

    private record SelectionTokenPayload(
            String tokenType,
            Long userId,
            Long appId,
            String appCode,
            String clientCode,
            Set<Long> allowedTenantIds,
            Instant issuedAt,
            Instant expiresAt,
            io.saasforge.authsession.domain.SessionAuthenticationOrigin origin,
            Instant externalCredentialExpiresAt
    ) {
    }
}
