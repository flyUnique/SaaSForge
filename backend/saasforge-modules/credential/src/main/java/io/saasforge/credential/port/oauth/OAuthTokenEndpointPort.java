package io.saasforge.credential.port.oauth;

import io.saasforge.credential.core.model.CredentialMaterial;
import io.saasforge.credential.core.oauth.model.OAuthClientConfiguration;
import io.saasforge.credential.core.oauth.model.OAuthTokenOperation;

/** Preparation (including DNS) precedes durable dispatch; send performs exactly one bounded native request. */
public interface OAuthTokenEndpointPort {
    Prepared prepare(Request request);
    interface Prepared extends AutoCloseable {
        Response send();
        @Override void close();
    }
    record Request(OAuthTokenOperation operation, OAuthClientConfiguration configuration,
            CredentialMaterial.OAuth2Client client, String refreshToken, String authorizationCode, String verifier, String revocationToken, javax.net.ssl.SSLContext tlsContext) {
        public Request(OAuthTokenOperation operation, OAuthClientConfiguration configuration, CredentialMaterial.OAuth2Client client, String refreshToken, String authorizationCode, String verifier, String revocationToken) {
            this(operation, configuration, client, refreshToken, authorizationCode, verifier, revocationToken, null);
        }
        @Override public String toString() { return "OAuthNativeRequest[material=REDACTED]"; }
    }
    record Response(int status, byte[] body) {
        public Response { body = body.clone(); }
        @Override public byte[] body() { return body.clone(); }
        @Override public String toString() { return "OAuthNativeResponse[status=" + status + ", material=REDACTED]"; }
    }
    final class Failure extends RuntimeException {
        private final boolean definitelyNotSent;
        public Failure(boolean definitelyNotSent) { super("OAUTH_ENDPOINT_UNAVAILABLE"); this.definitelyNotSent = definitelyNotSent; }
        public boolean definitelyNotSent() { return definitelyNotSent; }
    }
}
