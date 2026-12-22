package io.saasforge.credential.port;

import io.saasforge.credential.core.model.CredentialBinding;
import io.saasforge.credential.core.model.CredentialConsumerRef;
import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.credential.core.model.CredentialTarget;
import io.saasforge.credential.core.model.CredentialUseLog;

import java.util.List;
import java.util.Optional;

public interface CredentialBindingRepository {
    Optional<CredentialBinding> find(CredentialScope scope, Long id);
    /** Exact owning consumer selection; ambiguity is a conflict, never an implicit latest binding. */
    default Optional<CredentialBinding> findActiveConsumer(CredentialScope consumerScope, CredentialConsumerRef consumer, String purpose) {
        throw new UnsupportedOperationException("Exact consumer lookup required");
    }
    Optional<CredentialBinding> findForUpdate(CredentialScope scope, Long id);
    List<CredentialBinding> forCredential(CredentialScope scope, Long credentialId);
    default long lastGeneration(CredentialScope scope, CredentialConsumerRef consumer, String purpose, String origin) {
        return lastGeneration(scope, consumer, purpose, new CredentialTarget(CredentialTarget.Kind.HTTPS, origin));
    }
    long lastGeneration(CredentialScope consumerScope, CredentialConsumerRef consumer, String purpose, CredentialTarget target);
    boolean hasActivePin(CredentialScope scope, Long credentialId, long materialVersion);
    void insert(CredentialBinding binding);
    boolean unbind(CredentialBinding binding, long expectedVersion);
    void appendUseLog(CredentialUseLog log);
}
