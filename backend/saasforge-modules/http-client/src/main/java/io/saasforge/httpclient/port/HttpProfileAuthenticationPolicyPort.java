package io.saasforge.httpclient.port;

import io.saasforge.httpclient.core.model.HttpAuthenticationBinding;
import io.saasforge.httpclient.core.model.HttpAuthType;
import io.saasforge.security.SecurityContext;

import java.net.URI;

/** Application bridge: all credential owners (sorted) -> bindings -> profile row. */
public interface HttpProfileAuthenticationPolicyPort {
    void lockCredentialOwners(SecurityContext context, HttpAuthenticationBinding previous, HttpAuthenticationBinding requested);
    void validateBindings(SecurityContext context, Long profileId, URI baseUrl, HttpAuthType type, HttpAuthenticationBinding binding);
}
