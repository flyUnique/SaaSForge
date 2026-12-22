package io.saasforge.fileparsing.core.stage;

import io.saasforge.fileparsing.port.FileParseExecutionPolicy;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

public final class FileParseExecutionPolicyRegistry {

    private final Map<String, FileParseExecutionPolicy> policies;

    public FileParseExecutionPolicyRegistry(Collection<FileParseExecutionPolicy> policies) {
        Map<String, FileParseExecutionPolicy> indexed = new LinkedHashMap<>();
        if (policies != null) {
            for (FileParseExecutionPolicy policy : policies) {
                Objects.requireNonNull(policy, "execution policy must not be null");
                String code = requireCode(policy.policyCode(), "execution policy code must be non-blank and trimmed");
                if (indexed.putIfAbsent(code, policy) != null) {
                    throw new IllegalArgumentException("duplicate execution policy: " + code);
                }
            }
        }
        this.policies = Map.copyOf(indexed);
    }

    public List<FileParseExecutionPolicy> list() {
        return List.copyOf(policies.values());
    }

    public Optional<FileParseExecutionPolicy> find(String policyCode) {
        if (policyCode == null || policyCode.isBlank()) {
            return Optional.empty();
        }
        return Optional.ofNullable(policies.get(policyCode));
    }

    public FileParseExecutionPolicy require(String policyCode) {
        return find(policyCode)
                .orElseThrow(() -> new IllegalArgumentException("file parse execution policy unavailable: " + policyCode));
    }

    private static String requireCode(String value, String message) {
        if (value == null || value.isBlank() || !value.equals(value.trim())) {
            throw new IllegalArgumentException(message);
        }
        return value;
    }
}
