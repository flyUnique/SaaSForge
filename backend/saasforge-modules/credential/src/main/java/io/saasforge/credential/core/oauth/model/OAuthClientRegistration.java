package io.saasforge.credential.core.oauth.model;

import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.credential.core.model.CredentialValues;
import io.saasforge.metadata.installation.MetadataMaintenanceActor;

import java.time.Instant;
import java.util.Objects;

public record OAuthClientRegistration(Long id, CredentialScope scope, Long credentialId, OAuthClientConfiguration configuration,
        long policyGeneration, long versionNo, MetadataMaintenanceActor createdBy, Instant createdAt,
        MetadataMaintenanceActor updatedBy, Instant updatedAt) {
    public OAuthClientRegistration {
        CredentialValues.id(id);
        Objects.requireNonNull(scope);
        CredentialValues.id(credentialId);
        Objects.requireNonNull(configuration);
        CredentialValues.positiveVersion(policyGeneration);
        if (versionNo < 0) throw new IllegalArgumentException("OAUTH_CAS_INVALID");
        Objects.requireNonNull(createdBy);
        Objects.requireNonNull(createdAt);
        Objects.requireNonNull(updatedBy);
        Objects.requireNonNull(updatedAt);
        if (updatedAt.isBefore(createdAt)) throw new IllegalArgumentException("OAUTH_TIME_INVALID");
    }

    public OAuthClientRegistration revise(OAuthClientConfiguration policy,long generation,MetadataMaintenanceActor actor,Instant at) {
        return new OAuthClientRegistration(id,scope,credentialId,policy,generation,Math.addExact(versionNo,1),createdBy,createdAt,actor,at);
    }
}
