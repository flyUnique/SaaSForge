package io.saasforge.retention.application;

import io.saasforge.retention.core.RetentionPolicyView;
import io.saasforge.retention.core.RetentionTargetView;
import io.saasforge.retention.port.RetentionCleanupContributor;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

public final class RetentionPolicyRegistry {

    private final List<RetentionCleanupContributor> contributors;
    private final Map<String, RetentionTargetView> targetsByCode;
    private final Map<String, RetentionPolicyView> policiesByTarget;

    public RetentionPolicyRegistry(
            List<RetentionCleanupContributor> contributors,
            DataRetentionProperties properties
    ) {
        Objects.requireNonNull(contributors, "contributors must not be null");
        Objects.requireNonNull(properties, "properties must not be null").validate();
        List<RetentionCleanupContributor> ordered = new ArrayList<>(contributors);
        ordered.sort(Comparator.comparingInt(RetentionCleanupContributor::order)
                .thenComparing(RetentionCleanupContributor::targetCode));
        Map<String, RetentionCleanupContributor> byTarget = new LinkedHashMap<>();
        Map<String, RetentionPolicyView> policies = new LinkedHashMap<>();
        for (RetentionCleanupContributor contributor : ordered) {
            validateContributor(contributor);
            if (byTarget.putIfAbsent(contributor.targetCode(), contributor) != null) {
                throw new IllegalStateException("duplicate retention target: " + contributor.targetCode());
            }
            RetentionPolicyView policy = contributor.policy();
            policies.put(policy.targetCode(), policy);
        }
        Map<String, List<RetentionCleanupContributor>> resources = new LinkedHashMap<>();
        for (RetentionCleanupContributor contributor : ordered) {
            resources.computeIfAbsent(contributor.resourceTargetCode(), ignored -> new ArrayList<>()).add(contributor);
        }
        Map<String, RetentionTargetView> targets = new LinkedHashMap<>();
        resources.forEach((code, stages) -> {
            var scope = stages.getFirst().resourceScope();
            if (stages.stream().anyMatch(stage -> stage.resourceScope() != scope)) {
                throw new IllegalStateException("resource stages must use the same resource scope: " + code);
            }
            targets.put(code, new RetentionTargetView(code, scope, stages.stream().map(stage -> policies.get(stage.targetCode())).toList(), stages.stream().allMatch(RetentionCleanupContributor::supportsHolds)));
        });
        this.contributors = List.copyOf(ordered);
        this.targetsByCode = java.util.Collections.unmodifiableMap(targets);
        this.policiesByTarget = Map.copyOf(policies);
    }

    public List<RetentionCleanupContributor> all() {
        return contributors;
    }

    public List<RetentionCleanupContributor> selected(Set<String> targetCodes) {
        Set<String> selectedTargets = Set.copyOf(Objects.requireNonNullElse(targetCodes, Set.of()));
        for (String targetCode : selectedTargets) {
            if (!targetsByCode.containsKey(targetCode)) {
                throw DataRetentionException.unknownTarget(targetCode);
            }
        }
        if (selectedTargets.isEmpty()) {
            return contributors;
        }
        return contributors.stream()
                .filter(contributor -> selectedTargets.contains(contributor.resourceTargetCode()))
                .toList();
    }

    public RetentionPolicyView policy(String targetCode) {
        RetentionPolicyView policy = policiesByTarget.get(targetCode);
        if (policy == null) {
            throw DataRetentionException.unknownTarget(targetCode);
        }
        return policy;
    }

    public List<RetentionPolicyView> policies() {
        return contributors.stream()
                .map(contributor -> policiesByTarget.get(contributor.targetCode()))
                .toList();
    }

    public RetentionTargetView target(String resourceCode) {
        RetentionTargetView target = targetsByCode.get(resourceCode);
        if (target == null) {
            throw DataRetentionException.unknownTarget(resourceCode);
        }
        return target;
    }

    public List<RetentionTargetView> targets() {
        return List.copyOf(targetsByCode.values());
    }

    private static void validateContributor(RetentionCleanupContributor contributor) {
        Objects.requireNonNull(contributor, "contributors must not contain null values");
        String targetCode = contributor.targetCode();
        if (targetCode == null || targetCode.isBlank()) {
            throw new IllegalStateException("retention contributor targetCode must not be blank");
        }
        if (contributor.resourceTargetCode() == null || contributor.resourceTargetCode().isBlank()) {
            throw new IllegalStateException("retention contributor resourceTargetCode must not be blank");
        }
        RetentionPolicyView policy = Objects.requireNonNull(contributor.policy(), "contributor policy must not be null");
        if (!targetCode.equals(policy.targetCode())) {
            throw new IllegalStateException("retention contributor targetCode must match policy targetCode");
        }
        if (contributor.order() != policy.order()) {
            throw new IllegalStateException("retention contributor order must match policy order");
        }
    }
}
