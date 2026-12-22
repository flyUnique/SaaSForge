package io.saasforge.app.agent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.agent.application.AgentRunReplayCommand;
import io.saasforge.agent.application.AgentRunReplayService;
import io.saasforge.agent.application.AgentRunSubmissionService;
import io.saasforge.agent.application.SubmitAgentRunCommand;
import io.saasforge.agent.application.SubmitAgentRunResult;
import io.saasforge.agent.application.query.AgentRuntimeQueries;
import io.saasforge.agent.application.query.AgentRuntimeQueryService;
import io.saasforge.agent.application.thread.AgentThreadCommands;
import io.saasforge.agent.application.thread.AgentThreadService;
import io.saasforge.agent.core.approval.AgentApproval;
import io.saasforge.agent.core.approval.AgentApprovalDecision;
import io.saasforge.agent.core.approval.AgentApprovalDecisionValue;
import io.saasforge.agent.core.approval.AgentApprovalMode;
import io.saasforge.agent.core.approval.AgentApprovalStatus;
import io.saasforge.agent.core.budget.AgentBudgetReservation;
import io.saasforge.agent.core.budget.AgentBudgetReservationScope;
import io.saasforge.agent.core.budget.AgentBudgetReservationStatus;
import io.saasforge.agent.core.budget.AgentBudgetUnit;
import io.saasforge.agent.core.budget.AgentUsageLedgerEntry;
import io.saasforge.agent.core.capability.AgentCapabilityRef;
import io.saasforge.agent.core.capability.AgentCapabilityRiskLevel;
import io.saasforge.agent.core.crypto.AgentPayloadDigest;
import io.saasforge.agent.core.payload.AgentStoredPayload;
import io.saasforge.agent.core.payload.AgentPayloadContext;
import io.saasforge.agent.core.idempotency.AgentIdempotencyConflictException;
import io.saasforge.agent.core.run.AgentRun;
import io.saasforge.agent.core.run.AgentRunEvent;
import io.saasforge.agent.core.run.AgentRunIdentitySnapshot;
import io.saasforge.agent.core.run.AgentRunStatus;
import io.saasforge.agent.core.run.AgentRunStep;
import io.saasforge.agent.core.run.AgentRunStepType;
import io.saasforge.agent.core.run.AgentThreadBusyException;
import io.saasforge.agent.core.run.AgentToolCall;
import io.saasforge.agent.core.scope.AgentMetadataNotFoundException;
import io.saasforge.agent.core.scope.AgentRuntimeScope;
import io.saasforge.agent.core.thread.AgentDataClassification;
import io.saasforge.agent.core.thread.AgentMessage;
import io.saasforge.agent.core.thread.AgentMessageRole;
import io.saasforge.agent.core.thread.AgentMessageSequenceAllocation;
import io.saasforge.agent.core.thread.AgentThread;
import io.saasforge.agent.port.payload.AgentPayloadCodec;
import io.saasforge.agent.port.execution.AgentRunDispatchPort;
import io.saasforge.agent.port.execution.AgentRunDispatchRequest;
import io.saasforge.agent.port.execution.AgentRunDispatchResult;
import io.saasforge.agent.port.governance.AgentApprovalRepository;
import io.saasforge.agent.port.governance.AgentBudgetRepository;
import io.saasforge.agent.port.governance.AgentUsageAggregateQuery;
import io.saasforge.agent.port.runtime.AgentMessageRepository;
import io.saasforge.agent.port.runtime.AgentRunDeliveryCandidate;
import io.saasforge.agent.port.runtime.AgentRunEventRepository;
import io.saasforge.agent.port.runtime.AgentRunPageQuery;
import io.saasforge.agent.port.runtime.AgentRunRepository;
import io.saasforge.agent.port.runtime.AgentRunStepRepository;
import io.saasforge.agent.port.runtime.AgentRunWakeCandidate;
import io.saasforge.agent.port.runtime.AgentThreadRepository;
import io.saasforge.agent.port.runtime.AgentToolCallRepository;
import io.saasforge.security.AppContext;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityDataScope;
import io.saasforge.security.TenantContext;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;

@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.NONE)
@Testcontainers
class AgentRuntimePersistenceIntegrationTest {

    private static final Long PLATFORM_APP_ID = 1L;
    private static final Long SECONDARY_APP_ID = 990002L;
    private static final Long TENANT_ONE_ID = 990101L;
    private static final Long TENANT_TWO_ID = 990102L;
    private static final Long DEFINITION_ID = 301001L;
    private static final Long RELEASE_ID = 301002L;
    private static final Long CAPABILITY_ID = 301003L;
    private static final Long CAPABILITY_VERSION_ID = 301004L;
    private static final Instant NOW = Instant.parse("2026-08-26T08:00:00Z");
    private static final ObjectMapper OBJECT_MAPPER = new tools.jackson.databind.json.JsonMapper();

    @Container
    private static final PostgreSQLContainer POSTGRES =
            new PostgreSQLContainer("postgres:16-alpine");

    @Autowired private JdbcTemplate jdbcTemplate;

    @Autowired private AgentThreadRepository threads;

    @Autowired private AgentThreadService threadService;

    @Autowired private AgentMessageRepository messages;

    @Autowired private AgentRunRepository runs;

    @Autowired private AgentRuntimeQueryService runtimeQueries;

    @Autowired private AgentRunStepRepository steps;

    @Autowired private AgentToolCallRepository toolCalls;

    @Autowired private AgentRunEventRepository events;

    @Autowired private io.saasforge.retention.application.RetentionCleanupCoordinator cleanup;

    @Autowired private io.saasforge.retention.application.RetentionPolicyRegistry cleanupPolicies;

    @Autowired private java.time.Clock clock;

    @Autowired private AgentApprovalRepository approvals;

    @Autowired private AgentBudgetRepository budgets;

    @Autowired private AgentRunSubmissionService submissions;

    @Autowired private AgentRunReplayService replayService;

    @Autowired private RecordingAgentRunDispatchPort dispatchPort;

    @Autowired private PlatformTransactionManager transactionManager;

    private TransactionTemplate transactionTemplate;

    @DynamicPropertySource
    static void databaseProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @BeforeEach
    void setUp() {
        AgentPostgresFixtureReset.reset(jdbcTemplate, POSTGRES);
        seedAppsAndTenants();
        seedSharedReleaseGraph(
                PLATFORM_APP_ID,
                DEFINITION_ID,
                RELEASE_ID,
                CAPABILITY_ID,
                CAPABILITY_VERSION_ID,
                301005L);

        transactionTemplate = new TransactionTemplate(transactionManager);
        dispatchPort.reset();
    }

    @Test
    void latestThreadRunIncludesUnboundUserInputsAndTerminalRunsWithoutCrossingScope() {
        AgentRuntimeScope scope = scope();
        AgentThread thread = createThread(scope, 801001L);
        AgentMessage input = createInputMessage(scope, thread, 802001L);
        assertThat(input.runId()).isNull();
        AgentRun first = queuedRun(803001L, scope, thread.id(), input.id(), "latest-1", hex("91"));
        runs.insert(first);
        assertThat(threads.findLatestRunId(scope, thread.id())).contains(first.id());
        assertThat(
                        runs.updateIfVersionMatches(
                                first.fail("TEST_FINISHED", NOW.plusSeconds(1)), first.versionNo()))
                .isTrue();
        assertThat(threads.findLatestRunId(scope, thread.id())).contains(first.id());
        AgentRun second = queuedRun(803002L, scope, thread.id(), input.id(), "latest-2", hex("92"));
        runs.insert(second);
        assertThat(threads.findLatestRunId(scope, thread.id())).contains(second.id());
        assertThat(
                        threads.findLatestRunId(
                                new AgentRuntimeScope(scope.tenantId(), SECONDARY_APP_ID),
                                thread.id()))
                .isEmpty();
        assertThat(
                        threads.findLatestRunId(
                                new AgentRuntimeScope(TENANT_TWO_ID, scope.sourceAppId()),
                                thread.id()))
                .isEmpty();
    }

    @Test
    void messageSummaryPagesRetainTheNewestRowAndExcludeOnlyTheLookahead() {
        var scope = scope();
        var context = runtimeContext(scope);
        var thread = new AgentThread(
                814001L, scope, DEFINITION_ID, RELEASE_ID, PrincipalType.SYS_USER, 9001L,
                AuthenticationMethod.BEARER, "history-501", hex("61"), 501, NOW, 501L);
        transactionTemplate.executeWithoutResult(ignored -> {
            threads.insert(thread);
            for (int sequence = 1; sequence <= 501; sequence++) {
                messages.insert(message(815000L + sequence, scope, thread.id(), null, sequence, NOW));
            }
        });

        var page = threadService.listMessages(context, thread.id(), 0, 500);
        assertThat(page.items()).hasSize(500);
        assertThat(page.items().getLast().messageSequence()).isEqualTo(501);
        assertThat(page.items().getFirst().messageSequence()).isEqualTo(2);
        assertThat(page.nextBeforeSequenceExclusive()).isEqualTo(2L);
        var older = threadService.listMessages(context, thread.id(), page.nextBeforeSequenceExclusive(), 500);
        assertThat(older.items()).singleElement().satisfies(row -> {
            assertThat(row.messageId()).isEqualTo(815001L);
            assertThat(row.messageSequence()).isEqualTo(1);
            assertThat(row.safeSummary()).isEqualTo("safe user prompt");
            assertThat(row.contentAvailable()).isTrue();
        });
        assertThat(older.nextBeforeSequenceExclusive()).isNull();
        var exact = threadService.listMessages(context, thread.id(), 501, 500);
        assertThat(exact.items()).hasSize(500);
        assertThat(exact.items().getLast().messageSequence()).isEqualTo(500);
        assertThat(exact.nextBeforeSequenceExclusive()).isNull();
        for (var other : List.of(new AgentRuntimeScope(scope.tenantId(), SECONDARY_APP_ID),
                new AgentRuntimeScope(TENANT_TWO_ID, scope.sourceAppId()))) {
            assertThatThrownBy(() -> threadService.listMessages(runtimeContext(other), thread.id(), 0, 20))
                    .isInstanceOf(AgentMetadataNotFoundException.class);
        }
    }

    @Test
    void runCursorFiltersThreadOwnershipAndBothScopesBeforeFetchingTheExtraRow() {
        var scope = scope();
        var own = createThread(scope, 811001L);
        var input = createInputMessage(scope, own, 812001L);
        var other = AgentThread.create(
                811002L, scope, DEFINITION_ID, RELEASE_ID, PrincipalType.SYS_USER, 9002L,
                AuthenticationMethod.BEARER, "thread-811002", hex("62"), NOW);
        threads.insert(other);
        var otherInput = createInputMessage(scope, other, 812002L);
        transactionTemplate.executeWithoutResult(ignored -> {
            for (long id = 813001L; id <= 813501L; id++) {
                runs.insert(queuedRun(id, scope, own.id(), input.id(), "page-" + id, hex("93"))
                        .fail("TEST_FINISHED", NOW.plusSeconds(1)));
            }
            runs.insert(queuedRun(813502L, scope, other.id(), otherInput.id(), "page-foreign", hex("94"))
                    .fail("TEST_FINISHED", NOW.plusSeconds(1)));
        });
        var page = terminalRunPage(PrincipalType.SYS_USER, 9001L, null, 501);
        var visible = runs.listSummaries(scope, page);
        assertThat(visible).hasSize(501).allMatch(run -> own.id().equals(run.threadId()));
        assertThat(visible.getFirst().id()).isEqualTo(813501L);
        assertThat(visible.getLast().id()).isEqualTo(813001L);
        assertThat(runs.listSummaries(scope, terminalRunPage(PrincipalType.SYS_USER, 9001L, 813002L, 501)))
                .extracting(AgentRunRepository.Summary::id).containsExactly(813001L);
        assertThat(runs.listSummaries(scope, terminalRunPage(PrincipalType.SYS_USER, 9002L, null, 1)))
                .extracting(AgentRunRepository.Summary::id).containsExactly(813502L);
        assertThat(runs.listSummaries(scope, terminalRunPage(PrincipalType.CUSTOMER, 9001L, null, 1))).isEmpty();
        assertThat(runs.listSummaries(new AgentRuntimeScope(scope.tenantId(), SECONDARY_APP_ID), page)).isEmpty();
        assertThat(runs.listSummaries(new AgentRuntimeScope(TENANT_TWO_ID, scope.sourceAppId()), page)).isEmpty();

        var context = runtimeContext(scope);
        var first = runtimeQueries.listRuns(context, new AgentRuntimeQueries.Runs(
                page.statuses(), page.createdFromInclusive(), page.createdToExclusive(), null, 500));
        assertThat(first.items()).hasSize(500);
        assertThat(first.nextRunId()).isEqualTo(813002L);
        assertThat(first.items().getFirst()).isEqualTo(runtimeQueries.getRunSummary(context, 813501L));
        var last = runtimeQueries.listRuns(context, new AgentRuntimeQueries.Runs(
                page.statuses(), page.createdFromInclusive(), page.createdToExclusive(), first.nextRunId(), 500));
        assertThat(last.items()).containsExactly(runtimeQueries.getRunSummary(context, 813001L));
        assertThat(last.nextRunId()).isNull();
    }

    private static AgentRunPageQuery terminalRunPage(
            PrincipalType type, Long creatorId, Long before, int fetchLimit) {
        return new AgentRunPageQuery(type, creatorId, Set.of(AgentRunStatus.FAILED),
                NOW.minusSeconds(1), NOW.plusSeconds(60), before, fetchLimit);
    }

    @Test
    void threadPaginationDoesNotSkipTheLargestStoredIdOrRepeatItOnTheNextPage() {
        var context = runtimeContext(scope());
        threads.insert(thread(Long.MAX_VALUE, scope(), "thread-max-id", hex("61")));
        threads.insert(thread(401005L, scope(), "thread-smaller-id", hex("62")));

        var first = threadService.list(context, 0, 1);
        assertThat(first.items()).singleElement().satisfies(item -> assertThat(item.threadId()).isEqualTo(Long.MAX_VALUE));
        assertThat(first.nextBeforeThreadId()).isEqualTo(Long.MAX_VALUE);
        var last = threadService.list(context, first.nextBeforeThreadId(), 1);
        assertThat(last.items()).singleElement().satisfies(item -> assertThat(item.threadId()).isEqualTo(401005L));
        assertThat(last.nextBeforeThreadId()).isNull();
        assertThat(threadService.list(context, 1, 1).items()).isEmpty();
    }

    @Test
    void listsOnlyTheCreatorsThreadsWithinExactAppAndTenantUsingDescendingCursor() {
        threads.insert(thread(401001L, scope(), "thread-page-1", hex("51")));
        threads.insert(thread(401002L, scope(), "thread-page-2", hex("52")));
        assertThat(threads.listByCreator(scope(), PrincipalType.SYS_USER, 9001L, Long.MAX_VALUE, 1))
                .extracting(AgentThread::id)
                .containsExactly(401002L);
        assertThat(threads.listByCreator(scope(), PrincipalType.SYS_USER, 9001L, 401002L, 10))
                .extracting(AgentThread::id)
                .containsExactly(401001L);
        assertThat(
                        threads.listByCreator(
                                scope(), PrincipalType.SYS_USER, 9002L, Long.MAX_VALUE, 10))
                .isEmpty();
        assertThat(
                        threads.listByCreator(
                                new AgentRuntimeScope(scope().tenantId(), 990002L),
                                PrincipalType.SYS_USER,
                                9001L,
                                Long.MAX_VALUE,
                                10))
                .isEmpty();
        assertThat(
                        threads.listByCreator(
                                new AgentRuntimeScope(990102L, scope().sourceAppId()),
                                PrincipalType.SYS_USER,
                                9001L,
                                Long.MAX_VALUE,
                                10))
                .isEmpty();
    }

    @Test
    void submissionServiceCreatesQueuedRunAndDispatchRequestWithRealPersistence() {
        SubmitAgentRunResult result =
                submissions.submit(
                        new SubmitAgentRunCommand(
                                scope(),
                                null,
                                DEFINITION_ID,
                                RELEASE_ID,
                                PrincipalType.SYS_USER,
                                9001L,
                                AuthenticationMethod.BEARER,
                                8001L,
                                "platform",
                                "Platform Console",
                                1L,
                                "trace-submit-smoke",
                                Map.of(),
                                hex("01"),
                                hex("02"),
                                hex("03"),
                                hex("04"),
                                "submit-smoke",
                                hex("62"),
                                OBJECT_MAPPER
                                        .createObjectNode()
                                        .put("prompt", "please help with KYC"),
                                AgentDataClassification.CONFIDENTIAL,
                                "submission smoke",
                                NOW.plusSeconds(600),
                                NOW.plusSeconds(300)));

        assertThat(result.status()).isEqualTo(AgentRunStatus.QUEUED);
        assertThat(result.threadCreated()).isTrue();
        assertThat(result.idempotentReplay()).isFalse();
        assertThat(threads.findById(scope(), result.threadId()))
                .get()
                .extracting(AgentThread::lastMessageSequence)
                .isEqualTo(1);
        assertThat(messages.findById(scope(), result.inputMessageId()))
                .get()
                .satisfies(
                        message -> {
                            assertThat(message.messageSequence()).isEqualTo(1);
                            assertThat(message.safeSummary()).isEqualTo("submission smoke");
                            assertThat(message.storedContent().digest()).isEqualTo(hex("ab"));
                        });
        assertThat(runs.findById(scope(), result.runId()))
                .get()
                .satisfies(
                        run -> {
                            assertThat(run.inputMessageId()).isEqualTo(result.inputMessageId());
                            assertThat(run.asyncJobId()).isEqualTo(result.asyncJobId());
                            assertThat(run.deadlineAt()).isEqualTo(NOW.plusSeconds(300));
                            assertThat(run.identitySnapshot().traceId())
                                    .isEqualTo("trace-submit-smoke");
                        });
        assertThat(result.asyncJobId()).isEqualTo(990001L);
        assertThat(dispatchPort.requests())
                .containsOnly(
                        new AgentRunDispatchRequest(
                                scope(),
                                result.threadId(),
                                result.runId(),
                                PrincipalType.SYS_USER,
                                9001L,
                                "submit-smoke",
                                "trace-submit-smoke",
                                Map.of(),
                                Duration.ofSeconds(300)));
    }

    @Test
    void runtimeFactsRoundTripAndEveryReadFiltersExactTenantAndSourceAppScope() {
        AgentRuntimeScope scope = scope();
        AgentThread thread = thread(401001L, scope, "thread-idem", hex("11"));
        threads.insert(thread);

        assertThat(threads.findById(scope, thread.id())).contains(thread);
        assertThat(
                        threads.findById(
                                new AgentRuntimeScope(scope.tenantId(), SECONDARY_APP_ID),
                                thread.id()))
                .isEmpty();
        assertThatThrownBy(() -> threads.findById(null, thread.id()))
                .isInstanceOf(NullPointerException.class)
                .hasMessageContaining("scope");

        AgentMessageSequenceAllocation allocation =
                threads.advanceMessageSequence(scope, thread.id(), 0L, 0L, NOW.plusSeconds(1))
                        .orElseThrow();
        assertThat(allocation.messageSequence()).isEqualTo(1);
        assertThat(threads.advanceMessageSequence(scope, thread.id(), 0L, 0L, NOW.plusSeconds(2)))
                .isEmpty();

        AgentMessage input =
                message(
                        402001L,
                        scope,
                        thread.id(),
                        null,
                        allocation.messageSequence(),
                        NOW.plusSeconds(3));
        messages.insert(input);
        assertThat(messages.findRecentSummariesBefore(scope, thread.id(), 10, 10))
                .extracting(AgentMessageRepository.Summary::id)
                .containsExactly(input.id());

        AgentRun run = queuedRun(403001L, scope, thread.id(), input.id(), "run-idem", hex("12"));
        runs.insert(run);
        assertThat(runs.findActiveByThreadId(scope, thread.id()))
                .map(AgentRun::id)
                .contains(run.id());
        assertThat(runs.findById(new AgentRuntimeScope(TENANT_TWO_ID, PLATFORM_APP_ID), run.id()))
                .isEmpty();
        assertThat(runs.findScopeByTenantAndId(scope.tenantId(), run.id())).contains(scope);

        AgentRunStep step =
                AgentRunStep.pending(
                        404001L,
                        scope,
                        run.id(),
                        1,
                        AgentRunStepType.TOOL,
                        "step-idem",
                        NOW.plusSeconds(4));
        steps.insert(step);
        assertThat(steps.findActiveByRunId(scope, run.id()))
                .map(AgentRunStep::id)
                .contains(step.id());

        AgentToolCall toolCall = toolCall(405001L, scope, run.id(), step.id(), NOW.plusSeconds(5));
        toolCalls.insert(toolCall);
        assertThat(toolCalls.findPendingByRunId(scope, run.id()))
                .extracting(AgentToolCall::id)
                .containsExactly(toolCall.id());
        assertThat(toolCalls.findByRunId(scope, run.id(), 0L, 10))
                .extracting(AgentToolCall::id)
                .containsExactly(toolCall.id());

        AgentRunEvent event = event(406001L, scope, run.id(), 1L, "RUN_STARTED");
        transactionTemplate.executeWithoutResult(
                ignored -> {
                    events.appendAll(List.of(event));

                    assertThat(
                                    runs.updateIfVersionMatches(
                                            run.start(9002L, NOW.plusSeconds(6))
                                                    .withLastEventSequence(event.sequence()),
                                            0L))
                            .isTrue();
                });

        assertThat(events.listAfter(scope, run.id(), 0L, 10))
                .extracting(AgentRunEvent::id)
                .containsExactly(event.id());
        assertThat(
                        runs.listSummaries(
                                scope,
                                new AgentRunPageQuery(
                                        PrincipalType.SYS_USER,
                                        9001L,
                                        Set.of(AgentRunStatus.RUNNING),
                                        NOW,
                                        NOW.plusSeconds(60),
                                        null,
                                        10)))
                .containsExactly(AgentRunRepository.Summary.from(runs.findById(scope, run.id()).orElseThrow()));
    }

    @Test
    void threadAndRunIdempotencyReturnExistingRowsAndActiveRunConflictMapsToThreadBusy() {
        AgentRuntimeScope scope = scope();
        AgentThread thread = thread(411001L, scope, "thread-idem", hex("21"));
        threads.insert(thread);
        assertThat(threads.insert(thread(411002L, scope, "thread-idem", hex("21"))).id()).isEqualTo(thread.id());

        assertThat(
                        threads.findByCreatorAndIdempotencyKey(
                                scope, PrincipalType.SYS_USER, 9001L, "thread-idem"))
                .map(AgentThread::id)
                .contains(thread.id());

        assertThatThrownBy(() -> threads.insert(thread(411003L, scope, "thread-idem", hex("22"))))
                .isInstanceOf(AgentIdempotencyConflictException.class)
                .hasMessageContaining("thread-idem");

        AgentMessage input = createInputMessage(scope, thread, 412001L);
        AgentRun run = queuedRun(413001L, scope, thread.id(), input.id(), "run-idem", hex("23"));
        runs.insert(run);
        runs.insert(queuedRun(413002L, scope, thread.id(), input.id(), "run-idem", hex("23")));
        assertThat(runs.findByThreadAndIdempotencyKey(scope, thread.id(), "run-idem"))
                .map(AgentRun::id)
                .contains(run.id());

        assertThatThrownBy(
                        () ->
                                runs.insert(
                                        queuedRun(
                                                413003L,
                                                scope,
                                                thread.id(),
                                                input.id(),
                                                "other-run",
                                                hex("24"))))
                .isInstanceOf(AgentThreadBusyException.class)
                .hasMessageContaining("active run");
    }

    @Test
    void aBusyRunInsideATransactionPreservesTheDomainErrorAndTheReadableTransaction() {
        var scope = scope();
        var thread = createThread(scope, 841001L);
        var input = createInputMessage(scope, thread, 842001L);
        var active = queuedRun(843001L, scope, thread.id(), input.id(), "first", hex("54"));
        runs.insert(active);
        transactionTemplate.executeWithoutResult(ignored -> {
            assertThatThrownBy(() -> runs.insert(
                    queuedRun(843002L, scope, thread.id(), input.id(), "concurrent", hex("55"))))
                    .isInstanceOf(AgentThreadBusyException.class);
            assertThat(runs.findActiveByThreadId(scope, thread.id())).map(AgentRun::id).contains(active.id());
        });
    }

    @Test
    void creationReceiptFollowsTheWinningTransactionAndCannotCrossAppOrTenant() throws Exception {
        jdbcTemplate.update("""
                insert into agent_alias(id, app_id, tenant_id, definition_id, alias_code, release_id, status,
                    created_by, created_at, updated_by, updated_at, version_no)
                values (?, ?, null, ?, 'prod', ?, 'ACTIVE', 9001, ?, 9001, ?, 0)
                """, 881001L, PLATFORM_APP_ID, DEFINITION_ID, RELEASE_ID, ts(NOW), ts(NOW));
        var context = runtimeContext(scope());
        var command = new AgentThreadCommands.CreateThread(DEFINITION_ID, "prod", "concurrent-creation");
        assertThat(threadService.findCreationReceipt(context, command)).isEmpty();

        var created = overlapTransactions(() -> threadService.create(context, command));
        var threadId = created.getFirst().threadId();
        assertThat(created).extracting(row -> row.threadId()).containsOnly(threadId);
        assertThat(created).extracting(row -> row.idempotentReplay()).containsExactlyInAnyOrder(true, false);
        assertThat(threadService.findCreationReceipt(context, command).orElseThrow().threadId()).isEqualTo(threadId);
        for (var other : List.of(
                new AgentRuntimeScope(scope().tenantId(), SECONDARY_APP_ID),
                new AgentRuntimeScope(TENANT_TWO_ID, scope().sourceAppId()))) {
            assertThat(threadService.findCreationReceipt(runtimeContext(other), command)).isEmpty();
        }
        assertThat(threads.listByCreator(scope(), PrincipalType.SYS_USER, 9001L, Long.MAX_VALUE, 2))
                .extracting(AgentThread::id).containsExactly(threadId);
        assertThat(threads.findLatestRunId(scope(), threadId)).isEmpty();
        assertThat(dispatchPort.requests()).isEmpty();
    }

    @Test
    void concurrentIdenticalForksReturnOneAcceptedRunAndOneDispatch() throws Exception {
        var scope = scope();
        var thread = createThread(scope, 851001L);
        var input = createInputMessage(scope, thread, 852001L);
        var source = queuedRun(853001L, scope, thread.id(), input.id(), "source", hex("56"))
                .fail("TEST_FINISHED", NOW.plusSeconds(1));
        runs.insert(source);
        var context = runtimeContext(scope);
        var command = new AgentRunReplayCommand("concurrent-fork",
                OBJECT_MAPPER.createObjectNode().put("text", "fork input"));

        var results = overlapTransactions(() -> replayService.replay(context, source.id(), command));

        var accepted = results.getFirst().replay();
        assertThat(results.getLast().replay().id()).isEqualTo(accepted.id());
        assertThat(results.getLast().replay().replayRunId()).isEqualTo(accepted.replayRunId());
        assertThat(results.getLast().submission()).isNull();
        assertThat(dispatchPort.requests()).hasSize(1);
        assertThat(replayService.list(context, source.id())).hasSize(1);
        assertThat(replayService.findReceipt(context, source.id(), command.idempotencyKey()))
                .map(receipt -> receipt.replayRunId()).contains(accepted.replayRunId());
        for (var other : List.of(
                new AgentRuntimeScope(scope.tenantId(), SECONDARY_APP_ID),
                new AgentRuntimeScope(TENANT_TWO_ID, scope.sourceAppId()))) {
            assertThatThrownBy(() -> replayService.findReceipt(runtimeContext(other), source.id(), command.idempotencyKey()))
                    .isInstanceOf(AgentMetadataNotFoundException.class);
            assertThatThrownBy(() -> replayService.replay(runtimeContext(other), source.id(), command))
                    .isInstanceOf(AgentMetadataNotFoundException.class);
        }
        assertThatThrownBy(() -> replayService.replay(context, source.id(), new AgentRunReplayCommand(
                command.idempotencyKey(), OBJECT_MAPPER.createObjectNode().put("text", "different"))))
                .isInstanceOf(AgentIdempotencyConflictException.class);
        assertThat(dispatchPort.requests()).hasSize(1);
    }

    private static SecurityContext runtimeContext(AgentRuntimeScope scope) {
        return new SecurityContext(
                new TenantContext(scope.tenantId(), "tenant", "COMPANY", "Tenant", 1L),
                new AppContext(scope.sourceAppId(), "platform", "Platform Console", 1L),
                Set.of(scope.tenantId()), new SecurityActor(PrincipalType.SYS_USER, 9001L, "Operator", "INTERNAL"),
                Set.of("OPS"), Set.of("agent:run:read", "agent:run:replay", "agent:thread:run"),
                List.of(new SecurityDataScope("agent:run", DataScopeType.ALL, null),
                        new SecurityDataScope("agent:thread", DataScopeType.ALL, null)),
                null, Set.of(), Set.of(), "trace-runtime", AuthenticationMethod.BEARER, 8001L);
    }

    /** Release the first transaction only after PostgreSQL confirms the second is waiting for it. */
    private <T> List<T> overlapTransactions(Supplier<T> request) throws Exception {
        record Pair<V>(V first, CompletableFuture<V> second) {}
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            Pair<T> pair = transactionTemplate.execute(outer -> {
                T first = request.get();
                var secondConnection = new CompletableFuture<Integer>();
                var second = CompletableFuture.supplyAsync(() -> transactionTemplate.execute(inner -> {
                    secondConnection.complete(jdbcTemplate.queryForObject("select pg_backend_pid()", Integer.class));
                    return request.get();
                }), executor);
                int pid = secondConnection.orTimeout(10, TimeUnit.SECONDS).join();
                await().pollInSameThread().atMost(Duration.ofSeconds(10)).until(() ->
                        Boolean.TRUE.equals(jdbcTemplate.queryForObject(
                                "select pg_backend_pid() = any(pg_blocking_pids(?))", Boolean.class, pid)));
                return new Pair<>(first, second);
            });
            return List.of(pair.first(), pair.second().get(10, TimeUnit.SECONDS));
        }
    }

    @Test
    void queuedRunCanPersistCancelRequestBeforeWorkerStartsIt() {
        AgentRuntimeScope scope = scope();
        AgentThread thread = createThread(scope, 416001L);
        AgentMessage input = createInputMessage(scope, thread, 416002L);
        AgentRun run =
                queuedRun(416003L, scope, thread.id(), input.id(), "queued-cancel", hex("26"));
        runs.insert(run);

        assertThat(
                        runs.updateIfVersionMatches(
                                run.requestCancel(NOW.plusSeconds(3)), run.versionNo()))
                .isTrue();

        AgentRun persisted = runs.findById(scope, run.id()).orElseThrow();
        assertThat(persisted.status()).isEqualTo(AgentRunStatus.CANCEL_REQUESTED);
        assertThat(persisted.startedAt()).isNull();
    }

    @Test
    void candidateScansProjectOnlyWakeAndDeliveryFactsAndMutationStillRequiresExactScopedCas() {
        AgentRuntimeScope scope = scope();
        AgentThread thread = createThread(scope, 421001L);
        AgentMessage input = createInputMessage(scope, thread, 422001L);
        AgentRun run =
                queuedRun(423001L, scope, thread.id(), input.id(), "run-idem", hex("31"))
                        .start(9002L, NOW.plusSeconds(1));
        runs.insert(run);
        AgentRunEvent event = event(424001L, scope, run.id(), 1L, "APPROVAL_READY");
        transactionTemplate.executeWithoutResult(
                ignored -> {
                    events.appendAll(List.of(event));

                    assertThat(
                                    runs.updateIfVersionMatches(
                                            run.withLastEventSequence(event.sequence()),
                                            run.versionNo()))
                            .isTrue();
                });

        List<AgentRunWakeCandidate> wakeCandidates = runs.listApprovalResumeCandidates(0L, 10);
        assertThat(wakeCandidates)
                .extracting(AgentRunWakeCandidate::runId)
                .doesNotContain(run.id());
        assertThat(runs.approvalResumeReady(scope, run.id())).isFalse();

        List<AgentRunDeliveryCandidate> deliveryCandidates =
                runs.listDeliveryReconciliationCandidates(0L, 10);
        assertThat(deliveryCandidates)
                .extracting(AgentRunDeliveryCandidate::runId)
                .contains(run.id());
        assertThat(deliveryCandidates.getFirst().deadlineAt()).isEqualTo(run.deadlineAt());
        assertThat(runs.updateIfVersionMatches(run.withLastEventSequence(2L), 99L)).isFalse();
    }

    @Test
    void stateAndEventRollBackAsOneCallerTransaction() {
        AgentRuntimeScope scope = scope();
        AgentThread thread = createThread(scope, 431001L);
        AgentMessage input = createInputMessage(scope, thread, 432001L);
        AgentRun run = queuedRun(433001L, scope, thread.id(), input.id(), "run-idem", hex("41"));
        runs.insert(run);
        AgentRunEvent event = event(434001L, scope, run.id(), 1L, "RUN_STARTED");

        assertThatThrownBy(
                        () ->
                                transactionTemplate.executeWithoutResult(
                                        ignored -> {
                                            assertThat(
                                                            runs.updateIfVersionMatches(
                                                                    run.start(
                                                                            9002L,
                                                                            NOW.plusSeconds(2)),
                                                                    0L))
                                                    .isTrue();
                                            events.appendAll(List.of(event));

                                            throw new ForcedRollbackException();
                                        }))
                .isInstanceOf(ForcedRollbackException.class);

        assertThat(runs.findById(scope, run.id()).orElseThrow().status())
                .isEqualTo(AgentRunStatus.QUEUED);
        assertThat(events.listAfter(scope, run.id(), 0L, 10)).isEmpty();
    }

    @Test
    void approvalDecisionsUseStringEventKeysAndScopedCas() {
        AgentRuntimeScope scope = scope();
        AgentThread thread = createThread(scope, 451001L);
        AgentMessage input = createInputMessage(scope, thread, 452001L);
        AgentRun run =
                queuedRun(453001L, scope, thread.id(), input.id(), "approval-run", hex("61"))
                        .start(9002L, NOW.plusSeconds(2))
                        .waitForApproval(NOW.plusSeconds(3));
        runs.insert(run);
        AgentRunStep step =
                AgentRunStep.pending(
                                454001L,
                                scope,
                                run.id(),
                                1,
                                AgentRunStepType.TOOL,
                                "approval-step",
                                NOW.plusSeconds(3))
                        .start(NOW.plusSeconds(4));
        steps.insert(step);
        AgentToolCall toolCall = toolCall(455001L, scope, run.id(), step.id(), NOW.plusSeconds(5));
        toolCalls.insert(toolCall);

        AgentApproval approval =
                AgentApproval.create(
                        456001L,
                        scope,
                        run.id(),
                        step.id(),
                        toolCall.id(),
                        run.asyncJobId(),
                        AgentApprovalMode.SINGLE,
                        AgentCapabilityRiskLevel.BUSINESS_MUTATION,
                        storedPayload("ee"),
                        digest("ee"),
                        NOW.plusSeconds(60),
                        NOW.plusSeconds(6));
        approvals.insert(approval);
        assertThat(
                        toolCalls.updateIfVersionMatches(
                                toolCall.waitForApproval(approval.id(), NOW.plusSeconds(7)),
                                toolCall.versionNo()))
                .isTrue();
        transactionTemplate.executeWithoutResult(
                ignored ->
                        assertThat(toolCalls.findByIdForUpdate(scope, toolCall.id()))
                                .map(AgentToolCall::id)
                                .contains(toolCall.id()));

        assertThat(approvals.findById(scope, approval.id()))
                .map(AgentApproval::asyncJobId)
                .contains(run.asyncJobId());
        assertThat(
                        approvals.findById(
                                new AgentRuntimeScope(TENANT_TWO_ID, PLATFORM_APP_ID), approval.id()))
                .isEmpty();
        assertThat(approvals.findPendingByRunId(scope, run.id()))
                .extracting(AgentApproval::id)
                .containsExactly(approval.id());
        assertThat(approvals.listDueCandidates(NOW.plusSeconds(61), Instant.EPOCH, 0L, 10))
                .extracting(candidate -> candidate.approvalId())
                .contains(approval.id());

        AgentApprovalDecision decision =
                new AgentApprovalDecision(
                        457001L,
                        scope,
                        approval.id(),
                        "human-approval:tenant-990101:request-42",
                        1,
                        AgentApprovalDecisionValue.APPROVE,
                        PrincipalType.SYS_USER,
                        9002L,
                        "approved",
                        digest("ef"),
                        NOW.plusSeconds(8));
        approvals.insertDecision(decision);
        assertThat(
                        approvals.findDecisionByEventId(
                                scope, "human-approval:tenant-990101:request-42"))
                .contains(decision);
        assertThat(approvals.findDecisionByEventId(scope, "missing-event")).isEmpty();
        assertThat(approvals.findDecisions(scope, approval.id())).containsExactly(decision);

        AgentApproval approved = approval.record(decision);
        assertThat(approvals.updateIfVersionMatches(approved, approval.versionNo())).isTrue();
        assertThat(
                        approvals.updateIfVersionMatches(
                                approved.consume(NOW.plusSeconds(9)), approval.versionNo()))
                .isFalse();
        assertThat(approvals.findById(scope, approval.id()).orElseThrow().status())
                .isEqualTo(AgentApprovalStatus.APPROVED);
    }

    @Test
    void budgetReservationsUsageLedgerAndSummariesUseExactScopeAndStableIdempotency() {
        AgentRuntimeScope scope = scope();
        AgentThread thread = createThread(scope, 461001L);
        AgentMessage input = createInputMessage(scope, thread, 462001L);
        AgentRun run = queuedRun(463001L, scope, thread.id(), input.id(), "budget-run", hex("71"));
        runs.insert(run);

        AgentBudgetReservation runReservation =
                AgentBudgetReservation.reserve(
                        464001L,
                        scope,
                        run.id(),
                        AgentBudgetReservationScope.RUN,
                        run.id(),
                        "run-budget",
                        AgentBudgetUnit.INPUT_TOKEN,
                        new BigDecimal("100.000000"),
                        NOW.plusSeconds(3));
        budgets.insertReservation(runReservation);
        AgentBudgetReservation settled =
                runReservation.settle(new BigDecimal("12.000000"), NOW.plusSeconds(4));
        assertThat(budgets.updateReservationIfVersionMatches(settled, runReservation.versionNo()))
                .isTrue();

        transactionTemplate.executeWithoutResult(
                ignored ->
                        assertThat(
                                        budgets.findReservationGroupForUpdate(
                                                scope, run.id(), "run-budget"))
                                .extracting(AgentBudgetReservation::id)
                                .containsExactly(runReservation.id()));

        AgentUsageLedgerEntry usage =
                new AgentUsageLedgerEntry(
                        465001L,
                        scope,
                        run.id(),
                        runReservation.id(),
                        "model.input",
                        AgentBudgetUnit.INPUT_TOKEN,
                        new BigDecimal("12.000000"),
                        NOW.plusSeconds(5));
        budgets.appendUsage(usage);
        assertThat(budgets.listUsageByRun(scope, run.id(), 0L, 10)).containsExactly(usage);
        assertThat(
                        budgets.listUsageByRun(
                                new AgentRuntimeScope(TENANT_TWO_ID, PLATFORM_APP_ID),
                                run.id(),
                                0L,
                                10))
                .isEmpty();
        assertThat(
                        budgets.summarizeUsage(
                                scope,
                                new AgentUsageAggregateQuery(
                                        NOW, NOW.plusSeconds(10), DEFINITION_ID, null, 10)))
                .singleElement()
                .satisfies(
                        row -> {
                            assertThat(row.definitionId()).isEqualTo(DEFINITION_ID);
                            assertThat(row.usageCode()).isEqualTo("model.input");
                            assertThat(row.budgetUnit()).isEqualTo(AgentBudgetUnit.INPUT_TOKEN);
                            assertThat(row.totalAmount()).isEqualByComparingTo("12.000000");
                            assertThat(row.entryCount()).isEqualTo(1L);
                        });

        AgentRunStep step =
                AgentRunStep.pending(
                                466001L,
                                scope,
                                run.id(),
                                1,
                                AgentRunStepType.TOOL,
                                "budget-tool-step",
                                NOW.plusSeconds(6))
                        .start(NOW.plusSeconds(7));
        steps.insert(step);
        AgentToolCall toolCall = toolCall(467001L, scope, run.id(), step.id(), NOW.plusSeconds(8));
        toolCalls.insert(toolCall);
        AgentBudgetReservation toolReservation =
                AgentBudgetReservation.reserve(
                        468001L,
                        scope,
                        run.id(),
                        AgentBudgetReservationScope.TOOL_CALL,
                        toolCall.id(),
                        "tool-budget",
                        AgentBudgetUnit.TOOL_CALL,
                        new BigDecimal("1.000000"),
                        NOW.plusSeconds(9));
        budgets.insertReservation(toolReservation);
        transactionTemplate.executeWithoutResult(
                ignored -> {
                    assertThat(budgets.committedAmounts(scope, run.id()))
                            .containsEntry(AgentBudgetUnit.INPUT_TOKEN, new BigDecimal("12.000000"))
                            .containsEntry(AgentBudgetUnit.TOOL_CALL, new BigDecimal("1.000000"));
                    assertThat(
                                    budgets.committedAmounts(
                                            new AgentRuntimeScope(scope.tenantId(), 999999L),
                                            run.id()))
                            .isEmpty();
                    assertThat(
                                    budgets.committedAmounts(
                                            new AgentRuntimeScope(
                                                    TENANT_TWO_ID, scope.sourceAppId()),
                                            run.id()))
                            .isEmpty();
                });
        transactionTemplate.executeWithoutResult(
                ignored ->
                        assertThat(budgets.findReservationForUpdate(scope, toolReservation.id()))
                                .map(AgentBudgetReservation::scopeRefId)
                                .contains(toolCall.id()));

        assertThat(budgets.releaseAllReservedForRun(scope, run.id(), NOW.plusSeconds(10)))
                .isEqualTo(1);
        transactionTemplate.executeWithoutResult(
                ignored ->
                        assertThat(
                                        budgets.findReservationForUpdate(
                                                        scope, toolReservation.id())
                                                .orElseThrow()
                                                .status())
                                .isEqualTo(AgentBudgetReservationStatus.RELEASED));
        transactionTemplate.executeWithoutResult(
                ignored ->
                        assertThat(budgets.committedAmounts(scope, run.id()))
                                .containsOnlyKeys(AgentBudgetUnit.INPUT_TOKEN));
    }

    @Test
    void cleanupLeavesTerminalAndActiveAgentBodiesAndDigestsIntact() {
        AgentRuntimeScope scope = scope();
        AgentThread terminalThread = createThread(scope, 441001L);
        AgentMessage terminalMessage = createInputMessage(scope, terminalThread, 442001L);
        AgentRun terminalRun =
                queuedRun(
                                443001L,
                                scope,
                                terminalThread.id(),
                                terminalMessage.id(),
                                "terminal-run",
                                hex("51"))
                        .start(9002L, NOW.plusSeconds(2))
                        .succeed(9002L, NOW.plusSeconds(30));
        runs.insert(terminalRun);
        jdbcTemplate.update(
                """
                update agent_message
                set run_id = ?, content_retention_expires_at = ?
                where id = ? and tenant_id = ? and source_app_id = ?
                """,
                terminalRun.id(),
                ts(NOW.minusSeconds(1)),
                terminalMessage.id(),
                scope.tenantId(),
                scope.sourceAppId());

        AgentRunStep step =
                AgentRunStep.pending(
                                444001L,
                                scope,
                                terminalRun.id(),
                                1,
                                AgentRunStepType.TOOL,
                                "tool-step",
                                NOW.plusSeconds(4))
                        .start(NOW.plusSeconds(5))
                        .succeed(NOW.plusSeconds(6));
        steps.insert(step);
        AgentToolCall terminalTool =
                toolCall(445001L, scope, terminalRun.id(), step.id(), NOW.plusSeconds(7))
                        .startExecution("receipt-1", NOW.plusSeconds(8))
                        .succeed(
                                storedPayload("cc"),
                                digest("cc"),
                                NOW.minusSeconds(1),
                                NOW.plusSeconds(9));
        toolCalls.insert(terminalTool);
        jdbcTemplate.update(
                """
                update agent_tool_call
                set arguments_retention_expires_at = ?
                where id = ? and tenant_id = ? and source_app_id = ?
                """,
                ts(NOW.minusSeconds(1)),
                terminalTool.id(),
                scope.tenantId(),
                scope.sourceAppId());

        AgentThread activeThread = createThread(scope, 446001L);
        AgentMessage activeMessage = createInputMessage(scope, activeThread, 447001L);
        AgentRun activeRun =
                queuedRun(
                        448001L,
                        scope,
                        activeThread.id(),
                        activeMessage.id(),
                        "active-run",
                        hex("52"));
        runs.insert(activeRun);
        jdbcTemplate.update(
                """
                update agent_message
                set run_id = ?, content_retention_expires_at = ?
                where id = ? and tenant_id = ? and source_app_id = ?
                """,
                activeRun.id(),
                ts(NOW.minusSeconds(1)),
                activeMessage.id(),
                scope.tenantId(),
                scope.sourceAppId());

        assertThat(cleanupPolicies.targets())
                .extracting(io.saasforge.retention.core.RetentionTargetView::targetCode)
                .doesNotContain("agent-message", "agent-tool-call", "agent-approval", "agent-scope-session");
        var summary = cleanup.run(new io.saasforge.retention.core.RetentionRunRequest(false, java.util.Set.of()),
                io.saasforge.security.ExecutionScope.APP, scope.sourceAppId(),
                io.saasforge.app.retention.RetentionJobFixture.running(jdbcTemplate, clock,
                        io.saasforge.security.ExecutionScope.APP, scope.sourceAppId()));
        assertThat(summary.failedTargetCount()).isZero();
        assertThat(messages.findById(scope, terminalMessage.id()).orElseThrow().storedContent().isRedacted()).isFalse();
        assertThat(messages.findById(scope, activeMessage.id()).orElseThrow().storedContent().isRedacted()).isFalse();
        assertThat(messages.findById(scope, terminalMessage.id()).orElseThrow().contentFingerprint()).isEqualTo(digest("aa"));
        var retainedTool = toolCalls.findById(scope, terminalTool.id()).orElseThrow();
        assertThat(retainedTool.storedArguments().isRedacted()).isFalse();
        assertThat(retainedTool.storedResult().isRedacted()).isFalse();
        assertThat(retainedTool.argumentFingerprint()).isEqualTo(digest("bb"));
        assertThat(retainedTool.resultFingerprint()).isEqualTo(digest("cc"));
    }

    private AgentThread createThread(AgentRuntimeScope scope, Long threadId) {
        AgentThread thread = thread(threadId, scope, "thread-" + threadId, hex("61"));
        threads.insert(thread);
        return thread;
    }

    private AgentMessage createInputMessage(
            AgentRuntimeScope scope, AgentThread thread, Long messageId) {
        AgentMessageSequenceAllocation allocation =
                threads.advanceMessageSequence(
                                scope,
                                thread.id(),
                                thread.versionNo(),
                                thread.lastMessageSequence(),
                                NOW.plusSeconds(1))
                        .orElseThrow();
        AgentMessage message =
                message(
                        messageId,
                        scope,
                        thread.id(),
                        null,
                        allocation.messageSequence(),
                        NOW.plusSeconds(2));
        messages.insert(message);
        return message;
    }

    private static AgentThread thread(
            Long id, AgentRuntimeScope scope, String idempotencyKey, String requestHash) {
        return AgentThread.create(
                id,
                scope,
                DEFINITION_ID,
                RELEASE_ID,
                PrincipalType.SYS_USER,
                9001L,
                AuthenticationMethod.BEARER,
                idempotencyKey,
                requestHash,
                NOW);
    }

    private static AgentMessage message(
            Long id,
            AgentRuntimeScope scope,
            Long threadId,
            Long runId,
            int sequence,
            Instant createdAt) {
        return AgentMessage.create(
                id,
                scope,
                threadId,
                runId,
                sequence,
                AgentMessageRole.USER,
                AgentDataClassification.CONFIDENTIAL,
                storedPayload("aa"),
                digest("aa"),
                "safe user prompt",
                NOW.plusSeconds(600),
                PrincipalType.SYS_USER,
                9001L,
                createdAt);
    }

    private static AgentRun queuedRun(
            Long id,
            AgentRuntimeScope scope,
            Long threadId,
            Long inputMessageId,
            String idempotencyKey,
            String requestHash) {
        return AgentRun.queue(
                id,
                scope,
                threadId,
                RELEASE_ID,
                inputMessageId,
                700000L + id,
                idempotencyKey,
                requestHash,
                snapshot(scope),
                NOW,
                NOW.plusSeconds(600));
    }

    private static AgentToolCall toolCall(
            Long id, AgentRuntimeScope scope, Long runId, Long stepId, Instant createdAt) {
        return AgentToolCall.propose(
                id,
                scope,
                runId,
                stepId,
                CAPABILITY_VERSION_ID,
                AgentCapabilityRef.of("file.parse", 1),
                storedPayload("bb"),
                digest("bb"),
                NOW.plusSeconds(600),
                AgentCapabilityRiskLevel.READ_ONLY,
                AgentApprovalMode.NONE,
                "tool-" + id,
                createdAt);
    }

    private static AgentRunEvent event(
            Long id, AgentRuntimeScope scope, Long runId, long sequence, String eventType) {
        return new AgentRunEvent(
                id,
                scope,
                runId,
                sequence,
                eventType,
                OBJECT_MAPPER.createObjectNode().put("event", eventType),
                NOW.plusSeconds(sequence));
    }

    private static AgentRunIdentitySnapshot snapshot(AgentRuntimeScope scope) {
        return new AgentRunIdentitySnapshot(
                scope.sourceAppId(),
                "platform",
                "Platform Console",
                1L,
                scope.tenantId(),
                PrincipalType.SYS_USER,
                9001L,
                AuthenticationMethod.BEARER,
                8001L,
                "trace-1",
                hex("01"),
                hex("02"),
                hex("03"),
                hex("04"));
    }

    private static AgentRuntimeScope scope() {
        return new AgentRuntimeScope(TENANT_ONE_ID, PLATFORM_APP_ID);
    }

    private void seedAppsAndTenants() {
        jdbcTemplate.update(
                """
insert into sys_app (
    id, app_code, app_name, app_type, status, config_payload,
    created_at, updated_at, version_no
) values (
    ?, 'app-b-agent-runtime-test', 'Secondary App Agent Runtime Test', 'BUSINESS', 'ACTIVE',
    '{}'::jsonb, now(), now(), 0
) on conflict (id) do nothing
""",
                SECONDARY_APP_ID);
        jdbcTemplate.update(
                """
                insert into sys_tenant (
                    id, tenant_code, tenant_name, tenant_type, status, isolation_mode,
                    created_at, updated_at
                ) values (
                    ?, 'agent-runtime-tenant-one', 'Agent Runtime Tenant One', 'ORGANIZATION',
                    'ACTIVE', 'SHARED_SCHEMA', now(), now()
                ) on conflict (id) do nothing
                """,
                TENANT_ONE_ID);
        jdbcTemplate.update(
                """
                insert into sys_tenant (
                    id, tenant_code, tenant_name, tenant_type, status, isolation_mode,
                    created_at, updated_at
                ) values (
                    ?, 'agent-runtime-tenant-two', 'Agent Runtime Tenant Two', 'ORGANIZATION',
                    'ACTIVE', 'SHARED_SCHEMA', now(), now()
                ) on conflict (id) do nothing
                """,
                TENANT_TWO_ID);
    }

    private void seedSharedReleaseGraph(
            Long appId,
            Long definitionId,
            Long releaseId,
            Long capabilityId,
            Long capabilityVersionId,
            Long bindingId) {
        jdbcTemplate.update(
                """
                insert into agent_definition (
                    id, app_id, tenant_id, agent_code, agent_name, status, last_release_no,
                    created_by, created_at, updated_at, version_no
                ) values (?, ?, null, 'runtime-agent', 'Runtime Agent', 'ACTIVE', 1, 9001, ?, ?, 0)
                """,
                definitionId,
                appId,
                ts(NOW),
                ts(NOW));
        var nativeScope = io.saasforge.metadata.MetadataOwner.app(appId);
        var nativeRelease = io.saasforge.agent.core.definition.AgentRelease.stage(releaseId, nativeScope,
                definitionId, 1, io.saasforge.app.testsupport.AgentReleaseFixtures.content(8, 60000),
                java.util.List.of(new io.saasforge.agent.core.definition.AgentReleaseCapabilityBinding(
                        capabilityVersionId, AgentCapabilityRef.of("file.parse", 1),
                        AgentCapabilityRiskLevel.READ_ONLY, AgentApprovalMode.NONE)),
                "release-idem", hex("71"), 9001L, NOW);
        var releaseEntity = new io.saasforge.agent.adapter.persistence.mybatis.metadata.AgentMetadataEntityConverter()
                .toReleaseEntity(nativeRelease);
        jdbcTemplate.update("""
                insert into agent_release(id, app_id, definition_id, release_no, idempotency_key, request_hash,
                    status, content_payload, content_hash, validated_at, created_by, created_at, updated_at, version_no)
                values (?, ?, ?, 1, 'release-idem', ?, 'STAGED', ?::jsonb, ?, ?, 9001, ?, ?, 0)
                """, releaseId, appId, definitionId, hex("71"),
                org.springframework.test.util.ReflectionTestUtils.getField(releaseEntity, "contentPayload"),
                nativeRelease.contentHash(), ts(NOW), ts(NOW), ts(NOW));
        jdbcTemplate.update(
                """
insert into agent_capability (
    id, app_id, tenant_id, capability_code, capability_name, capability_kind, status,
    created_by, created_at, updated_at, version_no
) values (?, ?, null, 'file.parse', 'File Parse', 'TOOL', 'ACTIVE', 9001, ?, ?, 0)
""",
                capabilityId,
                appId,
                ts(NOW),
                ts(NOW));
        jdbcTemplate.update(
                """
insert into agent_capability_version (
    id, app_id, tenant_id, capability_id, capability_version, capability_kind,
    execution_target, status, input_schema, output_schema, data_classification,
    required_permissions, allowed_principal_types, allowed_authentication_methods,
    audiences, risk_level, minimum_approval_mode, idempotency_mode,
    retry_policy_payload, cost_model_payload, timeout_millis, max_input_bytes,
    max_output_bytes, content_hash, created_by, published_at, created_at, updated_at, version_no
) values (?, ?, null, ?, 1, 'TOOL',
    'LOCAL_TRUSTED', 'ACTIVE', '{}'::jsonb, '{}'::jsonb, 'INTERNAL',
    '[]'::jsonb, '[]'::jsonb, '[]'::jsonb, '[]'::jsonb,
    'READ_ONLY', 'NONE', 'IDEMPOTENT', '{}'::jsonb, '{}'::jsonb,
    1000, 1024, 1024, ?, 9001, ?, ?, ?, 0)
""",
                capabilityVersionId,
                appId,
                capabilityId,
                hex("73"),
                ts(NOW),
                ts(NOW),
                ts(NOW));
        jdbcTemplate.update(
                """
insert into agent_release_capability (
    id, app_id, tenant_id, agent_release_id, capability_version_id, sort_no, created_at, updated_at
) values (?, ?, null, ?, ?, 0, ?, ?)
""",
                bindingId,
                appId,
                releaseId,
                capabilityVersionId,
                ts(NOW),
                ts(NOW));
        assertThat(jdbcTemplate.update("""
                update agent_release set status='ACTIVE', validated_at=?, published_by=9001,
                    published_at=?, updated_at=?, version_no=version_no+1 where id=? and status='STAGED'
                """, ts(NOW), ts(NOW), ts(NOW), releaseId)).isEqualTo(1);
    }

    private static Timestamp ts(Instant instant) {
        return Timestamp.from(instant);
    }

    private static AgentStoredPayload storedPayload(String prefix) {
        return new AgentStoredPayload("{}", hex(prefix));
    }

    private static AgentPayloadDigest digest(String prefix) {
        return new AgentPayloadDigest(hex(prefix));
    }

    private static String hex(String prefix) {
        return prefix + "0".repeat(64 - prefix.length());
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class AgentSubmissionServiceTestConfiguration {

        @Bean
        @Primary
        Clock agentRuntimeTestClock() {
            return Clock.fixed(NOW, ZoneOffset.UTC);
        }

        @Bean("agentIdSupplier")
        Supplier<Long> agentIdSupplier() {
            AtomicLong nextId = new AtomicLong(880000L);
            return nextId::incrementAndGet;
        }

        @Bean
        @Primary
        AgentPayloadCodec agentPayloadCodec() {
            return new TestAgentPayloadCodec();
        }

        @Bean
        RecordingAgentRunDispatchPort agentRunDispatchPort() {
            return new RecordingAgentRunDispatchPort();
        }
    }

    static final class RecordingAgentRunDispatchPort implements AgentRunDispatchPort {

        private final List<AgentRunDispatchRequest> requests = new ArrayList<>();

        @Override
        public AgentRunDispatchResult dispatch(AgentRunDispatchRequest request) {
            requests.add(request);
            return new AgentRunDispatchResult(990001L, NOW.plusSeconds(300));
        }

        private List<AgentRunDispatchRequest> requests() {
            return List.copyOf(requests);
        }

        private void reset() {
            requests.clear();
        }
    }

    private static final class TestAgentPayloadCodec
            implements AgentPayloadCodec {

        @Override
        public AgentStoredPayload encode(
                AgentPayloadContext context, JsonNode plaintext) {
            return new AgentStoredPayload("{}", hex("ab"));
        }

        @Override
        public AgentPayloadDigest fingerprint(
                AgentPayloadContext context, JsonNode plaintext) {
            return new AgentPayloadDigest(hex("ab"));
        }

        @Override
        public JsonNode decode(
                AgentPayloadContext context, AgentStoredPayload storedPayload) {
            throw new UnsupportedOperationException("not required by persistence smoke test");
        }
    }

    private static final class ForcedRollbackException extends RuntimeException {}
}
