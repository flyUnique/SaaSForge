package io.saasforge.agent.port.metadata;

import io.saasforge.agent.core.definition.AgentReleaseContent;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.security.SecurityContext;


/** Exact target model and authorized avatar facts. No external I/O in lock. */
public interface AgentReleaseResourcePort {
    record Evidence(String revisionDigest) {
        public Evidence { if (revisionDigest == null || !revisionDigest.matches("[0-9a-f]{64}")) throw new IllegalArgumentException("AGENT_RELEASE_RESOURCE_EVIDENCE_REQUIRED"); }
    }
    Evidence inspect(SecurityContext original, NativeMetadataOwner owner, AgentReleaseContent content);
    Evidence lock(SecurityContext original, NativeMetadataOwner owner, AgentReleaseContent content);
}
