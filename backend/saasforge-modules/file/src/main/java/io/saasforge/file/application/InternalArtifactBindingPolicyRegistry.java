package io.saasforge.file.application;

import io.saasforge.file.port.InternalArtifactBindingPolicy;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

public final class InternalArtifactBindingPolicyRegistry {

    private final Map<String, InternalArtifactBindingPolicy> policies;

    public InternalArtifactBindingPolicyRegistry(Collection<? extends InternalArtifactBindingPolicy> policies) {
        Objects.requireNonNull(policies, "policies must not be null");
        Map<String, InternalArtifactBindingPolicy> resolved = new LinkedHashMap<>();
        for (InternalArtifactBindingPolicy policy : policies) {
            InternalArtifactBindingPolicy validated = validatePolicy(policy);
            InternalArtifactBindingPolicy previous = resolved.putIfAbsent(validated.bizType(), validated);
            if (previous != null) {
                throw new FileValidationException("duplicate internal artifact binding policy: " + validated.bizType());
            }
        }
        this.policies = Map.copyOf(resolved);
    }

    public static InternalArtifactBindingPolicyRegistry empty() {
        return new InternalArtifactBindingPolicyRegistry(Set.of());
    }

    public InternalArtifactBindingPolicy requireCreatable(String bizType, String role) {
        InternalArtifactBindingPolicy policy = requirePolicy(bizType);
        if (!policy.creatableRoles().contains(requireText(role, "artifact role must not be blank"))) {
            throw new FileValidationException("invalid internal artifact role");
        }
        return policy;
    }

    public InternalArtifactBindingPolicy requireDeletable(String bizType, String role) {
        InternalArtifactBindingPolicy policy = requirePolicy(bizType);
        if (!policy.deletableRoles().contains(requireText(role, "artifact role must not be blank"))) {
            throw new FileValidationException("invalid internal artifact role");
        }
        return policy;
    }

    private InternalArtifactBindingPolicy requirePolicy(String bizType) {
        String requiredBizType = requireText(bizType, "artifact bizType must not be blank");
        InternalArtifactBindingPolicy policy = policies.get(requiredBizType);
        if (policy == null) {
            throw new FileValidationException("unsupported internal artifact bizType");
        }
        return policy;
    }

    private static InternalArtifactBindingPolicy validatePolicy(InternalArtifactBindingPolicy policy) {
        InternalArtifactBindingPolicy required = Objects.requireNonNull(policy, "policy must not be null");
        requireText(required.bizType(), "artifact bizType must not be blank");
        validateRoles(required.creatableRoles(), "creatableRoles");
        validateRoles(required.deletableRoles(), "deletableRoles");
        return new ImmutableInternalArtifactBindingPolicy(
                required.bizType(),
                Set.copyOf(required.creatableRoles()),
                Set.copyOf(required.deletableRoles())
        );
    }

    private static void validateRoles(Set<String> roles, String name) {
        Objects.requireNonNull(roles, name + " must not be null");
        if (roles.stream().anyMatch(role -> role == null || role.isBlank())) {
            throw new FileValidationException(name + " must not contain blank roles");
        }
    }

    private static String requireText(String value, String message) {
        if (value == null || value.isBlank()) {
            throw new FileValidationException(message);
        }
        return value;
    }

    private record ImmutableInternalArtifactBindingPolicy(
            String bizType,
            Set<String> creatableRoles,
            Set<String> deletableRoles
    ) implements InternalArtifactBindingPolicy {
    }
}
