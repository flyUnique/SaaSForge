package io.saasforge.metadatarelease.core.application;

import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.ResourceKey;
import io.saasforge.metadatarelease.core.model.ArtifactRef;
import io.saasforge.metadatarelease.core.model.ValidationIssue;
import io.saasforge.metadatarelease.core.model.ValidationReport;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Checks exact version choices together, before native writes and again before committing them. */
public final class MetadataFinalStateValidator {
    public enum SelectionMode { CURRENT, PINNED }
    public record Selection(ArtifactRef source, ResourceKey key, SelectionMode mode,
                            Long selectedVersionId, String semanticDigest) {
        public Selection {
            Objects.requireNonNull(source, "source"); Objects.requireNonNull(key, "key"); Objects.requireNonNull(mode, "mode");
            if (!source.key().resourceType().equals(key.resourceType()) || !source.key().metadataScope().equals(key.owner().scope().name())
                    || !source.key().resourceCode().equals(key.resourceCode())
                    || (selectedVersionId != null && selectedVersionId <= 0) || semanticDigest == null
                    || !semanticDigest.matches("[0-9a-f]{64}"))
                throw new IllegalArgumentException("METADATA_APPLICATION_SELECTION_INVALID");
        }
    }
    public record CurrentDependency(ArtifactRef consumer, ArtifactRef dependency) {
        public CurrentDependency { Objects.requireNonNull(consumer, "consumer"); Objects.requireNonNull(dependency, "dependency"); }
    }

    public ValidationReport validate(List<Selection> selections, List<CurrentDependency> currentDependencies) {
        Objects.requireNonNull(selections, "selections"); Objects.requireNonNull(currentDependencies, "currentDependencies");
        if (selections.size() > 1000 || currentDependencies.size() > 32_000)
            throw new IllegalArgumentException("METADATA_APPLICATION_FINAL_STATE_TOO_LARGE");
        var issues = new ArrayList<ValidationIssue>();
        Map<ArtifactRef, Selection> exact = new LinkedHashMap<>();
        Map<ResourceKey, Selection> current = new LinkedHashMap<>();
        var ordered = selections.stream().sorted(Comparator.comparing(Selection::source, ArtifactRef.IDENTITY_COMPARATOR)).toList();
        for (var selection : ordered) {
            if (exact.putIfAbsent(selection.source(), selection) != null)
                issues.add(issue("METADATA_APPLICATION_SOURCE_CONFLICT", selection.source()));
            if (selection.mode() == SelectionMode.CURRENT) {
                var previous = current.putIfAbsent(selection.key(), selection);
                if (previous != null && !sameNativeSelection(previous, selection))
                    issues.add(issue("METADATA_APPLICATION_MULTIPLE_CURRENT_VERSIONS", selection.source()));
            }
        }
        var requirements = currentDependencies.stream().sorted(Comparator.comparing(CurrentDependency::consumer, ArtifactRef.IDENTITY_COMPARATOR)
                .thenComparing(CurrentDependency::dependency, ArtifactRef.IDENTITY_COMPARATOR)).toList();
        for (var requirement : requirements) {
            var dependency = exact.get(requirement.dependency());
            if (!exact.containsKey(requirement.consumer()) || dependency == null) {
                issues.add(issue("METADATA_APPLICATION_DEPENDENCY_MISSING", requirement.consumer()));
                continue;
            }
            var chosenHead = current.get(dependency.key());
            if (chosenHead == null || !sameNativeSelection(chosenHead, dependency))
                issues.add(issue("METADATA_APPLICATION_CURRENT_DEPENDENCY_CONFLICT", requirement.consumer()));
        }
        String evidence = new PortableArtifactJson().digestValue(Map.of("selections", ordered, "currentDependencies", requirements));
        return new ValidationReport(List.copyOf(issues), evidence);
    }

    private static boolean sameNativeSelection(Selection first, Selection second) {
        if (first.source().equals(second.source())) return true;
        return first.selectedVersionId() != null && first.selectedVersionId().equals(second.selectedVersionId())
                && first.semanticDigest().equals(second.semanticDigest());
    }
    private static ValidationIssue issue(String code, ArtifactRef source) {
        return new ValidationIssue(code, source.versionIdentity(), "$.finalState");
    }
}
