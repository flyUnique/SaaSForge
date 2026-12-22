package io.saasforge.agent.port.metadata;

import io.saasforge.agent.core.definition.AgentReleaseContent;
import io.saasforge.agent.core.definition.AgentReleaseSnapshot;
import io.saasforge.metadata.installation.NativeInstallationReference;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.security.SecurityContext;
import java.util.Objects;

/** Qualified native file admission and transaction-bound publication; no storage identity in portable content. */
public interface AgentReleasePublicationFilePort {
    enum Operation { INSTALL, RESTORE }
    record Request(NativeMetadataOwner owner, NativeInstallationReference reference, String resourceCode,
            AgentReleaseContent content, Operation operation) {
        public Request {
            Objects.requireNonNull(owner); Objects.requireNonNull(reference); Objects.requireNonNull(content); Objects.requireNonNull(operation);
            if (resourceCode == null || resourceCode.isBlank()) throw new IllegalArgumentException("AGENT_RELEASE_FILE_RESOURCE_REQUIRED");
        }
    }
    /** Bounded byte verification outside a database transaction. */
    String inspect(SecurityContext original, Request request);
    /** Current metadata and authorization facts only; no object-storage or remote I/O. */
    String lock(SecurityContext original, Request request);
    /** Called after the genuine native action is saved, in the same publication transaction. */
    void bindPublished(SecurityContext original, Request request, AgentReleaseSnapshot release);
}
