package io.saasforge.credential.core.oauth.model;

import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.credential.core.model.CredentialValues;
import io.saasforge.metadata.installation.MetadataMaintenanceActor;

import java.time.Instant;
import java.util.Objects;
import java.util.Set;

public record OAuthConnection(Long id, CredentialScope scope, Long credentialId, Long registrationId, String code,
        Set<String> consentScopes, Set<String> consentAudiences, String primaryAudience, Status status, long generation,
        Long refreshGrantId, String authorizedTlsIdentity, long versionNo, MetadataMaintenanceActor createdBy, Instant createdAt,
        MetadataMaintenanceActor updatedBy, Instant updatedAt) {
    public enum Status { PENDING_AUTHORIZATION, READY, REAUTH_REQUIRED, REVOKED }
    public OAuthConnection {
        CredentialValues.id(id);
        Objects.requireNonNull(scope);
        CredentialValues.id(credentialId);
        CredentialValues.id(registrationId);
        OAuthValues.text(code,128);
        consentScopes = OAuthScopes.validated(consentScopes);
        consentAudiences = OAuthValues.audiences(consentAudiences);
        if (primaryAudience != null && !consentAudiences.contains(primaryAudience)) throw new IllegalArgumentException("OAUTH_AUDIENCE_INVALID");
        Objects.requireNonNull(status);
        CredentialValues.positiveVersion(generation);
        if (refreshGrantId != null) CredentialValues.id(refreshGrantId);
        if (authorizedTlsIdentity != null) OAuthValues.text(authorizedTlsIdentity,128);
        OAuthValues.cas(versionNo);
        Objects.requireNonNull(createdBy);
        Objects.requireNonNull(updatedBy);
        OAuthValues.chronology(createdAt,updatedAt);
    }
    public OAuthConnection withStatus(Status next,MetadataMaintenanceActor actor,Instant at) {
        return new OAuthConnection(id,scope,credentialId,registrationId,code,consentScopes,consentAudiences,primaryAudience,next,
                Math.addExact(generation,1),refreshGrantId,authorizedTlsIdentity,Math.addExact(versionNo,1),createdBy,createdAt,actor,at);
    }
    public OAuthConnection authorized(Set<String> scopes,Set<String> audiences,String primary,Long grantId,String tlsIdentity,
            MetadataMaintenanceActor actor,Instant at) {
        if (status == Status.REVOKED) throw new IllegalStateException("OAUTH_CONNECTION_REVOKED");
        return new OAuthConnection(id,scope,credentialId,registrationId,code,scopes,audiences,primary,Status.READY,
                Math.addExact(generation,1),grantId,tlsIdentity,Math.addExact(versionNo,1),createdBy,createdAt,actor,at);
    }
}
