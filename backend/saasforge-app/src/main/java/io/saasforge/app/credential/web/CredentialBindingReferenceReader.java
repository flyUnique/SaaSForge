package io.saasforge.app.credential.web;

import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.security.SecurityContext;

/** An owning resource's read decision for an exact persisted consumer reference. */
public interface CredentialBindingReferenceReader {
    String consumerType();

    boolean mayRead(SecurityContext context, CredentialScope owner, Long consumerId);

    default ResourceReference resourceReference(SecurityContext context, CredentialScope owner, Long consumerId) { return null; }

    record ResourceReference(Long id, String code) { }
}
