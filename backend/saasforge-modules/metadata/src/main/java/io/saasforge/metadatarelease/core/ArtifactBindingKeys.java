package io.saasforge.metadatarelease.core;

import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import io.saasforge.metadatarelease.core.model.ArtifactKey;
import io.saasforge.metadatarelease.core.model.ArtifactRef;
import io.saasforge.metadatarelease.core.model.BindingSnapshot;
import io.saasforge.metadatarelease.core.model.BindingValue;
import io.saasforge.metadatarelease.core.model.EnvironmentRequirement;
import io.saasforge.metadatarelease.core.model.PortableArtifact;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** Qualifies local content slots by portable identity; native IDs and the artifact digest are never key inputs. */
public final class ArtifactBindingKeys {
    private static final PortableArtifactJson JSON = new PortableArtifactJson();
    private ArtifactBindingKeys() { }

    public static String logicalKey(ArtifactKey key, String origin, String version, String localSlot) {
        Objects.requireNonNull(key, "key");
        requireIdentity(origin, 256); requireIdentity(version, 256); requireIdentity(localSlot, 128);
        return localSlot + "." + JSON.digestValue(Map.of("source", key, "origin", origin, "version", version));
    }

    public static String logicalKey(ArtifactRef source, String localSlot) {
        return logicalKey(source.key(), source.originDomain(), source.version(), localSlot);
    }

    public static List<EnvironmentRequirement> qualifyRequirements(ArtifactKey key, String origin, String version,
            List<EnvironmentRequirement> localRequirements) {
        return localRequirements.stream().map(requirement -> {
            if (requirement.kind().equals("TENANT")) {
                if (!requirement.equals(InstallationOwnerResolver.tenantRequirement(key))) throw invalid();
                return requirement;
            }
            return new EnvironmentRequirement(logicalKey(key, origin, version, requirement.logicalKey()), requirement.kind(),
                    requirement.contractJson(), requirement.contractDigest());
        }).toList();
    }

    /** Returns actual selected values under the content's local slots, without rewriting persisted binding evidence. */
    public static Map<String, BindingValue> values(PortableArtifact artifact, Map<String, BindingSnapshot> snapshots, Set<String> localSlots) {
        var values = new LinkedHashMap<String, BindingValue>();
        for (String slot : localSlots) {
            String key = logicalKey(artifact.ref(), slot);
            var requirement = artifact.environmentRequirements().stream().filter(value -> value.logicalKey().equals(key)).toList();
            var binding = snapshots.get(key);
            if (requirement.size() != 1 || binding == null || !binding.logicalKey().equals(key)) throw invalid();
            values.put(slot, binding.value());
        }
        return Map.copyOf(values);
    }

    private static void requireIdentity(String value, int limit) {
        if (value == null || value.isBlank() || !value.equals(value.trim()) || value.length() > limit
                || value.chars().anyMatch(Character::isISOControl)) throw invalid();
    }
    private static IllegalArgumentException invalid() { return new IllegalArgumentException("ARTIFACT_BINDING_SLOT_INVALID"); }
}
