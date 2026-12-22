package io.saasforge.agent.port.context;

import io.saasforge.agent.core.context.AgentContextItem;
import io.saasforge.agent.core.scope.AgentRuntimeScope;
import io.saasforge.ai.port.AiMessage;
import io.saasforge.security.SecurityContext;
import java.util.List;

/** Optional context only. Implementations cannot grant tools or system policy. */
public interface AgentContextSupplementPort {
    List<AgentContextItem> supplement(AgentContextSupplementRequest request);

    /** Conservative provenance of the exact sealed capture, retained across native compaction. */
    java.util.List<io.saasforge.agent.core.context.AgentSourceReference> sourceDependencies(
            AgentContextSupplementRequest request);

    /** Seal only exact text retained in the governed provider messages, before dispatch. */
    void retain(
            AgentRuntimeScope scope,
            Long runId,
            Long stepId,
            SecurityContext context,
            List<AiMessage> messages);
}
