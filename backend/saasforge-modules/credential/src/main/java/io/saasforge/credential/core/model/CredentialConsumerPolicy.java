package io.saasforge.credential.core.model;

import java.util.Objects;

/** Authentication policy of the exact owning resource revision, excluding secret values and presentation fields. */
public record CredentialConsumerPolicy(CredentialTarget target, long revision, String securityConfigurationDigest) {
    public CredentialConsumerPolicy {
        Objects.requireNonNull(target);
        if (revision < 0) {
            throw new IllegalArgumentException("CREDENTIAL_CONSUMER_VERSION_INVALID");
        }
        CredentialTarget.requireDigest(securityConfigurationDigest);
    }
}
