package io.saasforge.externalautomation.core;

/** Exact current identity, resolved through the owning credential port; never inferred from a version number alone. */
public record CredentialIdentity(Long credentialId,long materialVersion,long accountBindingGeneration) {
    public CredentialIdentity {
        if(credentialId==null || credentialId<=0 || materialVersion<=0 || accountBindingGeneration<=0)throw new IllegalArgumentException("EXTERNAL_CREDENTIAL_IDENTITY_INVALID");
    }
}
