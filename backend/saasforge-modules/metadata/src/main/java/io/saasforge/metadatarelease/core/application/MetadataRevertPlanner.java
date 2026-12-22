package io.saasforge.metadatarelease.core.application;

import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.RevertItemPlan;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.ResourceKey;
import io.saasforge.metadatarelease.core.model.ArtifactRef;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Orders withdrawals against the current graph and restorations against the independently restored graph. */
public final class MetadataRevertPlanner {
    public List<RevertItemPlan> order(List<RevertItemPlan> plans) {
        if (plans.isEmpty() || plans.size() > 1000) throw failure("PLAN_INVALID");
        Map<ArtifactRef, RevertItemPlan> exact = new LinkedHashMap<>();
        Map<ResourceKey, List<RevertItemPlan>> byResource = new LinkedHashMap<>();
        for (var plan : plans) {
            if (!plan.findings().isEmpty()) throw failure("BLOCKED");
            if (exact.putIfAbsent(plan.source(), plan) != null) throw failure("SOURCE_CONFLICT");
            byResource.computeIfAbsent(plan.key(), ignored -> new ArrayList<>()).add(plan);
        }
        Map<ArtifactRef, Set<ArtifactRef>> predecessors = new LinkedHashMap<>();
        exact.keySet().forEach(source -> predecessors.put(source, new LinkedHashSet<>()));
        for (var plan : plans) {
            for (var current : plan.applied().plan().dependencies()) {
                var producer = exact.get(current.source());
                if (producer != null && !producer.applied().plan().action().reusesVersion()) {
                    // When both versions are restored, the owned consumer fence requires its old provider first.
                    // Otherwise stop references to the departing version before withdrawing it, including pinned versions.
                    boolean restoresProvider = !producer.withdrawsCurrent() && !producer.applied().plan().action().preservesHead()
                            && plan.restoredDependencies().stream().anyMatch(dependency -> dependency.requiresCurrent() && dependency.key().equals(producer.key())
                                && !java.util.Objects.equals(dependency.versionId(), producer.applied().nativeVersion().versionId()));
                    if (!restoresProvider) predecessors.get(producer.source()).add(plan.source());
                }
            }
            for (var restored : plan.restoredDependencies()) {
                for (var producer : byResource.getOrDefault(restored.key(), List.of())) {
                    if (!producer.applied().plan().action().reusesVersion()
                            && java.util.Objects.equals(restored.versionId(),producer.applied().nativeVersion().versionId()))
                        throw failure("DEPENDENCY_UNAVAILABLE");
                    if (producer.applied().plan().action().preservesHead()) continue;
                    if (producer.withdrawsCurrent() && restored.requiresCurrent()) throw failure("DEPENDENCY_UNAVAILABLE");
                    if (restored.requiresCurrent() && !producer.withdrawsCurrent()) predecessors.get(plan.source()).add(producer.source());
                }
            }
            predecessors.get(plan.source()).remove(plan.source());
        }
        List<RevertItemPlan> ordered = new ArrayList<>();
        Set<ArtifactRef> emitted = new LinkedHashSet<>();
        while (ordered.size() < plans.size()) {
            var ready = exact.values().stream().filter(plan -> !emitted.contains(plan.source()))
                    .filter(plan -> emitted.containsAll(predecessors.get(plan.source())))
                    .sorted(Comparator.comparing(RevertItemPlan::source, ArtifactRef.IDENTITY_COMPARATOR)).toList();
            if (ready.isEmpty()) throw failure("DEPENDENCY_CYCLE");
            ready.forEach(plan -> { ordered.add(plan); emitted.add(plan.source()); });
        }
        return List.copyOf(ordered);
    }
    private static IllegalStateException failure(String code) { return new IllegalStateException("METADATA_APPLICATION_REVERT_" + code); }
}
