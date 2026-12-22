package io.saasforge.app.auth.token;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Instant;
import java.util.Base64;
import java.util.Map;
import java.util.Objects;

public class AuthTokenService {

    private static final Logger log = LoggerFactory.getLogger(AuthTokenService.class);

    private static final String TOKEN_TYPE = "Bearer";
    private static final Base64.Encoder BASE64_URL_ENCODER = Base64.getUrlEncoder().withoutPadding();
    private static final Base64.Decoder BASE64_URL_DECODER = Base64.getUrlDecoder();

    private final ObjectMapper objectMapper;
    private final AuthProperties properties;
    private final Clock clock;

    public AuthTokenService(ObjectMapper objectMapper, AuthProperties properties, Clock clock) {
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper must not be null");
        this.properties = Objects.requireNonNull(properties, "properties must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    public IssuedAuthToken issueToken(SecurityContext context) {
        Objects.requireNonNull(context, "context must not be null");
        if (context.sessionId() == null) {
            throw new AuthTokenException("auth token sessionId required");
        }
        Instant issuedAt = clock.instant();
        Instant expiresAt = issuedAt.plus(properties.tokenTtl());
        AuthTokenPayload payload = new AuthTokenPayload(
                context.appId(),
                context.appCode(),
                context.tenantId(),
                context.actor().actorType(),
                context.actor().actorId(),
                context.sessionId(),
                issuedAt,
                expiresAt
        );
        String headerPart = base64UrlJson(Map.of("alg", "HS256", "typ", "JWT"));
        String payloadPart = base64UrlJson(payload);
        String signingInput = headerPart + "." + payloadPart;
        log.info("authTokenIssued appId={} tenantId={} principalType={} principalId={} sessionId={} expiresAt={}",
                context.appId(), context.tenantId(), context.actor().actorType(),
                context.actor().actorId(), context.sessionId(), expiresAt);
        return new IssuedAuthToken(TOKEN_TYPE, signingInput + "." + sign(signingInput), expiresAt);
    }

    public AccessTokenClaims parse(String token) {
        if (token == null || token.isBlank()) {
            log.warn("authTokenParseFailed reason=missing");
            throw new AuthTokenException("invalid auth token");
        }
        String[] parts = token.split("\\.");
        if (parts.length != 3) {
            log.warn("authTokenParseFailed reason=malformed");
            throw new AuthTokenException("invalid auth token");
        }
        String signingInput = parts[0] + "." + parts[1];
        if (!MessageDigest.isEqual(sign(signingInput).getBytes(StandardCharsets.UTF_8), parts[2].getBytes(StandardCharsets.UTF_8))) {
            log.warn("authTokenParseFailed reason=bad_signature");
            throw new AuthTokenException("invalid auth token");
        }
        AuthTokenPayload payload;
        try {
            payload = readPayload(parts[1]);
        } catch (AuthTokenException exception) {
            log.warn("authTokenParseFailed reason=invalid_payload");
            throw exception;
        }
        if (!payload.expiresAt().isAfter(clock.instant())) {
            log.warn("authTokenParseFailed reason=expired appId={} tenantId={} principalType={} principalId={} sessionId={} expiresAt={}",
                    payload.appId(), payload.tenantId(), payload.principalType(), payload.principalId(),
                    payload.sessionId(), payload.expiresAt());
            throw new AuthTokenException("auth token expired");
        }
        log.debug("authTokenParsed appId={} tenantId={} principalType={} principalId={} sessionId={} expiresAt={}",
                payload.appId(), payload.tenantId(), payload.principalType(), payload.principalId(),
                payload.sessionId(), payload.expiresAt());
        return payload.toClaims();
    }

    private String base64UrlJson(Object value) {
        try {
            return BASE64_URL_ENCODER.encodeToString(objectMapper.writeValueAsBytes(value));
        } catch (JacksonException ex) {
            throw new IllegalStateException("failed to serialize auth token", ex);
        }
    }

    private AuthTokenPayload readPayload(String payloadPart) {
        try {
            byte[] json = BASE64_URL_DECODER.decode(payloadPart);
            return objectMapper.readValue(json, AuthTokenPayload.class);
        } catch (RuntimeException ex) {
            throw new AuthTokenException("invalid auth token", ex);
        }
    }

    private String sign(String signingInput) {
        return io.saasforge.common.crypto.HmacSha256Signatures.signBase64Url(
                properties.tokenSecret().getBytes(StandardCharsets.UTF_8), signingInput);
    }

    private record AuthTokenPayload(
            Long appId,
            String appCode,
            Long tenantId,
            PrincipalType principalType,
            Long principalId,
            Long sessionId,
            Instant issuedAt,
            Instant expiresAt
    ) {
        AuthTokenPayload {
            Objects.requireNonNull(appId, "appId must not be null");
            Objects.requireNonNull(appCode, "appCode must not be null");
            Objects.requireNonNull(tenantId, "tenantId must not be null");
            Objects.requireNonNull(principalType, "principalType must not be null");
            Objects.requireNonNull(principalId, "principalId must not be null");
            Objects.requireNonNull(sessionId, "sessionId must not be null");
            Objects.requireNonNull(issuedAt, "issuedAt must not be null");
            Objects.requireNonNull(expiresAt, "expiresAt must not be null");
        }

        private AccessTokenClaims toClaims() {
            return new AccessTokenClaims(
                    appId,
                    appCode,
                    tenantId,
                    principalType,
                    principalId,
                    sessionId,
                    issuedAt,
                    expiresAt
            );
        }
    }
}
