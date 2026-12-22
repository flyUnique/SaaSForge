package io.saasforge.sandbox.provider;

import io.saasforge.sandbox.core.runtime.SandboxProviderUnavailableException;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public interface SandboxProviderRegistry {

    SandboxProviderBinding require(String providerCode, String protocolVersion);

    List<SandboxProviderBinding> listRegistered();

    static SandboxProviderRegistry from(List<SandboxProviderBinding> bindings) {
        return new DefaultSandboxProviderRegistry(bindings);
    }

    final class DefaultSandboxProviderRegistry implements SandboxProviderRegistry {

        private final Map<String, SandboxProviderBinding> bindingsByProviderCode;

        private DefaultSandboxProviderRegistry(List<SandboxProviderBinding> bindings) {
            Objects.requireNonNull(bindings, "bindings must not be null");
            Map<String, SandboxProviderBinding> indexed = new LinkedHashMap<>();
            for (SandboxProviderBinding binding : bindings) {
                Objects.requireNonNull(binding, "binding must not be null");
                binding.provider().conformanceDeclaration().validateRuntimeBaseline();
                SandboxProviderBinding previous = indexed.putIfAbsent(binding.providerCode(), binding);
                if (previous != null) {
                    throw new IllegalArgumentException("duplicate provider code: " + binding.providerCode());
                }
            }
            this.bindingsByProviderCode = Map.copyOf(indexed);
        }

        @Override
        public SandboxProviderBinding require(String providerCode, String protocolVersion) {
            if (providerCode == null || providerCode.isBlank()) {
                throw new IllegalArgumentException("providerCode must not be blank");
            }
            if (protocolVersion == null || protocolVersion.isBlank()) {
                throw new IllegalArgumentException("protocolVersion must not be blank");
            }
            SandboxProviderBinding binding = bindingsByProviderCode.get(providerCode);
            if (binding == null || !binding.protocolVersion().equals(protocolVersion)) {
                throw new SandboxProviderUnavailableException(providerCode);
            }
            return binding;
        }

        @Override
        public List<SandboxProviderBinding> listRegistered() {
            return new ArrayList<>(bindingsByProviderCode.values());
        }
    }
}
