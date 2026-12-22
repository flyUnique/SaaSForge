package io.saasforge.agent.core.skill;

import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;
import io.saasforge.agent.core.crypto.AgentCanonicalJson;

import java.util.Comparator;
import java.util.List;
import java.util.Objects;

public final class AgentSkillContentHasher {

    private static final ObjectMapper OBJECT_MAPPER = new tools.jackson.databind.json.JsonMapper();

    private AgentSkillContentHasher() {
    }

    public static String sha256Hex(
            AgentSkillContent content,
            List<AgentSkillDependency> skillDependencies,
            List<AgentSkillCapabilityDependency> capabilityDependencies
    ) {
        Objects.requireNonNull(content, "content must not be null");
        Objects.requireNonNull(skillDependencies, "skillDependencies must not be null");
        Objects.requireNonNull(capabilityDependencies, "capabilityDependencies must not be null");
        ObjectNode root = OBJECT_MAPPER.createObjectNode();
        root.put("body", content.body());
        root.set("resourceRefs", content.resourceRefs());
        root.set("applicability", content.applicability());

        ArrayNode skillNodes = root.putArray("skillDependencies");
        skillDependencies.stream()
                .map(dependency -> Objects.requireNonNull(
                        dependency,
                        "skillDependencies must not contain null"
                ))
                .sorted(Comparator.comparing(AgentSkillDependency::skillReleaseId))
                .forEach(dependency -> {
                    ObjectNode node = skillNodes.addObject();
                    node.put("skillReleaseId", dependency.skillReleaseId());
                    node.put("skillCode", dependency.skillRef().skillCode());
                    node.put("releaseNo", dependency.skillRef().releaseNo());
                });

        ArrayNode capabilityNodes = root.putArray("capabilityDependencies");
        capabilityDependencies.stream()
                .map(dependency -> Objects.requireNonNull(
                        dependency,
                        "capabilityDependencies must not contain null"
                ))
                .sorted(Comparator.comparing(AgentSkillCapabilityDependency::capabilityVersionId))
                .forEach(dependency -> {
                    ObjectNode node = capabilityNodes.addObject();
                    node.put("capabilityVersionId", dependency.capabilityVersionId());
                    node.put("capabilityCode", dependency.capabilityRef().capabilityCode());
                    node.put("capabilityVersion", dependency.capabilityRef().capabilityVersion());
                });
        return AgentCanonicalJson.sha256Hex(root);
    }
}
