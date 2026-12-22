package io.saasforge.agent.adapter.agentscope.state;

import io.agentscope.core.state.State;

import java.util.Map;
import java.util.Set;

public record AgentScopeSuspensionManifest(
        String sdkVersion,
        Long runId,
        Long sessionId,
        long fence,
        Long modelObservationId,
        Set<String> pendingToolIds,
        Map<String, Long> revisions)
        implements State {
    public AgentScopeSuspensionManifest {
        pendingToolIds = Set.copyOf(pendingToolIds);
        revisions = Map.copyOf(revisions);
    }
}
