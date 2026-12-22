package io.saasforge.agent.adapter.agentscope.state;

import io.agentscope.core.state.State;

import java.util.Map;

/** SDK persistence metadata describing one completely saved turn, never a reasoning cursor. */
public record AgentScopeTurnManifest(
        String sdkVersion,
        Long runId,
        Long sessionId,
        long fence,
        String turnId,
        Long modelObservationId,
        String finalJson,
        String finalDigest,
        Map<String, Long> revisions)
        implements State {
    public AgentScopeTurnManifest {
        revisions = Map.copyOf(revisions);
    }
}
