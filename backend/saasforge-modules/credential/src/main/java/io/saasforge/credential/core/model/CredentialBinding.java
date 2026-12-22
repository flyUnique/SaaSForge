package io.saasforge.credential.core.model;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonProperty;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.metadata.installation.MetadataMaintenanceActor;

import java.time.Instant;
import java.util.Objects;
import java.util.Set;

public record CredentialBinding(Long id, CredentialScope scope, Long credentialId, CredentialConsumerRef consumer,
        String purpose, @JsonIgnore CredentialTarget target, CredentialAuthenticationScheme scheme, long policyGeneration,
        long bindingGeneration, Long oauthConnectionId, Set<String> allowedScopes, String audience, Status status,
        long versionNo, MetadataMaintenanceActor boundBy, Instant boundAt,
        MetadataMaintenanceActor unboundBy, Instant unboundAt, @JsonIgnore CredentialScope consumerScope,
        @JsonIgnore CredentialConsumerPolicy consumerPolicy, @JsonIgnore Long fixedMaterialVersion) {
    public enum Status { ACTIVE, UNBOUND }

    public CredentialBinding(Long id, CredentialScope scope, Long credentialId, CredentialConsumerRef consumer,
            String purpose, String targetOrigin, CredentialAuthenticationScheme scheme, long policyGeneration,
            long bindingGeneration, Long oauthConnectionId, Set<String> allowedScopes, String audience, Status status,
            long versionNo, MetadataMaintenanceActor boundBy, Instant boundAt,
            MetadataMaintenanceActor unboundBy, Instant unboundAt) {
        this(id, scope, credentialId, consumer, purpose, new CredentialTarget(CredentialTarget.Kind.HTTPS, targetOrigin),
                scheme, policyGeneration, bindingGeneration, oauthConnectionId, allowedScopes, audience, status,
                versionNo, boundBy, boundAt, unboundBy, unboundAt, scope, null, null);
    }

    public CredentialBinding {
        CredentialValues.id(id);
        Objects.requireNonNull(scope);
        CredentialValues.id(credentialId);
        Objects.requireNonNull(consumer);
        if (purpose == null || !purpose.matches("[A-Z][A-Z0-9_]{0,31}")) {
            throw new IllegalArgumentException("CREDENTIAL_PURPOSE_INVALID");
        }
        Objects.requireNonNull(target);
        Objects.requireNonNull(consumerScope);
        Objects.requireNonNull(scheme);
        if (!target.accepts(scheme)) throw new IllegalArgumentException("CREDENTIAL_NATIVE_TARGET_INVALID");
        if (consumerPolicy == null) {
            if (scope.ownerScope() != MetadataScope.TENANT || !scope.equals(consumerScope)
                    || target.kind() != CredentialTarget.Kind.HTTPS || fixedMaterialVersion != null) {
                throw new IllegalArgumentException("CREDENTIAL_LEGACY_BINDING_INVALID");
            }
        } else if (!target.equals(consumerPolicy.target()) || oauthConnectionId != null
                || scheme.kind() == CredentialKind.OAUTH2_CLIENT) {
            throw new IllegalArgumentException("CREDENTIAL_SCOPED_BINDING_INVALID");
        }
        if (fixedMaterialVersion != null) CredentialValues.positiveVersion(fixedMaterialVersion);
        CredentialValues.positiveVersion(policyGeneration);
        CredentialValues.positiveVersion(bindingGeneration);
        if (versionNo < 0) throw new IllegalArgumentException("CREDENTIAL_CAS_INVALID");
        if (oauthConnectionId != null) CredentialValues.id(oauthConnectionId);
        if (scheme == CredentialAuthenticationScheme.OAUTH2_AUTHORIZATION_CODE && oauthConnectionId == null) {
            throw new IllegalArgumentException("CREDENTIAL_CONNECTION_REQUIRED");
        }
        allowedScopes = Set.copyOf(allowedScopes);
        if (allowedScopes.size() > 100 || allowedScopes.stream().anyMatch(s -> s.isBlank() || s.length() > 200
                || s.chars().anyMatch(c -> c < 0x21 || c > 0x7e || c == '"' || c == '\\'))) {
            throw new IllegalArgumentException("CREDENTIAL_SCOPES_INVALID");
        }
        if (audience != null) CredentialValues.headerSecret(CredentialValues.text(audience, 512));
        Objects.requireNonNull(status);
        Objects.requireNonNull(boundBy);
        Objects.requireNonNull(boundAt);
        if ((status == Status.ACTIVE && (unboundBy != null || unboundAt != null))
                || (status == Status.UNBOUND && (unboundBy == null || unboundAt == null))) {
            throw new IllegalArgumentException("CREDENTIAL_UNBIND_FACT_INVALID");
        }
    }

    public boolean scoped() { return consumerPolicy != null; }

    @JsonProperty(value = "targetOrigin", access = JsonProperty.Access.READ_ONLY)
    public String targetOrigin() { return target.kind() == CredentialTarget.Kind.HTTPS ? target.identity() : null; }

    public CredentialBinding unbind(MetadataMaintenanceActor actor, Instant at) {
        return new CredentialBinding(id, scope, credentialId, consumer, purpose, target, scheme, policyGeneration,
                bindingGeneration, oauthConnectionId, allowedScopes, audience, Status.UNBOUND, Math.addExact(versionNo, 1),
                boundBy, boundAt, actor, at, consumerScope, consumerPolicy, fixedMaterialVersion);
    }
}
