package io.saasforge.agent.application.runtime;

import io.saasforge.agent.core.run.AgentRun;
import io.saasforge.agent.core.scope.AgentRuntimeScope;
import io.saasforge.agent.core.support.AgentContracts;
import io.saasforge.agent.port.runtime.AgentRunRepository;

import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.Objects;

public class DefaultAgentRunWakeupService implements AgentRunWakeupService {

    private final AgentRunRepository runs;
    private final AgentAfterCommitActions afterCommit;
    private final AgentRunResumeCoordinator resumeCoordinator;

    public DefaultAgentRunWakeupService(
            AgentRunRepository runs,
            AgentRunResumeCoordinator resumeCoordinator,
            AgentAfterCommitActions afterCommit) {
        this.runs = Objects.requireNonNull(runs, "runs must not be null");
        this.afterCommit = Objects.requireNonNull(afterCommit);
        this.resumeCoordinator =
                Objects.requireNonNull(resumeCoordinator, "resumeCoordinator must not be null");
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void wake(Long tenantId, Long runId, AgentWakeReason reason) {
        Long requiredTenantId = AgentContracts.requirePositiveId(tenantId, "tenantId");
        Long requiredRunId = AgentContracts.requirePositiveId(runId, "runId");
        AgentWakeReason requiredReason = Objects.requireNonNull(reason, "reason must not be null");
        AgentRuntimeScope scope =
                runs.findScopeByTenantAndId(requiredTenantId, requiredRunId)
                        .orElseThrow(() -> new IllegalArgumentException("AGENT_RUN_NOT_FOUND"));
        AgentRun run =
                runs.findById(scope, requiredRunId)
                        .orElseThrow(() -> new IllegalArgumentException("AGENT_RUN_NOT_FOUND"));
        afterCommit.run(() -> resumeCoordinator.resumeIfReady(scope, run.id(), run.asyncJobId()));
    }
}
