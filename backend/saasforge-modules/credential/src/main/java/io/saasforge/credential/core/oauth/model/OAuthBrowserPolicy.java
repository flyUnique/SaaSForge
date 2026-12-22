package io.saasforge.credential.core.oauth.model;

import io.saasforge.common.http.HttpsOrigins;

import java.net.URI;

/** Operator-configured HTTPS host; no request Host/forwarded header may select the callback destination. */
public record OAuthBrowserPolicy(URI publicOrigin, boolean queryLoggingSanitized) {
    public OAuthBrowserPolicy {
        if (publicOrigin != null) {
            HttpsOrigins.canonical(publicOrigin);
            if (publicOrigin.getRawQuery() != null || publicOrigin.getRawPath() != null
                    && !publicOrigin.getRawPath().isEmpty() && !publicOrigin.getRawPath().equals("/")) throw new IllegalArgumentException("OAUTH_PUBLIC_ORIGIN_INVALID");
            String text = publicOrigin.toString();
            publicOrigin = URI.create(text.endsWith("/") ? text.substring(0,text.length()-1) : text);
        }
    }
    public void requireOrigin(String origin) {
        requireConfigured();
        try {
            URI supplied = URI.create(origin);
            if (supplied.getRawPath() != null && !supplied.getRawPath().isEmpty() || supplied.getRawQuery() != null
                    || !HttpsOrigins.canonical(supplied).equals(HttpsOrigins.canonical(publicOrigin))) throw new IllegalArgumentException();
        } catch (RuntimeException denied) { throw new IllegalArgumentException("OAUTH_BROWSER_ORIGIN_DENIED"); }
    }
    public void requireRegistration(OAuthClientRegistration registration) {
        requireConfigured();
        if (!callbackUri(registration.id()).equals(registration.configuration().endpoints().redirect())) throw new IllegalArgumentException("OAUTH_REDIRECT_URI_MISMATCH");
        if (registration.configuration().authorizationPolicy().responseMode() == OAuthClientConfiguration.ResponseMode.QUERY && !queryLoggingSanitized) {
            throw new IllegalArgumentException("OAUTH_QUERY_LOGGING_NOT_SANITIZED");
        }
    }
    public URI callbackUri(Long registrationId) { return endpoint("/api/v1/credential-oauth/callback/" + io.saasforge.credential.core.model.CredentialValues.id(registrationId)); }
    public URI completionUri(Long attemptId) { return endpoint("/api/v1/credential-oauth/authorizations/" + io.saasforge.credential.core.model.CredentialValues.id(attemptId) + "/complete"); }
    public URI resultUri() { return endpoint("/api/v1/credential-oauth/result"); }
    private URI endpoint(String path) { requireConfigured(); return URI.create(publicOrigin.toString() + path); }
    private void requireConfigured() { if (publicOrigin == null) throw new IllegalStateException("OAUTH_PUBLIC_ORIGIN_UNCONFIGURED"); }
}
