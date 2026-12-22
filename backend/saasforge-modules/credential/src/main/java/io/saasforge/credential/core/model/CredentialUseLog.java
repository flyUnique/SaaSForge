package io.saasforge.credential.core.model;

import io.saasforge.security.ExecutionScope;
import io.saasforge.security.PrincipalType;

import java.time.Instant;
import java.util.Objects;

/** Immutable admission fact. It contains neither the material nor the URL/query or protocol response. */
public record CredentialUseLog(Long id, CredentialScope scope, Long credentialId, long materialVersion,
        Long bindingId, long bindingGeneration, Long permitId, CredentialConsumerRef consumer, String phase,
        String outcomeCode, CredentialUseActor actor, String executionReference, Instant occurredAt,
        CredentialScope consumerScope, ExecutionScope executionScope, Long sourceAppId, Long executionTenantId) {
    public CredentialUseLog(Long id, CredentialScope scope, Long credentialId, long materialVersion,
            Long bindingId, long bindingGeneration, Long permitId, CredentialConsumerRef consumer, String phase,
            String outcomeCode, CredentialUseActor actor, String executionReference, Instant occurredAt) {
        this(id, scope, credentialId, materialVersion, bindingId, bindingGeneration, permitId, consumer, phase,
                outcomeCode, actor, executionReference, occurredAt, scope, ExecutionScope.APP, scope.appId(), scope.tenantId());
    }


    public CredentialUseLog {
        CredentialValues.id(id);
        Objects.requireNonNull(scope);
        CredentialValues.id(credentialId);
        CredentialValues.positiveVersion(materialVersion);
        CredentialValues.id(bindingId);
        CredentialValues.positiveVersion(bindingGeneration);
        CredentialValues.id(permitId);
        Objects.requireNonNull(consumer);
        if (!java.util.Set.of("ADMITTED", "DISPATCH_ADMITTED", "DENIED").contains(phase)
                || outcomeCode == null || !outcomeCode.matches("[A-Z][A-Z0-9_]{0,127}")) {
            throw new IllegalArgumentException("CREDENTIAL_ADMISSION_FACT_INVALID");
        }
        Objects.requireNonNull(consumerScope);
        Objects.requireNonNull(executionScope).validate(executionTenantId, sourceAppId);
        Objects.requireNonNull(actor);
        if (executionScope == ExecutionScope.PLATFORM && actor.type() != PrincipalType.SYSTEM) {
            throw new IllegalArgumentException("CREDENTIAL_PLATFORM_ACTOR_INVALID");
        }
        CredentialValues.text(executionReference, 200);
        if (actor.executionReference() != null
                && !executionReference.equals(actor.executionReference())) {
            throw new IllegalArgumentException("CREDENTIAL_EXECUTION_REFERENCE_MISMATCH");
        }
        Objects.requireNonNull(occurredAt);
    }
}
