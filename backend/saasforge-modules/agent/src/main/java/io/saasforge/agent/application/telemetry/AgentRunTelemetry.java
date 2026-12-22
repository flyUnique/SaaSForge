package io.saasforge.agent.application.telemetry;

import io.saasforge.agent.application.security.AgentCallerContexts;
import io.saasforge.agent.core.run.AgentRun;
import io.saasforge.agent.core.support.AgentContracts;
import io.saasforge.agent.port.AgentMetrics;
import io.saasforge.security.SecurityContext;

import java.util.Locale;
import java.util.Objects;

/** Process metrics count only committed transitions under the run's trusted execution scope. */
public final class AgentRunTelemetry {
    private final AgentMetrics metrics;

    public AgentRunTelemetry(AgentMetrics metrics) {
        this.metrics = Objects.requireNonNull(metrics);
    }

    public void transition(AgentRun run, String eventType, SecurityContext actor) {
        if (actor != null) {
            AgentCallerContexts.requireAuthenticated(actor);
            if (!actor.appId().equals(run.scope().sourceAppId())
                    || !actor.tenantId().equals(run.scope().tenantId())) {
                throw new IllegalArgumentException("AGENT_RUN_SCOPE_MISMATCH");
            }
        } else {
            AgentContracts.requirePositiveId(run.asyncJobId(), "asyncJobId");
        }
        AgentMetricsAfterCommit.record(
                () -> metrics.recordRunTransition(
                        run.status().name(),
                        eventType.toLowerCase(Locale.ROOT).replaceFirst("^run_", "")));
    }
}
