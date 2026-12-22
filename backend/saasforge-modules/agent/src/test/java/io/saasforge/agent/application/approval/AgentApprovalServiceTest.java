package io.saasforge.agent.application.approval;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.saasforge.agent.application.query.AgentGovernanceQueries;
import io.saasforge.agent.application.query.AgentGovernanceViews;
import io.saasforge.agent.application.runtime.AgentRunWakeupService;
import io.saasforge.agent.application.runtime.AgentWakeReason;
import io.saasforge.agent.core.approval.AgentApproval;
import io.saasforge.agent.core.approval.AgentApprovalDecision;
import io.saasforge.agent.core.approval.AgentApprovalDecisionValue;
import io.saasforge.agent.core.approval.AgentApprovalMode;
import io.saasforge.agent.core.approval.AgentApprovalStatus;
import io.saasforge.agent.core.capability.AgentCapabilityRiskLevel;
import io.saasforge.agent.core.crypto.AgentPayloadDigest;
import io.saasforge.agent.core.payload.AgentStoredPayload;
import io.saasforge.agent.core.run.AgentRun;
import io.saasforge.agent.core.run.AgentRunIdentitySnapshot;
import io.saasforge.agent.core.run.AgentRunStatus;
import io.saasforge.agent.core.scope.AgentRuntimeScope;
import io.saasforge.agent.core.thread.AgentMessageSequenceAllocation;
import io.saasforge.agent.core.thread.AgentThread;
import io.saasforge.agent.port.AgentMetrics;
import io.saasforge.agent.port.governance.AgentApprovalExpiryCandidate;
import io.saasforge.agent.port.governance.AgentApprovalRepository;
import io.saasforge.agent.port.runtime.AgentRunDeliveryCandidate;
import io.saasforge.agent.port.runtime.AgentRunPageQuery;
import io.saasforge.agent.port.runtime.AgentRunRepository;
import io.saasforge.agent.port.runtime.AgentRunWakeCandidate;
import io.saasforge.agent.port.runtime.AgentThreadRepository;
import io.saasforge.error.ApplicationException;
import io.saasforge.security.AppContext;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityDataScope;
import io.saasforge.security.TenantContext;

import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionOperations;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Queue;
import java.util.Set;

class AgentApprovalServiceTest {

    private static final AgentRuntimeScope SCOPE = new AgentRuntimeScope(11L, 22L);
    private static final Instant NOW = Instant.parse("2026-08-27T15:00:00Z");
    private static final String HASH =
            "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa";

    @Test
    void approvingPendingSingleApprovalRecordsDecisionUpdatesApprovalAndWakesRun() {
        InMemoryApprovalRepository approvals = new InMemoryApprovalRepository();
        InMemoryRunRepository runs = new InMemoryRunRepository();
        InMemoryThreadRepository threads = new InMemoryThreadRepository();
        RecordingWakeupService wakeups = new RecordingWakeupService();
        approvals.rows.put(7001L, approval(7001L, AgentApprovalStatus.PENDING));
        runs.rows.put(6001L, run(6001L, 1001L));
        threads.rows.put(1001L, thread(1001L, 601L));
        AgentApprovalService service = service(approvals, runs, threads, wakeups, 8001L);

        AgentGovernanceViews.ApprovalDecisionResult result =
                service.decide(
                        securityContext(501L),
                        new AgentGovernanceQueries.DecideApproval(
                                7001L,
                                AgentApprovalDecisionValue.APPROVE,
                                "decision-event-1",
                                "approved"));

        assertThat(result.changed()).isTrue();
        assertThat(result.idempotentReplay()).isFalse();
        assertThat(result.detail().approval().status()).isEqualTo(AgentApprovalStatus.APPROVED);
        assertThat(approvals.insertedDecisions).hasSize(1);
        assertThat(approvals.insertedDecisions.getFirst().decisionEventId())
                .isEqualTo("decision-event-1");
        assertThat(approvals.rows.get(7001L).status()).isEqualTo(AgentApprovalStatus.APPROVED);
        assertThat(wakeups.calls)
                .containsExactly(new WakeupCall(11L, 6001L, AgentWakeReason.APPROVAL_DECIDED));
    }

    @Test
    void decidingApprovalRecordsMetricOnlyForNewDecisionEvent() {
        InMemoryApprovalRepository approvals = new InMemoryApprovalRepository();
        InMemoryRunRepository runs = new InMemoryRunRepository();
        InMemoryThreadRepository threads = new InMemoryThreadRepository();
        RecordingWakeupService wakeups = new RecordingWakeupService();

        RecordingMetrics metrics = new RecordingMetrics();
        approvals.rows.put(7001L, approval(7001L, AgentApprovalStatus.PENDING));
        runs.rows.put(6001L, run(6001L, 1001L));
        threads.rows.put(1001L, thread(1001L, 601L));
        AgentApprovalService service =
                service(approvals, runs, threads, wakeups, metrics, 8001L);
        AgentGovernanceQueries.DecideApproval command =
                new AgentGovernanceQueries.DecideApproval(
                        7001L, AgentApprovalDecisionValue.APPROVE, "decision-event-1", "approved");

        service.decide(securityContext(501L), command);
        service.decide(securityContext(501L), command);

        assertThat(metrics.approvals).containsExactly(new ApprovalMetric("approve", "success"));
    }

    @Test
    void duplicateDecisionEventReturnsReplayAndDoesNotWakeAgain() {
        InMemoryApprovalRepository approvals = new InMemoryApprovalRepository();
        InMemoryRunRepository runs = new InMemoryRunRepository();
        InMemoryThreadRepository threads = new InMemoryThreadRepository();
        RecordingWakeupService wakeups = new RecordingWakeupService();
        approvals.rows.put(7001L, approval(7001L, AgentApprovalStatus.APPROVED));
        approvals.decisions.put(
                "decision-event-1",
                decision(8001L, 7001L, AgentApprovalDecisionValue.APPROVE, 501L));
        runs.rows.put(6001L, run(6001L, 1001L));
        threads.rows.put(1001L, thread(1001L, 601L));
        AgentApprovalService service = service(approvals, runs, threads, wakeups, 8002L);

        AgentGovernanceViews.ApprovalDecisionResult result =
                service.decide(
                        securityContext(501L),
                        new AgentGovernanceQueries.DecideApproval(
                                7001L,
                                AgentApprovalDecisionValue.APPROVE,
                                "decision-event-1",
                                "approved"));

        assertThat(result.changed()).isFalse();
        assertThat(result.idempotentReplay()).isTrue();
        assertThat(approvals.insertedDecisions).isEmpty();
        assertThat(wakeups.calls).isEmpty();
    }

    @Test
    void rejectingPendingApprovalRecordsDecisionUpdatesApprovalAndWakesRunForTerminalTransition() {
        InMemoryApprovalRepository approvals = new InMemoryApprovalRepository();
        InMemoryRunRepository runs = new InMemoryRunRepository();
        InMemoryThreadRepository threads = new InMemoryThreadRepository();
        RecordingWakeupService wakeups = new RecordingWakeupService();
        approvals.rows.put(7001L, approval(7001L, AgentApprovalStatus.PENDING));
        runs.rows.put(6001L, run(6001L, 1001L));
        threads.rows.put(1001L, thread(1001L, 601L));
        AgentApprovalService service = service(approvals, runs, threads, wakeups, 8001L);

        AgentGovernanceViews.ApprovalDecisionResult result =
                service.decide(
                        securityContext(501L),
                        new AgentGovernanceQueries.DecideApproval(
                                7001L,
                                AgentApprovalDecisionValue.REJECT,
                                "decision-event-1",
                                "policy rejected"));

        assertThat(result.changed()).isTrue();
        assertThat(result.idempotentReplay()).isFalse();
        assertThat(result.detail().approval().status()).isEqualTo(AgentApprovalStatus.REJECTED);
        assertThat(approvals.insertedDecisions).hasSize(1);
        assertThat(approvals.rows.get(7001L).status()).isEqualTo(AgentApprovalStatus.REJECTED);
        assertThat(wakeups.calls)
                .containsExactly(new WakeupCall(11L, 6001L, AgentWakeReason.APPROVAL_REJECTED));
    }

    @Test
    void rejectsSelfApprovalBeforeWritingDecision() {
        InMemoryApprovalRepository approvals = new InMemoryApprovalRepository();
        InMemoryRunRepository runs = new InMemoryRunRepository();
        InMemoryThreadRepository threads = new InMemoryThreadRepository();
        RecordingWakeupService wakeups = new RecordingWakeupService();
        approvals.rows.put(7001L, approval(7001L, AgentApprovalStatus.PENDING));
        runs.rows.put(6001L, run(6001L, 1001L));
        threads.rows.put(1001L, thread(1001L, 501L));
        AgentApprovalService service = service(approvals, runs, threads, wakeups, 8001L);

        assertThatThrownBy(
                        () ->
                                service.decide(
                                        securityContext(501L),
                                        new AgentGovernanceQueries.DecideApproval(
                                                7001L,
                                                AgentApprovalDecisionValue.APPROVE,
                                                "decision-event-1",
                                                "approved")))
                .isInstanceOf(ApplicationException.class)
                .extracting("errorCode")
                .isEqualTo("AGENT_APPROVAL_SELF_DECISION_DENIED");

        assertThat(approvals.insertedDecisions).isEmpty();
        assertThat(wakeups.calls).isEmpty();
    }

    private static AgentApprovalService service(
            InMemoryApprovalRepository approvals,
            InMemoryRunRepository runs,
            InMemoryThreadRepository threads,
            RecordingWakeupService wakeups,
            Long... ids) {
        return service(
                approvals, runs, threads, wakeups, AgentMetrics.noop(), ids);
    }

    private static AgentApprovalService service(
            InMemoryApprovalRepository approvals,
            InMemoryRunRepository runs,
            InMemoryThreadRepository threads,
            RecordingWakeupService wakeups,
            AgentMetrics metrics,
            Long... ids) {
        Queue<Long> queue = new ArrayDeque<>(List.of(ids));
        return new AgentApprovalService(
                approvals,
                runs,
                threads,
                wakeups,
                transactions(),
                () -> Optional.ofNullable(queue.poll()).orElse(9999L),
                java.time.Clock.fixed(NOW, java.time.ZoneOffset.UTC),
                metrics);
    }

    private static TransactionOperations transactions() {
        return new TransactionOperations() {
            @Override
            public <T> T execute(TransactionCallback<T> action) {
                return action.doInTransaction(null);
            }
        };
    }

    private static SecurityContext securityContext(Long principalId) {
        return new SecurityContext(
                new TenantContext(SCOPE.tenantId(), "tenant-a", "COMPANY", "Tenant A", 1L),
                new AppContext(SCOPE.sourceAppId(), "platform", "Platform Console", 1L),
                Set.of(SCOPE.tenantId()),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, principalId, "Admin " + principalId, "INTERNAL"),
                Set.of("OPS"),
                Set.of("agent:approval:decide"),
                List.of(new SecurityDataScope("agent:approval", DataScopeType.ALL, null)),
                null,
                Set.of(),
                Set.of(),
                "trace-approval",
                AuthenticationMethod.BEARER,
                9001L);
    }

    private static AgentApproval approval(Long id, AgentApprovalStatus status) {
        return AgentApproval.rehydrate(
                id,
                SCOPE,
                6001L,
                4001L,
                5001L,
                3001L,
                AgentApprovalMode.SINGLE,
                AgentCapabilityRiskLevel.REVERSIBLE_WRITE,
                storedPayload(),
                new AgentPayloadDigest(HASH),
                status,
                1,
                status == AgentApprovalStatus.APPROVED ? 1 : 0,
                NOW.plusSeconds(900),
                NOW.minusSeconds(60),
                null,
                null,
                2L);
    }

    private static AgentApprovalDecision decision(
            Long id, Long approvalId, AgentApprovalDecisionValue value, Long actorId) {
        return new AgentApprovalDecision(
                id,
                SCOPE,
                approvalId,
                "decision-event-1",
                1,
                value,
                PrincipalType.SYS_USER,
                actorId,
                "approved",
                new AgentPayloadDigest(HASH),
                NOW);
    }

    private static AgentRun run(Long runId, Long threadId) {
        return AgentRun.rehydrate(
                runId,
                SCOPE,
                threadId,
                2001L,
                5001L,
                3001L,
                "run-idem",
                HASH,
                AgentRunStatus.WAITING_APPROVAL,
                new AgentRunIdentitySnapshot(
                        SCOPE.sourceAppId(),
                        "platform",
                        "Platform Console",
                        1L,
                        SCOPE.tenantId(),
                        PrincipalType.SYS_USER,
                        501L,
                        AuthenticationMethod.BEARER,
                        9001L,
                        "trace-run",
                        HASH,
                        HASH,
                        HASH,
                        HASH),
                NOW.minusSeconds(120),
                NOW.plusSeconds(900),
                NOW.minusSeconds(100),
                null,
                null,
                null,
                8L,
                3L);
    }

    private static AgentThread thread(Long threadId, Long creatorId) {
        return new AgentThread(
                threadId,
                SCOPE,
                1001L,
                2001L,
                PrincipalType.SYS_USER,
                creatorId,
                AuthenticationMethod.BEARER,
                "thread-idem",
                HASH,
                3,
                NOW.minusSeconds(180),
                1L);
    }

    private static AgentStoredPayload storedPayload() {
        return new AgentStoredPayload("{}", HASH);
    }

    private record WakeupCall(Long tenantId, Long runId, AgentWakeReason reason) {}

    private record ApprovalMetric(String action, String outcome) {}

    private static final class RecordingMetrics implements AgentMetrics {

        private final List<ApprovalMetric> approvals = new ArrayList<>();

        @Override
        public void recordRunTransition(String status, String outcome) {}

        @Override
        public void recordModelTurn(
                String providerCode,
                String outcome,
                long promptTokens,
                long completionTokens,
                Duration duration) {}

        @Override
        public void recordToolCall(String capabilityCode, String outcome, Duration duration) {}

        @Override
        public void recordApproval(String action, String outcome) {
            approvals.add(new ApprovalMetric(action, outcome));
        }

        @Override
        public void recordPolicyMutation(String action, String outcome) {}
    }

    private static final class RecordingWakeupService implements AgentRunWakeupService {

        private final List<WakeupCall> calls = new ArrayList<>();

        @Override
        public void wake(Long tenantId, Long runId, AgentWakeReason reason) {
            calls.add(new WakeupCall(tenantId, runId, reason));
        }
    }

    private static final class InMemoryApprovalRepository implements AgentApprovalRepository {

        private final Map<Long, AgentApproval> rows = new HashMap<>();
        private final Map<String, AgentApprovalDecision> decisions = new HashMap<>();
        private final List<AgentApprovalDecision> insertedDecisions = new ArrayList<>();

        @Override
        public void insert(AgentApproval approval) {
            rows.put(approval.id(), approval);
        }

        @Override
        public Optional<AgentApproval> findById(AgentRuntimeScope scope, Long approvalId) {
            return Optional.ofNullable(rows.get(approvalId))
                    .filter(approval -> approval.scope().equals(scope));
        }

        @Override
        public Optional<AgentApproval> findByIdForUpdate(AgentRuntimeScope scope, Long approvalId) {
            return findById(scope, approvalId);
        }

        @Override
        public List<AgentApproval> findPendingByRunId(AgentRuntimeScope scope, Long runId) {
            return rows.values().stream()
                    .filter(approval -> approval.scope().equals(scope))
                    .filter(approval -> approval.runId().equals(runId))
                    .filter(approval -> approval.status() == AgentApprovalStatus.PENDING)
                    .toList();
        }

        @Override
        public List<AgentApproval> listPending(
                AgentRuntimeScope scope, long afterIdExclusive, int limit) {
            return List.of();
        }

        @Override
        public List<AgentApprovalExpiryCandidate> listDueCandidates(
                Instant now, Instant afterExpiresAt, long afterIdExclusive, int limit) {
            return List.of();
        }

        @Override
        public int cancelAllPendingForRun(
                AgentRuntimeScope scope, Long runId, Instant cancelledAt) {
            return 0;
        }

        @Override
        public void insertDecision(AgentApprovalDecision decision) {
            insertedDecisions.add(decision);
            decisions.put(decision.decisionEventId(), decision);
        }

        @Override
        public Optional<AgentApprovalDecision> findDecisionByEventId(
                AgentRuntimeScope scope, String decisionEventId) {
            return Optional.ofNullable(decisions.get(decisionEventId))
                    .filter(decision -> decision.scope().equals(scope));
        }

        @Override
        public List<AgentApprovalDecision> findDecisions(AgentRuntimeScope scope, Long approvalId) {
            return decisions.values().stream()
                    .filter(decision -> decision.scope().equals(scope))
                    .filter(decision -> decision.approvalId().equals(approvalId))
                    .sorted(Comparator.comparing(AgentApprovalDecision::id))
                    .toList();
        }

        @Override
        public boolean updateIfVersionMatches(AgentApproval next, long expectedVersionNo) {
            AgentApproval current = rows.get(next.id());
            if (current == null || current.versionNo() != expectedVersionNo) {
                return false;
            }
            rows.put(next.id(), next);
            return true;
        }
    }

    private static final class InMemoryRunRepository implements AgentRunRepository {

        private final Map<Long, AgentRun> rows = new HashMap<>();

        @Override
        public void insert(AgentRun run) {
            rows.put(run.id(), run);
        }

        @Override
        public Optional<AgentRuntimeScope> findScopeByTenantAndId(Long tenantId, Long runId) {
            return findById(SCOPE, runId).map(AgentRun::scope);
        }

        @Override
        public List<AgentRunWakeCandidate> listApprovalResumeCandidates(
                long afterRunIdExclusive, int limit) {
            return List.of();
        }

        @Override
        public List<AgentRunDeliveryCandidate> listDeliveryReconciliationCandidates(
                long afterRunIdExclusive, int limit) {
            return List.of();
        }

        @Override
        public Optional<AgentRun> findByThreadAndIdempotencyKey(
                AgentRuntimeScope scope, Long threadId, String idempotencyKey) {
            return Optional.empty();
        }

        @Override
        public Optional<AgentRun> findById(AgentRuntimeScope scope, Long runId) {
            return Optional.ofNullable(rows.get(runId)).filter(run -> run.scope().equals(scope));
        }

        @Override
        public Optional<AgentRun> findByIdForUpdate(AgentRuntimeScope scope, Long runId) {
            return findById(scope, runId);
        }

        @Override
        public Optional<AgentRun> findActiveByThreadId(AgentRuntimeScope scope, Long threadId) {
            return Optional.empty();
        }

        @Override
        public List<Summary> listSummaries(AgentRuntimeScope scope, AgentRunPageQuery query) {
            return List.of();
        }

        @Override
        public boolean updateIfVersionMatches(AgentRun next, long expectedVersionNo) {
            return false;
        }

        @Override
        public boolean approvalResumeReady(io.saasforge.agent.core.scope.AgentRuntimeScope scope, Long runId) {
                throw new UnsupportedOperationException("AGENT_APPROVAL_WAKE_QUERY_UNAVAILABLE");
            }

        @Override
        public boolean existsByRelease(io.saasforge.metadata.MetadataOwner releaseScope, Long releaseId) {
                return false;
            }
    }

    private static final class InMemoryThreadRepository implements AgentThreadRepository {

        private final Map<Long, AgentThread> rows = new HashMap<>();

        @Override
        public AgentThread insert(AgentThread thread) {
            rows.put(thread.id(), thread);
            return thread;
        }

        @Override
        public Optional<AgentThread> findById(AgentRuntimeScope scope, Long threadId) {
            return Optional.ofNullable(rows.get(threadId))
                    .filter(thread -> thread.scope().equals(scope));
        }

        @Override
        public Optional<AgentThread> findByIdForUpdate(AgentRuntimeScope scope, Long threadId) {
            return findById(scope, threadId);
        }

        @Override
        public Optional<AgentThread> findByCreatorAndIdempotencyKey(
                AgentRuntimeScope scope,
                PrincipalType creatorType,
                Long creatorId,
                String idempotencyKey) {
            return Optional.empty();
        }

        @Override
        public Optional<AgentMessageSequenceAllocation> advanceMessageSequence(
                AgentRuntimeScope scope,
                Long threadId,
                long expectedVersionNo,
                long expectedLastSequence,
                Instant now) {
            return Optional.empty();
        }

        @Override
        public java.util.List<io.saasforge.agent.core.thread.AgentThread> listByCreator(io.saasforge.agent.core.scope.AgentRuntimeScope scope, io.saasforge.security.PrincipalType creatorType,
                    Long creatorId, long beforeIdExclusive, int limit) {
                throw new UnsupportedOperationException("agent thread listing is not supported by this adapter");
            }

        @Override
        public java.util.Optional<Long> findLatestRunId(io.saasforge.agent.core.scope.AgentRuntimeScope scope, Long threadId) {
                throw new UnsupportedOperationException("agent latest run query is not supported by this adapter");
            }
    }
}
