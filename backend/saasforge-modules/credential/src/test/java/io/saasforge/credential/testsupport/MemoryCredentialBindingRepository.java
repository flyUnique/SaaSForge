package io.saasforge.credential.testsupport;

import io.saasforge.credential.core.model.CredentialBinding;
import io.saasforge.credential.core.model.CredentialConsumerRef;
import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.credential.core.model.CredentialTarget;
import io.saasforge.credential.core.model.CredentialUseLog;
import io.saasforge.credential.core.service.CredentialException;
import io.saasforge.credential.port.CredentialBindingRepository;
import io.saasforge.error.ErrorType;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

public final class MemoryCredentialBindingRepository implements CredentialBindingRepository {
    private final Map<Long, CredentialBinding> bindings = new LinkedHashMap<>();
    private final List<CredentialUseLog> logs = new ArrayList<>();
    @Override public Optional<CredentialBinding> find(CredentialScope scope, Long id) {
        return Optional.ofNullable(bindings.get(id)).filter(b -> b.scope().equals(scope));
    }
    @Override public Optional<CredentialBinding> findForUpdate(CredentialScope scope, Long id) { return find(scope, id); }
    @Override public List<CredentialBinding> forCredential(CredentialScope scope, Long id) {
        return bindings.values().stream().filter(b -> b.scope().equals(scope) && b.credentialId().equals(id)).toList();
    }
    @Override public long lastGeneration(CredentialScope scope, CredentialConsumerRef consumer, String purpose, CredentialTarget target) {
        return bindings.values().stream().filter(b -> b.consumerScope().equals(scope) && b.consumer().equals(consumer)
                && b.purpose().equals(purpose) && b.target().equals(target))
                .mapToLong(CredentialBinding::bindingGeneration).max().orElse(0);
    }
    @Override public boolean hasActivePin(CredentialScope scope, Long credentialId, long materialVersion) {
        return forCredential(scope, credentialId).stream().anyMatch(binding -> binding.status() == CredentialBinding.Status.ACTIVE
                && binding.fixedMaterialVersion() != null && binding.fixedMaterialVersion() == materialVersion);
    }
    @Override public void insert(CredentialBinding binding) {
        if (bindings.values().stream().anyMatch(b -> b.consumerScope().equals(binding.consumerScope()) && b.consumer().equals(binding.consumer())
                && b.purpose().equals(binding.purpose()) && b.target().equals(binding.target())
                && b.status() == CredentialBinding.Status.ACTIVE)) {
            throw new CredentialException(ErrorType.CONFLICT, "CREDENTIAL_BINDING_EXISTS");
        }
        bindings.put(binding.id(), binding);
    }
    @Override public boolean unbind(CredentialBinding binding, long expectedVersion) {
        if (find(binding.scope(), binding.id()).filter(b -> b.versionNo() == expectedVersion).isEmpty()) return false;
        bindings.put(binding.id(), binding);
        return true;
    }
    @Override public void appendUseLog(CredentialUseLog log) { logs.add(log); }
    public List<CredentialUseLog> logs() { return List.copyOf(logs); }
}
