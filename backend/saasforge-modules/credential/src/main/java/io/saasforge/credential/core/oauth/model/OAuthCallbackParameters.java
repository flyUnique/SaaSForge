package io.saasforge.credential.core.oauth.model;

import java.net.URI;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Narrow one-time code callback boundary. Provider descriptions/URIs never become stored error details. */
public record OAuthCallbackParameters(String state, String code, String errorCode, String issuer,
        OAuthClientConfiguration.ResponseMode responseMode) {
    private static final Set<String> ALLOWED = Set.of("state", "code", "error", "error_description", "error_uri", "iss");
    private static final Set<String> ERRORS = Set.of("invalid_request", "unauthorized_client", "access_denied", "unsupported_response_type",
            "invalid_scope", "server_error", "temporarily_unavailable", "login_required", "interaction_required", "consent_required");
    public OAuthCallbackParameters {
        OAuthProofs.requireOpaque(state);
        if (responseMode == null || (code == null) == (errorCode == null)) throw invalid();
        if (code != null) OAuthValues.text(code, 8192);
        if (errorCode != null && !errorCode.matches("OAUTH_[A-Z_]{1,80}")) throw invalid();
        if (issuer != null) OAuthValues.endpoint(URI.create(issuer), 512);
    }
    public static OAuthCallbackParameters from(OAuthClientConfiguration.ResponseMode mode, Map<String,List<String>> query,
            Map<String,List<String>> form) {
        try {
            if (mode == null || query == null || form == null) throw invalid();
            if (mode == OAuthClientConfiguration.ResponseMode.QUERY && !form.isEmpty()
                    || mode == OAuthClientConfiguration.ResponseMode.FORM_POST && !query.isEmpty()) throw invalid();
            var values = mode == OAuthClientConfiguration.ResponseMode.QUERY ? query : form;
            if (!ALLOWED.containsAll(values.keySet())) throw invalid();
            for (var entry : values.entrySet()) {
                if (entry.getValue() == null || entry.getValue().size() != 1 || entry.getValue().getFirst() == null
                        || entry.getValue().getFirst().length() > (entry.getKey().equals("code") ? 8192 : 2048)) throw invalid();
            }
            String error = value(values, "error");
            if (error != null && !error.matches("[a-z_]{1,80}")) throw invalid();
            return new OAuthCallbackParameters(value(values, "state"), value(values, "code"), error == null ? null
                    : ERRORS.contains(error) ? "OAUTH_" + error.toUpperCase(java.util.Locale.ROOT) : "OAUTH_PROVIDER_REJECTED",
                    value(values, "iss"), mode);
        } catch (RuntimeException rejected) { throw invalid(); }
    }
    private static String value(Map<String,List<String>> values, String name) { return values.containsKey(name) ? values.get(name).getFirst() : null; }
    private static IllegalArgumentException invalid() { return new IllegalArgumentException("OAUTH_CALLBACK_PARAMETERS_INVALID"); }
    @Override public String toString() { return "OAuthCallbackParameters[REDACTED]"; }
}
