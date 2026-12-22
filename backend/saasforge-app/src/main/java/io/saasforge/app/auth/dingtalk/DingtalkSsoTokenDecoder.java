package io.saasforge.app.auth.dingtalk;

import io.saasforge.app.auth.token.AuthTokenException;
import io.saasforge.common.json.JsonContractSupport;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.time.Clock;
import java.time.Instant;
import java.util.Base64;
import java.util.Objects;

/** Decodes company JWT claims without verifying their signature or issuer. */
public final class DingtalkSsoTokenDecoder {
    private final Clock clock;
    private final ObjectMapper json = JsonContractSupport.strictMapper();

    public DingtalkSsoTokenDecoder(Clock clock) {
        this.clock = Objects.requireNonNull(clock);
    }

    public DecodedDingtalkIdentity decode(String accessToken, DingtalkSsoPolicy policy) {
        try {
            Objects.requireNonNull(policy);
            if (accessToken == null || accessToken.length() > 8192) {
                throw invalid();
            }
            var parts = accessToken.split("\\.", -1);
            if (parts.length != 3 || parts[0].length() > 1024 || parts[1].length() > 6500
                    || !parts[0].matches("[A-Za-z0-9_-]+") || !parts[1].matches("[A-Za-z0-9_-]+")
                    || !parts[2].matches("[A-Za-z0-9_-]*")) {
                throw invalid();
            }
            if (!read(parts[0], 512).isObject()) {
                throw invalid();
            }
            var payload = read(parts[1], 4096);
            if (!payload.isObject()) {
                throw invalid();
            }
            var expiry = payload.get("exp");
            if (expiry == null || !expiry.isIntegralNumber() || !expiry.canConvertToLong() || expiry.longValue() <= 0) {
                throw invalid();
            }
            Instant expiresAt = Instant.ofEpochSecond(expiry.longValue());
            if (!clock.instant().isBefore(expiresAt)) {
                throw invalid();
            }
            var userId = payload.get("userId");
            if (userId == null || !userId.isTextual()) {
                throw invalid();
            }
            return new DecodedDingtalkIdentity(policy.sourceKey(), userId.textValue(), expiresAt);
        } catch (RuntimeException rejected) {
            throw invalid();
        }
    }

    private JsonNode read(String part, int maxBytes) {
        byte[] bytes = Base64.getUrlDecoder().decode(part);
        if (bytes.length > maxBytes || !Base64.getUrlEncoder().withoutPadding().encodeToString(bytes).equals(part)) {
            throw invalid();
        }
        return json.readTree(bytes);
    }

    private static AuthTokenException invalid() {
        return new AuthTokenException("Invalid or expired company SSO token");
    }
}
