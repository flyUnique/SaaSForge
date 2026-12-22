package io.saasforge.credential.port;

import io.saasforge.credential.core.model.CredentialBinding;
import io.saasforge.credential.core.model.CredentialUseContext;
import io.saasforge.credential.core.service.BindCredentialCommand;
import io.saasforge.security.SecurityContext;

/** Owning adapter must look up the real resource, verify its scope, permissions and current target/binding. */
public interface CredentialConsumerAuthorizationPort {
    String consumerType();
    void authorizeBinding(SecurityContext context, BindCredentialCommand command);
    void authorizeUnbinding(SecurityContext context, CredentialBinding binding);
    void authorizeUse(CredentialUseContext context, CredentialBinding binding);
}
