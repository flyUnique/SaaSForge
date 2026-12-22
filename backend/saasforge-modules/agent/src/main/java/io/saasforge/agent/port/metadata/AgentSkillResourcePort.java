package io.saasforge.agent.port.metadata;

import io.saasforge.agent.core.skill.AgentSkillContent;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.security.SecurityContext;

/** Current target MCP discovery and resource admission. Inspection happens outside a transaction. */
public interface AgentSkillResourcePort {
    record Evidence(String revisionDigest) {
        public Evidence {
            if (revisionDigest == null || !revisionDigest.matches("[0-9a-f]{64}")) throw new IllegalArgumentException("AGENT_SKILL_RESOURCE_EVIDENCE_REQUIRED");
        }
    }
    Evidence inspect(SecurityContext original, NativeMetadataOwner owner, AgentSkillContent content, io.saasforge.metadata.installation.NativeExecutionFence fence);
    Evidence lock(SecurityContext original, NativeMetadataOwner owner, AgentSkillContent content);
}
