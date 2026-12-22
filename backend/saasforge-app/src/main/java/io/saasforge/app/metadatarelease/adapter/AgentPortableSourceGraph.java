package io.saasforge.app.metadatarelease.adapter;

import io.saasforge.agent.core.skill.AgentSkillDependencyTraversal;
import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import io.saasforge.metadatarelease.core.ReleaseBundleService;
import io.saasforge.metadatarelease.core.model.ArtifactKey;
import io.saasforge.metadatarelease.core.model.PortableArtifact;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/** Per-export memo and finite graph budget, shared across Release/Skill/Capability; no persistent content history. */
final class AgentPortableSourceGraph {
    private record Node(String type, Long id) { }
    private final Set<Node> visiting = new HashSet<>();
    private final Set<Node> seen = new HashSet<>();
    private final Map<Node, PortableArtifact> artifacts = new HashMap<>();
    private long bytes;
    PortableArtifact cached(String type, Long id, ArtifactKey key, String origin) {
        var artifact = artifacts.get(new Node(type, id));
        if (artifact != null && (!artifact.ref().key().equals(key) || !artifact.ref().originDomain().equals(origin))) throw invalid();
        return artifact;
    }
    void enter(String type, Long id) {
        var node = new Node(type, id);
        if (!visiting.add(node)) throw invalid(); seen.add(node);
        if (seen.size() > AgentSkillDependencyTraversal.MAX_SKILLS) throw invalid();
    }
    PortableArtifact complete(String type, Long id, PortableArtifact artifact) {
        var node = new Node(type, id); if (!visiting.contains(node) || artifacts.containsKey(node)) throw invalid();
        bytes = Math.addExact(bytes, new PortableArtifactJson().canonicalJson(artifact).getBytes(StandardCharsets.UTF_8).length);
        if (bytes > ReleaseBundleService.MAX_UNCOMPRESSED_BYTES) throw invalid();
        artifacts.put(node, artifact); return artifact;
    }
    void exit(String type, Long id) { visiting.remove(new Node(type, id)); }
    private static IllegalArgumentException invalid() { return new IllegalArgumentException("AGENT_PORTABLE_SOURCE_GRAPH_INVALID"); }
}
