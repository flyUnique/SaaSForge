package io.saasforge.agent.port.metadata;

import io.saasforge.agent.core.capability.AgentCapabilityDeclaration;
import io.saasforge.agent.core.capability.AgentCapabilityRef;
import io.saasforge.agent.core.capability.AgentCapabilityVersion;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.security.SecurityContext;
import java.time.Instant;

/** Owning target admission. Remote discovery/probes belong to inspect; lock and materialize are pure database/code. */
public interface AgentCapabilityDeploymentPort {
    record Evidence(String revisionDigest) {
        public Evidence { if (revisionDigest == null || !revisionDigest.matches("[0-9a-f]{64}")) throw new IllegalArgumentException("Capability deployment evidence required"); }
    }
    Evidence inspect(SecurityContext original, NativeMetadataOwner owner, AgentCapabilityDeclaration declaration, io.saasforge.metadata.installation.NativeExecutionFence fence);
    Evidence lock(SecurityContext original, NativeMetadataOwner owner, AgentCapabilityDeclaration declaration);
    /** Recompute the owning target family hash and verify its full native binding without external I/O. */
    void verifyNativeVersion(AgentCapabilityVersion version);
    AgentCapabilityVersion materialize(SecurityContext original, NativeMetadataOwner owner, AgentCapabilityDeclaration declaration,
            Long parentId, Long versionId, AgentCapabilityRef ref, Instant createdAt, Evidence evidence);
}
