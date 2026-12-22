package io.saasforge.messaging.core.config;

import java.util.Objects;

public record CredentialUpdate(SecretChange change, Long credentialId, Long managementCredentialId) {
    public CredentialUpdate {
        Objects.requireNonNull(change, "secret change is required");
        if ((change == SecretChange.BIND) != (credentialId != null)) {
            throw new IllegalArgumentException("invalid credential update");
        }
        if (credentialId != null) MessagingConfigValues.id(credentialId);
        if (managementCredentialId != null) {
            if (change != SecretChange.BIND) throw new IllegalArgumentException("invalid management credential update");
            MessagingConfigValues.id(managementCredentialId);
        }
    }
    public static CredentialUpdate keep() { return new CredentialUpdate(SecretChange.KEEP, null, null); }
    public static CredentialUpdate clear() { return new CredentialUpdate(SecretChange.CLEAR, null, null); }
    public static CredentialUpdate bind(Long id) { return bind(id, null); }
    public static CredentialUpdate bind(Long id, Long managementId) {
        return new CredentialUpdate(SecretChange.BIND, id, managementId);
    }
    @Override public String toString() { return "CredentialUpdate[" + change + ",redacted]"; }
}
