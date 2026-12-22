package io.saasforge.agent.port.context;

import io.saasforge.agent.core.run.AgentRun;
import io.saasforge.security.SecurityContext;
import java.util.List;

/**
 * External source adapter. Projection reads immutable accepted facts; reads reauthorize sources.
 * Both operations may run inside message visibility or canonical-output transactions and must
 * use previously prepared, locally revalidatable evidence without network I/O.
 */
public interface AgentOutputReferencePort {
    List<Long> acceptedReferences(AgentRun run, Long modelObservationId, Long messageId, String outputDigest);

    AgentOutputReference read(SecurityContext context, Long referenceId);

    record AgentOutputReference(Long id, Long runId, Long messageId, String sourceReference,
                     String kind, String title, String text) {
        public AgentOutputReference {
            if (id == null || id <= 0 || runId == null || runId <= 0 || messageId == null || messageId <= 0
                    || sourceReference == null || sourceReference.isBlank()
                    || kind == null || kind.isBlank() || title == null || title.isBlank() || text == null || text.isBlank()) {
                throw new IllegalArgumentException("AGENT_OUTPUT_REFERENCE_INVALID");
            }
        }

        @Override public String toString() {
            return "AgentOutputReference[id=" + id + ", runId=" + runId + "]";
        }
    }
}
