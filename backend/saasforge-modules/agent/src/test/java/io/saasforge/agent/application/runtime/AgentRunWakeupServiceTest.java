package io.saasforge.agent.application.runtime;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import io.saasforge.agent.core.run.AgentRun;
import io.saasforge.agent.core.scope.AgentRuntimeScope;
import io.saasforge.agent.port.runtime.AgentRunRepository;

import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.Optional;

class AgentRunWakeupServiceTest {
    private static final AgentRuntimeScope SCOPE = new AgentRuntimeScope(11L, 22L);

    @Test
    void approvalAndRejectionSignalAfterCommitWithoutMutatingRunUnderApprovalLock() {
        for (var reason : AgentWakeReason.values()) {
            var runs = mock(AgentRunRepository.class);
            var resume = mock(AgentRunResumeCoordinator.class);
            var run = mock(AgentRun.class);
            when(run.id()).thenReturn(1L);
            when(run.asyncJobId()).thenReturn(2L);
            when(runs.findScopeByTenantAndId(11L, 1L)).thenReturn(Optional.of(SCOPE));
            when(runs.findById(SCOPE, 1L)).thenReturn(Optional.of(run));
            var service =
                    new DefaultAgentRunWakeupService(
                            runs,
                            resume,
                            new AgentAfterCommitActions(
                                    TransactionOperations.withoutTransaction()));
            TransactionSynchronizationManager.initSynchronization();
            try {
                service.wake(11L, 1L, reason);
                verifyNoInteractions(resume);
                for (var callback : TransactionSynchronizationManager.getSynchronizations())
                    callback.afterCommit();
                verify(resume).resumeIfReady(SCOPE, 1L, 2L);
            } finally {
                TransactionSynchronizationManager.clearSynchronization();
            }
        }
    }

    @Test
    void missingScopeNeverSignals() {
        var runs = mock(AgentRunRepository.class);
        var resume = mock(AgentRunResumeCoordinator.class);
        var service =
                new DefaultAgentRunWakeupService(
                        runs,
                        resume,
                        new AgentAfterCommitActions(TransactionOperations.withoutTransaction()));
        assertThatThrownBy(() -> service.wake(11L, 1L, AgentWakeReason.APPROVAL_DECIDED))
                .hasMessageContaining("AGENT_RUN_NOT_FOUND");
        verifyNoInteractions(resume);
    }
}
