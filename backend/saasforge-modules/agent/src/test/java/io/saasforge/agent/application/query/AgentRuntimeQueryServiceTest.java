package io.saasforge.agent.application.query;


import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.agent.core.approval.AgentApprovalMode;
import io.saasforge.agent.core.capability.AgentCapabilityRef;
import io.saasforge.agent.core.capability.AgentCapabilityRiskLevel;
import io.saasforge.agent.core.crypto.AgentPayloadDigest;
import io.saasforge.agent.core.payload.AgentStoredPayload;
import io.saasforge.agent.core.run.AgentRun;
import io.saasforge.agent.core.run.AgentRunIdentitySnapshot;
import io.saasforge.agent.core.run.AgentRunResult;
import io.saasforge.agent.core.run.AgentRunStatus;
import io.saasforge.agent.core.run.AgentRunStep;
import io.saasforge.agent.core.run.AgentRunStepStatus;
import io.saasforge.agent.core.run.AgentRunStepType;
import io.saasforge.agent.core.run.AgentToolCall;
import io.saasforge.agent.core.run.AgentToolCallStatus;
import io.saasforge.agent.core.scope.AgentMetadataNotFoundException;
import io.saasforge.agent.core.scope.AgentRuntimeScope;
import io.saasforge.agent.core.thread.AgentMessageSequenceAllocation;
import io.saasforge.agent.core.thread.AgentThread;
import io.saasforge.agent.port.runtime.AgentRunDeliveryCandidate;
import io.saasforge.agent.port.runtime.AgentRunPageQuery;
import io.saasforge.agent.port.runtime.AgentRunRepository;
import io.saasforge.agent.port.runtime.AgentRunResultRepository;
import io.saasforge.agent.port.runtime.AgentRunStepRepository;
import io.saasforge.agent.port.runtime.AgentRunWakeCandidate;
import io.saasforge.agent.port.runtime.AgentThreadRepository;
import io.saasforge.agent.port.runtime.AgentToolCallRepository;
import io.saasforge.security.AppContext;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityDataScope;
import io.saasforge.security.TenantContext;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

class AgentRuntimeQueryServiceTest {

    private static final ObjectMapper OBJECT_MAPPER = new tools.jackson.databind.json.JsonMapper();
    private static final AgentRuntimeScope SCOPE = new AgentRuntimeScope(11L, 22L);
    private static final Instant NOW = Instant.parse("2026-08-27T10:00:00Z");
    private static final String HASH =
            "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa";

    @Test
    void listRunsUsesScopedKeysetQueryAndFiltersToCurrentPrincipalThreads() {
        InMemoryRunRepository runs = new InMemoryRunRepository();
        InMemoryThreadRepository threads = new InMemoryThreadRepository();
        threads.rows.put(1001L, thread(1001L, 501L));
        threads.rows.put(1002L, thread(1002L, 502L));
        runs.rows.put(3001L, run(3001L, 1001L, AgentRunStatus.RUNNING, "trace-visible"));
        runs.rows.put(3002L, run(3002L, 1002L, AgentRunStatus.RUNNING, "trace-other"));
        AgentRuntimeQueryService service =
                service(
                        runs,
                        threads,
                        new InMemoryStepRepository(),
                        new InMemoryToolCallRepository(),
                        new InMemoryResultRepository());

        AgentRuntimeViews.RunPage page =
                service.listRuns(
                        securityContext(501L),
                        new AgentRuntimeQueries.Runs(
                                Set.of(AgentRunStatus.RUNNING),
                                NOW.minus(Duration.ofHours(1)),
                                NOW.plus(Duration.ofHours(1)),
                                null,
                                20));

        assertThat(runs.lastQuery.statuses()).containsExactly(AgentRunStatus.RUNNING);
        assertThat(runs.lastQuery.fetchLimit()).isEqualTo(21);
        assertThat(runs.lastQuery.creatorType()).isEqualTo(PrincipalType.SYS_USER);
        assertThat(runs.lastQuery.creatorId()).isEqualTo(501L);
        assertThat(threads.findByIdCount).isZero();
        assertThat(page.items())
                .extracting(AgentRuntimeViews.RunSummary::runId)
                .containsExactly(3001L);
        assertThat(page.items().getFirst().traceId()).isEqualTo("trace-visible");
    }

    @Test
    void listsOwnedRunsBeforeLimitingEvenWhenTheNewestRunsAreNotVisible() {
        var runs = new InMemoryRunRepository();
        var threads = new InMemoryThreadRepository();
        threads.rows.put(1001L, thread(1001L, 501L));
        threads.rows.put(1002L, thread(1002L, 502L));
        for (long id = 1; id <= 6; id++) {
            runs.rows.put(id, run(id, id > 3 ? 1002L : 1001L, AgentRunStatus.RUNNING, "trace-" + id));
        }
        var service = service(runs, threads, new InMemoryStepRepository(),
                new InMemoryToolCallRepository(), new InMemoryResultRepository());
        var first = service.listRuns(securityContext(501L), runQuery(2, null));
        assertThat(first.items()).extracting(AgentRuntimeViews.RunSummary::runId).containsExactly(3L, 2L);
        assertThat(first.nextRunId()).isEqualTo(2L);
        var second = service.listRuns(securityContext(501L), runQuery(2, first.nextRunId()));
        assertThat(second.items()).extracting(AgentRuntimeViews.RunSummary::runId).containsExactly(1L);
        assertThat(second.nextRunId()).isNull();
    }

    @Test
    void keepsTheCursorAtTheLargestPublicPageSize() {
        var runs = new InMemoryRunRepository();
        var threads = new InMemoryThreadRepository();
        threads.rows.put(1001L, thread(1001L, 501L));
        for (long id = 1; id <= 501; id++) {
            runs.rows.put(id, run(id, 1001L, AgentRunStatus.RUNNING, "trace-" + id));
        }
        var service = service(runs, threads, new InMemoryStepRepository(),
                new InMemoryToolCallRepository(), new InMemoryResultRepository());
        var first = service.listRuns(securityContext(501L), runQuery(500, null));
        assertThat(first.items()).hasSize(500);
        assertThat(first.nextRunId()).isEqualTo(2L);
        var last = service.listRuns(securityContext(501L), runQuery(500, first.nextRunId()));
        assertThat(last.items()).extracting(AgentRuntimeViews.RunSummary::runId).containsExactly(1L);
        assertThat(last.nextRunId()).isNull();
    }

    private static AgentRuntimeQueries.Runs runQuery(int limit, Long before) {
        return new AgentRuntimeQueries.Runs(Set.of(AgentRunStatus.RUNNING),
                NOW.minusSeconds(3600), NOW.plusSeconds(3600), before, limit);
    }

    @Test
    void getWaitingRunAssemblesSafeStepAndToolViewsWithoutInventingAcceptedResult() {
        InMemoryRunRepository runs = new InMemoryRunRepository();
        InMemoryThreadRepository threads = new InMemoryThreadRepository();
        InMemoryStepRepository steps = new InMemoryStepRepository();
        InMemoryToolCallRepository toolCalls = new InMemoryToolCallRepository();
        InMemoryResultRepository results = new InMemoryResultRepository();
        threads.rows.put(1001L, thread(1001L, 501L));
        AgentRun run = run(3001L, 1001L, AgentRunStatus.WAITING_APPROVAL, "trace-detail");
        runs.rows.put(run.id(), run);
        steps.rows.put(
                4001L,
                AgentRunStep.rehydrate(
                        4001L,
                        SCOPE,
                        run.id(),
                        1,
                        AgentRunStepType.TOOL,
                        AgentRunStepStatus.WAITING,
                        "step-1",
                        NOW.minus(Duration.ofSeconds(30)),
                        NOW.minus(Duration.ofSeconds(29)),
                        null,
                        null,
                        2L));
        toolCalls.rows.put(
                5001L,
                AgentToolCall.propose(
                                5001L,
                                SCOPE,
                                run.id(),
                                4001L,
                                6001L,
                                AgentCapabilityRef.of("platform.todo.create", 1),
                                storedPayload(),
                                new AgentPayloadDigest(HASH),
                                NOW.plus(Duration.ofDays(7)),
                                AgentCapabilityRiskLevel.REVERSIBLE_WRITE,
                                AgentApprovalMode.SINGLE,
                                "tool-1",
                                NOW.minus(Duration.ofSeconds(20)))
                        .waitForApproval(7001L, NOW.minus(Duration.ofSeconds(19))));
        AgentRuntimeQueryService service = service(runs, threads, steps, toolCalls, results);

        AgentRuntimeViews.RunDetail detail = service.getRun(securityContext(501L), run.id());

        assertThat(detail.run().runId()).isEqualTo(run.id());
        assertThat(detail.run().status()).isEqualTo(AgentRunStatus.WAITING_APPROVAL);
        assertThat(detail.run().approvalNeeded()).isTrue();
        assertThat(detail.run().traceId()).isEqualTo("trace-detail");
        assertThat(detail.steps())
                .extracting(AgentRuntimeViews.StepView::stepNo)
                .containsExactly(1);
        assertThat(detail.toolCalls()).hasSize(1);
        assertThat(detail.toolCalls().getFirst().status())
                .isEqualTo(AgentToolCallStatus.WAITING_APPROVAL);
        assertThat(detail.toolCalls().getFirst().capabilityCode()).isEqualTo("platform.todo.create");
        assertThat(detail.toolCalls().getFirst().approvalId()).isEqualTo(7001L);
        assertThat(detail.result()).isNull();
        assertThat(service.getRunSummary(securityContext(501L), run.id()).runId()).isEqualTo(run.id());
        assertThatThrownBy(() -> service.getRunSummary(securityContext(502L), run.id()))
                .isInstanceOf(AgentMetadataNotFoundException.class);

        assertThatThrownBy(() -> service.getRun(securityContext(502L), run.id()))
                .isInstanceOf(AgentMetadataNotFoundException.class);
    }

    @Test
    void acceptedResultIsScopedToTheVisibleSuccessfulRunAndItsJob() {
        var runs = new InMemoryRunRepository();
        var threads = new InMemoryThreadRepository();
        var results = new InMemoryResultRepository();
        var run = run(3001L, 1001L, AgentRunStatus.SUCCEEDED, "accepted");
        runs.rows.put(run.id(), run);
        threads.rows.put(1001L, thread(1001L, 501L));
        var service =
                service(
                        runs,
                        threads,
                        new InMemoryStepRepository(),
                        new InMemoryToolCallRepository(),
                        results);
        var result =
                new AgentRunResult(
                        9002L,
                        SCOPE,
                        run.id(),
                        9003L,
                        4001L,
                        9004L,
                        2,
                        "turn-2",
                        HASH,
                        NOW,
                        PrincipalType.SYSTEM,
                        null,
                        run.asyncJobId());
        results.rows.put(run.id(), result);
        var view = service.getRun(securityContext(501L), run.id()).result();
        assertThat(view.finalMessageId()).isEqualTo(9003L);
        assertThat(view.modelObservationId()).isEqualTo(4001L);
        assertThat(view.finalDigest()).isEqualTo(HASH);
        assertThatThrownBy(() -> service.getRun(securityContext(502L), run.id()))
                .isInstanceOf(AgentMetadataNotFoundException.class);
        results.rows.put(
                run.id(),
                new AgentRunResult(
                        9002L,
                        new AgentRuntimeScope(SCOPE.tenantId(), SCOPE.sourceAppId() + 1),
                        run.id(),
                        9003L,
                        4001L,
                        9004L,
                        2,
                        "turn-2",
                        HASH,
                        NOW,
                        PrincipalType.SYSTEM,
                        null,
                        run.asyncJobId()));
        assertThat(service.getRun(securityContext(501L), run.id()).result()).isNull();
        results.rows.put(
                run.id(),
                new AgentRunResult(
                        9002L,
                        SCOPE,
                        run.id(),
                        9003L,
                        4001L,
                        9004L,
                        2,
                        "turn-2",
                        HASH,
                        NOW,
                        PrincipalType.SYSTEM,
                        null,
                        run.asyncJobId() + 1));
        assertThat(service.getRun(securityContext(501L), run.id()).result()).isNull();
    }

    private static AgentRuntimeQueryService service(
            InMemoryRunRepository runs,
            InMemoryThreadRepository threads,
            InMemoryStepRepository steps,
            InMemoryToolCallRepository toolCalls,
            InMemoryResultRepository results) {
        runs.threads = threads.rows;
        return new AgentRuntimeQueryService(runs, threads, steps, toolCalls, results);
    }

    private static SecurityContext securityContext(Long principalId) {
        return new SecurityContext(
                new TenantContext(SCOPE.tenantId(), "tenant-a", "COMPANY", "Tenant A", 1L),
                new AppContext(SCOPE.sourceAppId(), "platform", "Platform Console", 1L),
                Set.of(SCOPE.tenantId()),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, principalId, "Admin " + principalId, "INTERNAL"),
                Set.of("OPS"),
                Set.of("agent:run"),
                List.of(new SecurityDataScope("agent:run", DataScopeType.ALL, null)),
                null,
                Set.of(),
                Set.of(),
                "trace-" + principalId,
                AuthenticationMethod.BEARER,
                8000L + principalId);
    }

    private static AgentThread thread(Long threadId, Long principalId) {
        return new AgentThread(
                threadId,
                SCOPE,
                1001L,
                2001L,
                PrincipalType.SYS_USER,
                principalId,
                AuthenticationMethod.BEARER,
                "thread-" + threadId,
                HASH,
                1,
                NOW.minus(Duration.ofMinutes(2)),
                1L);
    }

    private static AgentRun run(Long runId, Long threadId, AgentRunStatus status, String traceId) {
        Instant terminalAt =
                status == AgentRunStatus.SUCCEEDED ? NOW.minus(Duration.ofSeconds(1)) : null;
        return AgentRun.rehydrate(
                runId,
                SCOPE,
                threadId,
                2001L,
                9001L,
                8001L,
                "run-" + runId,
                HASH,
                status,
                new AgentRunIdentitySnapshot(
                        SCOPE.sourceAppId(),
                        "platform",
                        "Platform Console",
                        1L,
                        SCOPE.tenantId(),
                        PrincipalType.SYS_USER,
                        501L,
                        AuthenticationMethod.BEARER,
                        8501L,
                        traceId,
                        HASH,
                        HASH,
                        HASH,
                        HASH),
                NOW.minus(Duration.ofMinutes(1)),
                NOW.plus(Duration.ofMinutes(15)),
                NOW.minus(Duration.ofSeconds(50)),
                terminalAt,
                status == AgentRunStatus.SUCCEEDED ? 501L : null,
                status == AgentRunStatus.SUCCEEDED ? "AGENT_RUN_SUCCEEDED" : null,
                9L,
                3L);
    }

    private static AgentStoredPayload storedPayload() {
        return new AgentStoredPayload("{}", HASH);
    }

    private static final class InMemoryRunRepository implements AgentRunRepository {

        private final Map<Long, AgentRun> rows = new HashMap<>();
        private Map<Long, AgentThread> threads;
        private AgentRunPageQuery lastQuery;

        @Override
        public void insert(AgentRun run) {
            rows.put(run.id(), run);
        }

        @Override
        public Optional<AgentRuntimeScope> findScopeByTenantAndId(Long tenantId, Long runId) {
            return Optional.ofNullable(rows.get(runId))
                    .filter(run -> run.scope().tenantId().equals(tenantId))
                    .map(AgentRun::scope);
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
            this.lastQuery = query;
            return rows.values().stream()
                    .filter(run -> run.scope().equals(scope))
                    .filter(run -> {
                        AgentThread thread = threads.get(run.threadId());
                        return thread != null && thread.scope().equals(scope)
                                && thread.creatorPrincipalType() == query.creatorType()
                                && thread.creatorPrincipalId().equals(query.creatorId());
                    })
                    .filter(
                            run ->
                                    query.statuses().isEmpty()
                                            || query.statuses().contains(run.status()))
                    .filter(
                            run ->
                                    query.beforeRunIdExclusive() == null
                                            || run.id() < query.beforeRunIdExclusive())
                    .sorted(Comparator.comparing(AgentRun::id).reversed())
                    .limit(query.fetchLimit())
                    .map(Summary::from)
                    .toList();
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
        private int findByIdCount;

        @Override
        public AgentThread insert(AgentThread thread) {
            rows.put(thread.id(), thread);
            return thread;
        }

        @Override
        public Optional<AgentThread> findById(AgentRuntimeScope scope, Long threadId) {
            findByIdCount++;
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

    private static final class InMemoryStepRepository implements AgentRunStepRepository {

        private final Map<Long, AgentRunStep> rows = new HashMap<>();

        @Override
        public void insert(AgentRunStep step) {
            rows.put(step.id(), step);
        }

        @Override
        public Optional<AgentRunStep> findById(AgentRuntimeScope scope, Long stepId) {
            return Optional.ofNullable(rows.get(stepId)).filter(step -> step.scope().equals(scope));
        }

        @Override
        public Optional<AgentRunStep> findActiveByRunId(AgentRuntimeScope scope, Long runId) {
            return Optional.empty();
        }

        @Override
        public List<AgentRunStep> listByRunId(
                AgentRuntimeScope scope, Long runId, int afterStepNoExclusive, int limit) {
            return rows.values().stream()
                    .filter(step -> step.scope().equals(scope))
                    .filter(step -> step.runId().equals(runId))
                    .filter(step -> step.stepNo() > afterStepNoExclusive)
                    .sorted(Comparator.comparingInt(AgentRunStep::stepNo))
                    .limit(limit)
                    .toList();
        }

        @Override
        public boolean updateIfVersionMatches(AgentRunStep next, long expectedVersionNo) {
            return false;
        }

        @Override
        public int cancelAllActiveForRun(AgentRuntimeScope scope, Long runId, Instant cancelledAt) {
            return 0;
        }

        @Override
        public int nextObservationNumber(io.saasforge.agent.core.scope.AgentRuntimeScope scope, Long runId) {
                throw new UnsupportedOperationException("observation numbering is not configured");
            }
    }

    private static final class InMemoryToolCallRepository implements AgentToolCallRepository {

        private final Map<Long, AgentToolCall> rows = new HashMap<>();

        @Override
        public void insert(AgentToolCall toolCall) {
            rows.put(toolCall.id(), toolCall);
        }

        @Override
        public Optional<AgentToolCall> findById(AgentRuntimeScope scope, Long toolCallId) {
            return Optional.ofNullable(rows.get(toolCallId))
                    .filter(toolCall -> toolCall.scope().equals(scope));
        }

        @Override
        public List<AgentToolCall> findPendingByRunId(AgentRuntimeScope scope, Long runId) {
            return List.of();
        }

        @Override
        public List<AgentToolCall> findByRunId(
                AgentRuntimeScope scope, Long runId, long afterIdExclusive, int limit) {
            return rows.values().stream()
                    .filter(toolCall -> toolCall.scope().equals(scope))
                    .filter(toolCall -> toolCall.runId().equals(runId))
                    .filter(toolCall -> toolCall.id() > afterIdExclusive)
                    .sorted(Comparator.comparing(AgentToolCall::id))
                    .limit(limit)
                    .toList();
        }

        @Override
        public Optional<AgentToolCall> findTerminalByIdempotencyKey(
                AgentRuntimeScope scope, Long runId, String idempotencyKey) {
            return Optional.empty();
        }

        @Override
        public boolean updateIfVersionMatches(AgentToolCall next, long expectedVersionNo) {
            return false;
        }

        @Override
        public io.saasforge.agent.core.run.AgentToolTerminalizationSummary
                terminalizeAllActiveForRun(
                        AgentRuntimeScope scope,
                        Long runId,
                        Instant terminalAt,
                        String safeReasonCode) {
            return new io.saasforge.agent.core.run.AgentToolTerminalizationSummary(0, List.of());
        }

        @Override
        public java.util.Optional<io.saasforge.agent.core.run.AgentToolCall> findBySdkToolCallId(
                    io.saasforge.agent.core.scope.AgentRuntimeScope scope, Long runId, String sdkToolCallId) {
                throw new UnsupportedOperationException("AGENT_NATIVE_TOOL_RECEIPTS_UNAVAILABLE");
            }

        @Override
        public boolean hasUncertainCall(io.saasforge.agent.core.scope.AgentRuntimeScope scope, Long runId) {
                throw new UnsupportedOperationException("AGENT_NATIVE_TOOL_RECEIPTS_UNAVAILABLE");
            }

        @Override
        public java.util.Optional<io.saasforge.agent.core.run.AgentToolCall> findByIdForUpdate(io.saasforge.agent.core.scope.AgentRuntimeScope scope, Long toolCallId) {
                return findById(scope, toolCallId);
            }
    }

    private static final class InMemoryResultRepository implements AgentRunResultRepository {
        private final Map<Long, AgentRunResult> rows = new HashMap<>();

        @Override
        public AgentRunResult insert(AgentRunResult result) {
            rows.put(result.runId(), result);
            return result;
        }

        @Override
        public Optional<AgentRunResult> findByRunId(AgentRuntimeScope scope, Long runId) {
            return Optional.ofNullable(rows.get(runId))
                    .filter(result -> result.scope().equals(scope));
        }
    }
}
