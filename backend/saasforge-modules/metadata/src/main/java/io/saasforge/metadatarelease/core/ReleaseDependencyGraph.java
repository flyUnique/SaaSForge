package io.saasforge.metadatarelease.core;

import io.saasforge.metadatarelease.core.model.ArtifactRef;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public final class ReleaseDependencyGraph {

    public static final int MAX_ARTIFACTS = 1000;
    public static final int MAX_LAYERS = 32;

    public List<List<ArtifactRef>> layers(Map<ArtifactRef, List<ArtifactRef>> graph) {
        Objects.requireNonNull(graph, "graph must not be null");
        if (graph.size() > MAX_ARTIFACTS) {
            throw new IllegalArgumentException("RELEASE_ARTIFACT_LIMIT_EXCEEDED");
        }

        Map<String, String> digestsByIdentity = new HashMap<>();
        graph.forEach((artifact, dependencies) -> {
            requireReference(artifact);
            recordIdentity(digestsByIdentity, artifact);
            Objects.requireNonNull(dependencies, "dependencies must not be null").forEach(dependency -> {
                requireReference(dependency);
                recordIdentity(digestsByIdentity, dependency);
            });
        });

        Map<ArtifactRef, List<ArtifactRef>> remaining = new LinkedHashMap<>();
        graph.entrySet().stream()
                .sorted(Map.Entry.comparingByKey(ArtifactRef.IDENTITY_COMPARATOR))
                .forEach(entry -> {
                    List<ArtifactRef> dependencies = entry.getValue().stream()
                            .sorted(ArtifactRef.IDENTITY_COMPARATOR)
                            .distinct()
                            .toList();
                    if (dependencies.stream().anyMatch(dependency -> !graph.containsKey(dependency))) {
                        throw new IllegalArgumentException("RELEASE_DEPENDENCY_MISSING");
                    }
                    remaining.put(entry.getKey(), dependencies);
                });

        List<List<ArtifactRef>> result = new ArrayList<>();
        while (!remaining.isEmpty()) {
            List<ArtifactRef> ready = remaining.entrySet().stream()
                    .filter(entry -> entry.getValue().stream().noneMatch(remaining::containsKey))
                    .map(Map.Entry::getKey)
                    .sorted(ArtifactRef.IDENTITY_COMPARATOR)
                    .toList();
            if (ready.isEmpty()) {
                throw new IllegalArgumentException("RELEASE_DEPENDENCY_CYCLE");
            }
            if (result.size() >= MAX_LAYERS) {
                throw new IllegalArgumentException("RELEASE_DEPENDENCY_DEPTH_EXCEEDED");
            }
            result.add(ready);
            ready.forEach(remaining::remove);
        }
        return result.stream().map(List::copyOf).toList();
    }

    private static void recordIdentity(Map<String, String> digestsByIdentity, ArtifactRef reference) {
        String previous = digestsByIdentity.putIfAbsent(reference.versionIdentity(), reference.portableDigest());
        if (previous != null && !previous.equals(reference.portableDigest())) {
            throw new IllegalArgumentException("RELEASE_VERSION_DIGEST_CONFLICT");
        }
    }

    private static void requireReference(ArtifactRef reference) {
        Objects.requireNonNull(reference, "artifact reference must not be null");
    }
}
