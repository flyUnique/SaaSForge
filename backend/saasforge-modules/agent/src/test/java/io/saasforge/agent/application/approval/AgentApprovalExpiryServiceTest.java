package io.saasforge.agent.application.approval;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import io.saasforge.agent.application.runtime.AgentRunHostService;
import io.saasforge.agent.core.approval.AgentApproval;
import io.saasforge.agent.core.approval.AgentApprovalMode;
import io.saasforge.agent.core.approval.AgentApprovalStatus;
import io.saasforge.agent.core.capability.AgentCapabilityRef;
import io.saasforge.agent.core.capability.AgentCapabilityRiskLevel;
import io.saasforge.agent.core.crypto.AgentPayloadDigest;
import io.saasforge.agent.core.payload.AgentStoredPayload;
import io.saasforge.agent.core.run.AgentRun;
import io.saasforge.agent.core.run.AgentRunStatus;
import io.saasforge.agent.core.run.AgentToolCall;
import io.saasforge.agent.core.run.AgentToolCallStatus;
import io.saasforge.agent.core.scope.AgentRuntimeScope;
import io.saasforge.agent.port.governance.AgentApprovalExpiryCandidate;
import io.saasforge.agent.port.governance.AgentApprovalRepository;
import io.saasforge.agent.port.runtime.AgentRunRepository;
import io.saasforge.agent.port.runtime.AgentToolCallRepository;
import io.saasforge.asynctask.core.AsyncJobControlService;

import org.junit.jupiter.api.Test;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;

class AgentApprovalExpiryServiceTest {

    private static final AgentRuntimeScope SCOPE = new AgentRuntimeScope(11L, 22L);
    private static final Instant NOW = Instant.parse("2026-08-26T11:00:00Z");
    private static final String HASH =
            "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa";

    @Test
    void expiresExactPendingApprovalAndToolThenFailsRunAndCancelsJobAfterCommit() {
        Fixture fixture = new Fixture(pendingApproval(), waitingTool());
        TransactionSynchronizationManager.initSynchronization();
        try {
            assertThat(fixture.service.expire(candidate(0L))).isTrue();

            verify(fixture.approvals)
                    .updateIfVersionMatches(
                            org.mockito.ArgumentMatchers.argThat(
                                    row -> row.status() == AgentApprovalStatus.EXPIRED),
                            eq(0L));
            verify(fixture.tools)
                    .updateIfVersionMatches(
                            org.mockito.ArgumentMatchers.argThat(
                                    row -> row.status() == AgentToolCallStatus.EXPIRED),
                            eq(1L));
            verify(fixture.coordinator).fail(SCOPE, 3001L, "AGENT_APPROVAL_EXPIRED");
            verifyNoInteractions(fixture.jobControl);

            TransactionSynchronizationManager.getSynchronizations()
                    .forEach(sync -> sync.afterCommit());
            verify(fixture.jobControl).cancel(SCOPE.tenantId(), SCOPE.sourceAppId(), 7001L);
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    void approveRaceMakesExpiryAnIdempotentNoOp() {
        Fixture fixture = new Fixture(approvedApproval(), waitingTool());

        assertThat(fixture.service.expire(candidate(1L))).isFalse();

        verify(fixture.approvals, never()).updateIfVersionMatches(any(), any(Long.class));
        verifyNoInteractions(fixture.tools, fixture.coordinator, fixture.jobControl);
    }

    @Test
    void changedCandidateVersionIsRetriedByLaterScanWithoutMutatingCurrentState() {
        Fixture fixture = new Fixture(pendingApproval(), waitingTool());

        assertThat(fixture.service.expire(candidate(9L))).isFalse();

        verify(fixture.approvals, never()).updateIfVersionMatches(any(), any(Long.class));
        verifyNoInteractions(fixture.tools, fixture.coordinator, fixture.jobControl);
    }

    @Test
    void mismatchedRunScopeIsRejectedBeforeApprovalOrToolMutation() {
        Fixture fixture = new Fixture(pendingApproval(), waitingTool());
        AgentRun wrongScopeRun = mock(AgentRun.class);
        when(wrongScopeRun.scope()).thenReturn(new AgentRuntimeScope(11L, 23L));
        when(wrongScopeRun.id()).thenReturn(3001L);
        when(wrongScopeRun.asyncJobId()).thenReturn(7001L);
        when(wrongScopeRun.status()).thenReturn(AgentRunStatus.WAITING_APPROVAL);
        when(fixture.runs.findByIdForUpdate(SCOPE, 3001L)).thenReturn(Optional.of(wrongScopeRun));

        assertThat(fixture.service.expire(candidate(0L))).isFalse();

        verifyNoInteractions(
                fixture.approvals, fixture.tools, fixture.coordinator, fixture.jobControl);
    }

    @Test
    void mismatchedToolStepIsRejectedBeforeMutation() {
        AgentToolCall wrongStepTool =
                AgentToolCall.propose(
                                5001L,
                                SCOPE,
                                3001L,
                                4002L,
                                8001L,
                                AgentCapabilityRef.of("company.update", 1),
                                storedPayload(),
                                digest(),
                                NOW.plus(Duration.ofDays(1)),
                                AgentCapabilityRiskLevel.IRREVERSIBLE_HIGH_RISK,
                                AgentApprovalMode.SINGLE,
                                "tool-call-1",
                                NOW.minus(Duration.ofMinutes(1)))
                        .waitForApproval(6001L, NOW.minus(Duration.ofSeconds(30)));
        Fixture fixture = new Fixture(pendingApproval(), wrongStepTool);

        assertThat(fixture.service.expire(candidate(0L))).isFalse();

        verify(fixture.approvals, never()).updateIfVersionMatches(any(), any(Long.class));
        verify(fixture.tools, never()).updateIfVersionMatches(any(), any(Long.class));
        verifyNoInteractions(fixture.coordinator, fixture.jobControl);
    }

    @Test
    void runThatAlreadyResumedMakesExpiryAnIdempotentNoOp() {
        Fixture fixture = new Fixture(pendingApproval(), waitingTool());
        AgentRun resumedRun = mock(AgentRun.class);
        when(resumedRun.scope()).thenReturn(SCOPE);
        when(resumedRun.id()).thenReturn(3001L);
        when(resumedRun.asyncJobId()).thenReturn(7001L);
        when(resumedRun.status()).thenReturn(AgentRunStatus.RUNNING);
        when(fixture.runs.findByIdForUpdate(SCOPE, 3001L)).thenReturn(Optional.of(resumedRun));

        assertThat(fixture.service.expire(candidate(0L))).isFalse();

        verifyNoInteractions(
                fixture.approvals, fixture.tools, fixture.coordinator, fixture.jobControl);
    }

    private static AgentApprovalExpiryCandidate candidate(long versionNo) {
        return new AgentApprovalExpiryCandidate(SCOPE, 6001L, 3001L, 5001L, 7001L, NOW, versionNo);
    }

    private static AgentApproval pendingApproval() {
        return AgentApproval.create(
                6001L,
                SCOPE,
                3001L,
                4001L,
                5001L,
                7001L,
                AgentApprovalMode.SINGLE,
                AgentCapabilityRiskLevel.IRREVERSIBLE_HIGH_RISK,
                storedPayload(),
                digest(),
                NOW,
                NOW.minus(Duration.ofMinutes(1)));
    }

    private static AgentApproval approvedApproval() {
        return AgentApproval.rehydrate(
                6001L,
                SCOPE,
                3001L,
                4001L,
                5001L,
                7001L,
                AgentApprovalMode.SINGLE,
                AgentCapabilityRiskLevel.IRREVERSIBLE_HIGH_RISK,
                storedPayload(),
                digest(),
                AgentApprovalStatus.APPROVED,
                1,
                1,
                NOW,
                NOW.minus(Duration.ofMinutes(1)),
                null,
                null,
                1L);
    }

    private static AgentToolCall waitingTool() {
        return AgentToolCall.propose(
                        5001L,
                        SCOPE,
                        3001L,
                        4001L,
                        8001L,
                        AgentCapabilityRef.of("company.update", 1),
                        storedPayload(),
                        digest(),
                        NOW.plus(Duration.ofDays(1)),
                        AgentCapabilityRiskLevel.IRREVERSIBLE_HIGH_RISK,
                        AgentApprovalMode.SINGLE,
                        "tool-call-1",
                        NOW.minus(Duration.ofMinutes(1)))
                .waitForApproval(6001L, NOW.minus(Duration.ofSeconds(30)));
    }

    private static AgentStoredPayload storedPayload() {
        return new AgentStoredPayload("{}", HASH);
    }

    private static AgentPayloadDigest digest() {
        return new AgentPayloadDigest(HASH);
    }

    private static final class Fixture {
        private final AgentApprovalRepository approvals = mock(AgentApprovalRepository.class);
        private final AgentRunRepository runs = mock(AgentRunRepository.class);
        private final AgentToolCallRepository tools = mock(AgentToolCallRepository.class);
        private final AgentRunHostService coordinator = mock(AgentRunHostService.class);
        private final AsyncJobControlService jobControl = mock(AsyncJobControlService.class);
        private final AgentApprovalExpiryService service;

        private Fixture(AgentApproval approval, AgentToolCall tool) {
            AgentRun run = mock(AgentRun.class);
            when(run.scope()).thenReturn(SCOPE);
            when(run.id()).thenReturn(3001L);
            when(run.asyncJobId()).thenReturn(7001L);
            when(run.status()).thenReturn(AgentRunStatus.WAITING_APPROVAL);
            when(runs.findById(SCOPE, 3001L)).thenReturn(Optional.of(run));
            when(run.threadId()).thenReturn(1001L);
            when(run.agentReleaseId()).thenReturn(2001L);
            var identity = mock(io.saasforge.agent.core.run.AgentRunIdentitySnapshot.class);
            when(identity.principalType())
                    .thenReturn(io.saasforge.security.PrincipalType.SYS_USER);
            when(identity.principalId()).thenReturn(501L);
            when(run.identitySnapshot()).thenReturn(identity);
            var leases = mock(io.saasforge.agent.port.session.AgentSessionLeaseRepository.class);
            when(leases.withSessionLock(any(), any()))
                    .thenAnswer(
                            call -> ((java.util.function.Supplier<?>) call.getArgument(1)).get());
            when(runs.findByIdForUpdate(SCOPE, 3001L)).thenReturn(Optional.of(run));
            when(approvals.findByIdForUpdate(SCOPE, 6001L)).thenReturn(Optional.of(approval));
            when(tools.findByIdForUpdate(SCOPE, 5001L)).thenReturn(Optional.of(tool));
            when(approvals.updateIfVersionMatches(any(), any(Long.class))).thenReturn(true);
            when(tools.updateIfVersionMatches(any(), any(Long.class))).thenReturn(true);
            service =
                    new AgentApprovalExpiryService(
                            approvals,
                            runs,
                            tools,
                            coordinator,
                            jobControl,
                            new DirectTransactions(),
                            Clock.fixed(NOW, ZoneOffset.UTC),
                            leases,
                            new io.saasforge.agent.application.runtime.AgentAfterCommitActions(
                                    new DirectTransactions()));
        }
    }

    private static final class DirectTransactions implements TransactionOperations {
        @Override
        public <T> T execute(TransactionCallback<T> action) throws TransactionException {
            return action.doInTransaction(new SimpleTransactionStatus());
        }
    }
}
