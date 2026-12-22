package io.saasforge.credential.core.oauth.model;

import io.saasforge.credential.core.model.CredentialValues;

import java.util.Locale;
import java.util.Objects;
import java.util.Set;

public sealed interface OAuthTokenResponse permits OAuthTokenResponse.Success, OAuthTokenResponse.Failure {
    long MAX_EXPIRY_SECONDS = 366L * 24 * 60 * 60;

    record Success(String accessToken, String refreshToken, Long expiresIn, Set<String> scopes,
            Long refreshExpiresIn) implements OAuthTokenResponse {
        public Success {
            CredentialValues.text(accessToken, CredentialValues.MAX_MATERIAL_BYTES);
            if (!accessToken.matches("[A-Za-z0-9._~+/-]+=*")) throw invalid();
            if (refreshToken != null) {
                CredentialValues.text(refreshToken, CredentialValues.MAX_MATERIAL_BYTES);
                if (refreshToken.chars().anyMatch(Character::isISOControl)) throw invalid();
            }
            expiry(expiresIn);
            expiry(refreshExpiresIn);
            if (scopes != null) scopes = OAuthScopes.validated(scopes);
        }
        @Override public String toString() { return "OAuthTokenResponse.Success[REDACTED]"; }
    }

    record Failure(Error error) implements OAuthTokenResponse {
        public Failure { Objects.requireNonNull(error); }
    }

    enum Error {
        INVALID_REQUEST, INVALID_CLIENT, INVALID_GRANT, UNAUTHORIZED_CLIENT, UNSUPPORTED_GRANT_TYPE,
        INVALID_SCOPE, INVALID_TARGET, TEMPORARILY_UNAVAILABLE, SERVER_ERROR, OTHER;

        public static Error fromWire(String value) {
            if (value == null || value.length() > 128) throw invalid();
            return switch (value) {
                case "invalid_request" -> INVALID_REQUEST;
                case "invalid_client" -> INVALID_CLIENT;
                case "invalid_grant" -> INVALID_GRANT;
                case "unauthorized_client" -> UNAUTHORIZED_CLIENT;
                case "unsupported_grant_type" -> UNSUPPORTED_GRANT_TYPE;
                case "invalid_scope" -> INVALID_SCOPE;
                case "invalid_target" -> INVALID_TARGET;
                case "temporarily_unavailable" -> TEMPORARILY_UNAVAILABLE;
                case "server_error" -> SERVER_ERROR;
                default -> OTHER;
            };
        }
        public String safeCode() { return "OAUTH_" + name().toUpperCase(Locale.ROOT); }
    }

    private static void expiry(Long value) {
        if (value != null && (value <= 0 || value > MAX_EXPIRY_SECONDS)) throw invalid();
    }
    private static IllegalArgumentException invalid() { return new IllegalArgumentException("OAUTH_TOKEN_RESPONSE_INVALID"); }
}
