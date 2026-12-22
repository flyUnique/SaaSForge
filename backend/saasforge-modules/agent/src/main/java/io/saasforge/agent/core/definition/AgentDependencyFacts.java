package io.saasforge.agent.core.definition;

import io.saasforge.agent.core.capability.AgentCapabilityVersion;
import io.saasforge.agent.core.crypto.AgentCanonicalJson;
import io.saasforge.agent.core.skill.AgentSkillDependencyTraversal;
import io.saasforge.agent.core.skill.AgentSkillReleaseSnapshot;
import io.saasforge.agent.core.support.AgentContracts;
import java.util.Comparator;
import java.util.List;

/** Complete native rows are sealed individually; the closure frame never duplicates their bodies. */
public record AgentDependencyFacts(List<Fact> capabilities, List<Fact> skills) {
    public record Fact(Long id, String nativeDigest) {
        public Fact {
            id = AgentContracts.requirePositiveId(id, "id");
            nativeDigest = AgentContracts.requireLowercaseHex64(nativeDigest, "nativeDigest");
        }
    }
    public AgentDependencyFacts {
        capabilities = bounded(capabilities); skills = bounded(skills);
    }
    private static List<Fact> bounded(List<Fact> facts) {
        var result = List.copyOf(facts);
        if (result.size() > AgentSkillDependencyTraversal.MAX_SKILLS || result.stream().map(Fact::id).distinct().count() != result.size())
            throw new IllegalArgumentException("Invalid native dependency closure");
        return result.stream().sorted(Comparator.comparing(Fact::id)).toList();
    }
    public static AgentDependencyFacts from(List<AgentCapabilityVersion> capabilities, List<AgentSkillReleaseSnapshot> skills) {
        if (capabilities.size() > AgentSkillDependencyTraversal.MAX_SKILLS || skills.size() > AgentSkillDependencyTraversal.MAX_SKILLS)
            throw new IllegalArgumentException("Native dependency closure limit exceeded");
        return new AgentDependencyFacts(capabilities.stream().map(row -> new Fact(row.id(), AgentCanonicalJson.sha256Value(row))).toList(),
                skills.stream().map(row -> new Fact(row.id(), AgentCanonicalJson.sha256Value(row))).toList());
    }
}
