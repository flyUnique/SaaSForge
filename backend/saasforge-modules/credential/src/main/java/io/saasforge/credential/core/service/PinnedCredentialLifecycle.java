package io.saasforge.credential.core.service;

import io.saasforge.credential.core.model.CredentialBinding;
import io.saasforge.credential.core.model.CredentialMaterial;
import io.saasforge.credential.core.model.CredentialMaterialFacts;
import io.saasforge.credential.core.model.CredentialRecord;
import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.credential.port.CredentialBindingRepository;
import io.saasforge.credential.port.CredentialLifecyclePort;
import io.saasforge.error.ErrorType;

import java.util.List;
import java.util.Objects;

/** Composes the existing lifecycle with the rotation guard, without locking a consumer from a credential mutation. */
public final class PinnedCredentialLifecycle implements CredentialLifecyclePort {
    private final CredentialBindingRepository bindings;
    private final CredentialLifecyclePort delegate;
    private final RegisteredCredentialConsumers consumers;

    public PinnedCredentialLifecycle(CredentialBindingRepository bindings, CredentialLifecyclePort delegate) {
        this(bindings, delegate, new RegisteredCredentialConsumers(List.of()));
    }

    public PinnedCredentialLifecycle(CredentialBindingRepository bindings, CredentialLifecyclePort delegate,
            RegisteredCredentialConsumers consumers) {
        this.bindings = Objects.requireNonNull(bindings);
        this.consumers = Objects.requireNonNull(consumers);
        this.delegate = Objects.requireNonNullElse(delegate, CredentialManagementService.UNAVAILABLE_OAUTH_LIFECYCLE);
    }

    @Override public void beforeLock(CredentialScope scope, Long credentialId) {
        delegate.beforeLock(scope, credentialId);
    }

    @Override public void beforeRotate(CredentialRecord current, CredentialMaterial replacement) {
        beforeRotate(current, replacement, null);
    }

    @Override public void beforeRotate(CredentialRecord current, CredentialMaterial replacement, CredentialMaterialFacts facts) {
        if (bindings.hasActivePin(current.scope(), current.id(), current.currentVersion())) {
            throw new CredentialException(ErrorType.CONFLICT, "CREDENTIAL_MATERIAL_PINNED");
        }
        if (replacement instanceof CredentialMaterial.SigningKey signing) {
            for (var binding : bindings.forCredential(current.scope(), current.id())) {
                if (binding.status() != CredentialBinding.Status.ACTIVE) continue;
                if (!binding.scheme().acceptsSigningAlgorithm(signing.algorithm())) {
                    throw new CredentialException(ErrorType.CONFLICT, "CREDENTIAL_SIGNING_ALGORITHM_MISMATCH");
                }
                if (binding.scoped()) consumers.findScoped(binding.consumer().type()).ifPresent(
                        consumer -> consumer.validateSigningMaterial(binding.purpose(), binding.scheme(), facts));
            }
        }
        delegate.beforeRotate(current, replacement, facts);
    }

    @Override public void afterChange(CredentialRecord previous, CredentialRecord current, String executionReference) {
        delegate.afterChange(previous, current, executionReference);
        if (previous.status() != current.status() || previous.policyGeneration() != current.policyGeneration()) {
            for (var binding : bindings.forCredential(current.scope(), current.id())) {
                if (binding.scoped() && binding.status() == CredentialBinding.Status.ACTIVE) {
                    consumers.findScoped(binding.consumer().type()).ifPresent(consumer -> consumer.bindingInvalidated(binding));
                }
            }
        }
    }
}
