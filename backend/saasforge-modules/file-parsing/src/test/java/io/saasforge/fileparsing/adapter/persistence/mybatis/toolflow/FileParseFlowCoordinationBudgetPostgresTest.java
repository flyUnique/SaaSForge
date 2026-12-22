package io.saasforge.fileparsing.adapter.persistence.mybatis.toolflow;

import io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowAdvanceResult;
import io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowExecutionService;
import io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowReducer;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowAdmission;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowExecutionWindow;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowInputSnapshot;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRunRef;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowScope;
import io.saasforge.fileparsing.core.toolflow.runtime.FlowExecutionAuthority;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowPlanResolver;
import io.saasforge.fileparsing.support.FileParseToolFlowTestRuntime;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.Arguments;
import static org.mockito.ArgumentMatchers.any;
import static io.saasforge.fileparsing.support.FileParseToolFlowTestRuntime.node;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.spy;

/** Owning transactions distinguish an exhausted local tick from changed durable execution authority. */
class FileParseFlowCoordinationBudgetPostgresTest extends FileParseFlowPostgresSupport {
    @ParameterizedTest @ValueSource(longs = {10, 20})
    void expiryDuringARealOwnerRowLockWaitYieldsWithoutCreatingNodeJobs(long app) throws Exception {
        try (var engine = new FileParseToolFlowTestRuntime()) {
            var clock = new MutableClock(); var runtime = spy(runtime(clock));
            var plan = FileParseFlowRuntimePostgresTest.compile(engine, node("inspect", "inspect", "{}"));
            var service = service(engine, runtime, plan, clock); var ref = service.open(admission(app, plan));
            var authority = authority(app, NOW.plusSeconds(2));
            var entering = new CountDownLatch(1);
            doAnswer(call -> { entering.countDown(); return call.callRealMethod(); }).when(runtime).load(ref, authority);
            var completion = new CompletableFuture<FileParseFlowAdvanceResult>();
            tx.executeWithoutResult(transaction -> {
                jdbc.queryForObject("select id from file_parse_request where tenant_id=7 and source_app_id=? and id=? for update",
                        Long.class, app, app == 10 ? 100 : 200);
                Thread.startVirtualThread(() -> {
                    try { completion.complete(service.advanceUntil(ref, authority, NOW.plusSeconds(2))); }
                    catch (Throwable failure) { completion.completeExceptionally(failure); }
                });
                try { assertThat(entering.await(5, TimeUnit.SECONDS)).isTrue(); }
                catch (InterruptedException interrupted) { throw new AssertionError(interrupted); }
                org.awaitility.Awaitility.await().atMost(java.time.Duration.ofSeconds(5)).untilAsserted(() ->
                        assertThat(jdbc.queryForObject("select count(*) from pg_stat_activity where datname=current_database() and pid<>pg_backend_pid() and wait_event_type='Lock'", Integer.class)).isPositive());
                clock.now = NOW.plusSeconds(2);
            });
            assertThatCode(() -> assertThat(completion.get(5, TimeUnit.SECONDS))
                    .isInstanceOf(FileParseFlowAdvanceResult.Pending.class)).doesNotThrowAnyException();
            assertThat(jdbc.queryForObject("select count(*) from file_parse_flow_node", Integer.class)).isZero();
            assertThat(jdbc.queryForObject("select count(*) from async_job where job_id>20000", Integer.class)).isZero();
            assertThat(runs.find(ref).orElseThrow().state().name()).isEqualTo("RUNNING");
        }
    }

    @ParameterizedTest @ValueSource(longs = {10, 20})
    void aCommitThatUsesUpTheTickRollsBackAndTheNextClaimCompletesOnce(long app) {
        try (var engine = new FileParseToolFlowTestRuntime()) {
            var clock = new MutableClock(); var runtime = runtime(clock);
            var plan = FileParseFlowRuntimePostgresTest.compile(engine, node("inspect", "inspect", "{}"));
            var service = service(engine, runtime, plan, clock); var ref = service.open(admission(app, plan));
            clock.onSchedule = () -> clock.now = NOW.plusSeconds(2);
            assertThatCode(() -> assertThat(service.advanceUntil(ref, authority(app, NOW.plusSeconds(2)), NOW.plusSeconds(2)))
                    .isInstanceOf(FileParseFlowAdvanceResult.Pending.class)).doesNotThrowAnyException();
            assertThat(jdbc.queryForObject("select count(*) from file_parse_flow_node", Integer.class)).isZero();
            assertThat(jdbc.queryForObject("select count(*) from async_job where job_id>20000", Integer.class)).isZero();
            assertThat(runs.find(ref).orElseThrow().budget().dynamicNodes()).isZero();
            clock.onSchedule = () -> { };
            var fresh = authority(app, NOW.plusSeconds(4));
            assertThat(service.advanceUntil(ref, fresh, NOW.plusSeconds(4))).isInstanceOf(FileParseFlowAdvanceResult.Pending.class);
            assertThat(service.advanceUntil(ref, fresh, NOW.plusSeconds(4))).isInstanceOf(FileParseFlowAdvanceResult.Pending.class);
            var saved = jdbc.queryForMap("select id,current_job_id from file_parse_flow_node where kind='TOOL'");
            long nodeId = ((Number)saved.get("id")).longValue(), childId = ((Number)saved.get("current_job_id")).longValue();
            jdbc.update("update async_job set status='RUNNING',attempts=1 where job_id=?", childId);
            var child = new FlowExecutionAuthority(7, 1, app == 10 ? 900L : 910L, 1, DEADLINE, childId, 1, null, null,
                    HASH, plan.tools().getFirst().descriptorDigest(), NOW.plusSeconds(30));
            var dynamic = support(clock);
            var lease = new MybatisFileParseFlowNodeRepository(dynamic).claim(
                    new io.saasforge.fileparsing.core.toolflow.runtime.FlowNodeRef(ref, nodeId), child, clock).orElseThrow();
            assertThat(new MybatisFileParseFlowAttemptRepository(dynamic).accept(lease,
                    io.saasforge.fileparsing.core.toolflow.tool.FileParseToolResult.success(JSON.readTree("{\"nativeTextLength\":9}"))).accepted()).isTrue();
            jdbc.update("update async_job set status='SUCCEEDED' where job_id=?", childId);
            assertThat(service.advanceUntil(ref, fresh, NOW.plusSeconds(4))).isInstanceOf(FileParseFlowAdvanceResult.Complete.class);
            assertThat(service.advanceUntil(ref, fresh, NOW.plusSeconds(4))).isInstanceOf(FileParseFlowAdvanceResult.Complete.class);
            assertThat(jdbc.queryForObject("select count(*) from file_parse_flow_attempt", Integer.class)).isEqualTo(1);
            assertThat(jdbc.queryForObject("select count(*) from async_job where job_id>20000", Integer.class)).isEqualTo(1);
            assertThat(jdbc.queryForObject("select count(*) from file_parse_flow_attempt where native_ref_id is not null", Integer.class)).isZero();
        }
    }
    @ParameterizedTest @CsvSource({"10,OWNER", "20,OWNER", "10,JOB", "20,JOB", "10,RECEIPT", "20,RECEIPT", "10,DEADLINE", "20,DEADLINE"})
    void realExecutionFencesStillRejectBeforeTheShortStop(long app, String fence) {
        try (var engine = new FileParseToolFlowTestRuntime()) {
            var clock = new MutableClock(); var runtime = runtime(clock);
            var plan = FileParseFlowRuntimePostgresTest.compile(engine, node("inspect", "inspect", "{}"));
            var service = service(engine, runtime, plan, clock); var ref = service.open(admission(app, plan));
            long request = app == 10 ? 100 : 200, parent = app == 10 ? 900 : 910;
            switch (fence) {
                case "OWNER" -> jdbc.update("update file_parse_request set version_no=8 where source_app_id=? and id=?", app, request);
                case "JOB" -> jdbc.update("update async_job set attempts=2 where source_app_id=? and job_id=?", app, parent);
                case "RECEIPT" -> jdbc.update("update file_parse_stage_receipt set status='FAILED' where source_app_id=? and id=?", app, request+300);
                case "DEADLINE" -> jdbc.update("update async_job set timeout_at=? where source_app_id=? and job_id=?", at(DEADLINE.plusSeconds(1)), app, parent);
                default -> throw new AssertionError(fence);
            }
            assertThatThrownBy(() -> service.advanceUntil(ref, authority(app, DEADLINE), NOW.plusSeconds(2))).hasMessage("FLOW_COORDINATOR_STALE");
            assertThat(jdbc.queryForObject("select count(*) from file_parse_flow_node", Integer.class)).isZero();
        }
    }
    @ParameterizedTest @CsvSource({"10,OWNER", "20,OWNER", "10,JOB", "20,JOB", "10,RECEIPT", "20,RECEIPT", "10,WINDOW", "20,WINDOW", "10,DEADLINE", "20,DEADLINE"})
    void simultaneousAuthorityInvalidationAndTickExpiryCannotBecomePending(long app, String fence) {
        try (var engine = new FileParseToolFlowTestRuntime()) {
            var clock = new MutableClock(); var runtime = spy(runtime(clock));
            var plan = FileParseFlowRuntimePostgresTest.compile(engine, node("inspect", "inspect", "{}"));
            var service = service(engine, runtime, plan, clock); var ref = service.open(admission(app, plan));
            var authority = authority(app, NOW.plusSeconds(2));
            doAnswer(call -> {
                long request = app == 10 ? 100 : 200, parent = app == 10 ? 900 : 910;
                switch (fence) {
                    case "OWNER" -> jdbc.update("update file_parse_request set version_no=8 where source_app_id=? and id=?", app, request);
                    case "JOB" -> jdbc.update("update async_job set attempts=2 where source_app_id=? and job_id=?", app, parent);
                    case "RECEIPT" -> jdbc.update("update file_parse_stage_receipt set status='FAILED' where source_app_id=? and id=?", app, request+300);
                    case "WINDOW" -> {
                        jdbc.update("update file_parse_request set version_no=8 where source_app_id=? and id=?", app, request);
                        jdbc.update("update file_parse_stage_receipt set request_generation=8 where source_app_id=? and id=?", app, request+300);
                        runs.adoptWindow(ref, plan, new FileParseFlowExecutionWindow(8, parent, request+300, 2, DEADLINE, null, null, "async-job:"+parent));
                    }
                    case "DEADLINE" -> clock.now = DEADLINE;
                    default -> throw new AssertionError(fence);
                }
                if (!fence.equals("DEADLINE")) clock.now = NOW.plusSeconds(2);
                return call.callRealMethod();
            }).when(runtime).load(ref, authority);
            assertThatThrownBy(() -> service.advanceUntil(ref, authority, NOW.plusSeconds(2))).hasMessage("FLOW_COORDINATOR_STALE");
        }
    }
    enum YieldPoint { ENTRY, PLAN, REDUCER, EVAL }
    enum Fence { CURRENT, OWNER, JOB, RECEIPT, WINDOW, DEADLINE }
    static java.util.stream.Stream<Arguments> expiredYields() {
        return java.util.stream.Stream.of(10L, 20L).flatMap(app -> java.util.Arrays.stream(YieldPoint.values())
                .flatMap(point -> java.util.Arrays.stream(Fence.values()).map(fence -> Arguments.of(app, point, fence))));
    }
    @ParameterizedTest @MethodSource("expiredYields")
    void everyExpiredYieldStillChecksDurableExecutionFences(long app, YieldPoint point, Fence fence) {
        try (var engine = new FileParseToolFlowTestRuntime()) {
            var clock = new MutableClock(); var runtime = runtime(clock);
            var compileRequest = FileParseToolFlowTestRuntime.request(point == YieldPoint.EVAL ? FileParseFlowRuntimePostgresTest.choice() : node("inspect", "inspect", "{}"));
            var plan = engine.compiler.compile(new io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowCompileRequest(
                    compileRequest.definition(), compileRequest.stageCode(), compileRequest.inputSchema(), io.saasforge.expression.model.ExpressionScopeKey.app(app),
                    "profile:"+app, 1L, compileRequest.limits(), io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowCompileRequest.Mode.PUBLISH));
            var ref = new FileParseFlowRunRef(new FileParseFlowScope(7L, app),
                    runs.freeze(admission(app, plan).owner(), plan, admission(app, plan).input(), admission(app, plan).window()).id());
            var reducer = spy(new FileParseFlowReducer());
            Runnable expire = () -> {
                long request = app == 10 ? 100 : 200, parent = app == 10 ? 900 : 910;
                switch (fence) {
                    case CURRENT -> { }
                    case OWNER -> jdbc.update("update file_parse_request set version_no=8 where source_app_id=? and id=?", app, request);
                    case JOB -> jdbc.update("update async_job set attempts=2 where source_app_id=? and job_id=?", app, parent);
                    case RECEIPT -> jdbc.update("update file_parse_stage_receipt set status='FAILED' where source_app_id=? and id=?", app, request+300);
                    case WINDOW -> {
                        jdbc.update("update file_parse_request set version_no=8 where source_app_id=? and id=?", app, request);
                        jdbc.update("update file_parse_stage_receipt set request_generation=8 where source_app_id=? and id=?", app, request+300);
                        runs.adoptWindow(ref, plan, new FileParseFlowExecutionWindow(8, parent, request+300, 2, DEADLINE, null, null, "async-job:"+parent));
                    }
                    case DEADLINE -> { }
                }
                clock.now = fence == Fence.DEADLINE ? DEADLINE : NOW.plusSeconds(2);
            };
            if (point == YieldPoint.ENTRY) expire.run();
            if (point == YieldPoint.REDUCER) doAnswer(call -> {
                var delta = call.callRealMethod(); expire.run(); return delta;
            }).when(reducer).advance(any(), any(), any());
            var expressions = spy(engine.expressions);
            if (point == YieldPoint.EVAL) doAnswer(call -> {
                var result = call.callRealMethod(); expire.run(); return result;
            }).when(expressions).evaluate(any(), any());
            var service = new FileParseFlowExecutionService(runs, runtime, run -> {
                if (point == YieldPoint.PLAN) expire.run();
                return new FileParseFlowPlanResolver.Resolved(plan, false, false);
            }, expressions, reducer, clock, (selected, current) -> { });
            if (fence == Fence.CURRENT) {
                assertThatCode(() -> assertThat(service.advanceUntil(ref, authority(app, NOW.plusSeconds(2)), NOW.plusSeconds(4)))
                        .isInstanceOf(FileParseFlowAdvanceResult.Pending.class)).doesNotThrowAnyException();
            } else {
                assertThatThrownBy(() -> service.advanceUntil(ref, authority(app, NOW.plusSeconds(2)), NOW.plusSeconds(4)))
                        .hasMessage("FLOW_COORDINATOR_STALE");
            }
            assertThat(jdbc.queryForObject("select count(*) from async_job where job_id>20000", Integer.class)).isZero();
            assertThat(jdbc.queryForObject("select count(*) from file_parse_flow_attempt", Integer.class)).isZero();
        }
    }

    @ParameterizedTest @ValueSource(longs = {10, 20})
    void anExpiredChildAuthorityCannotEnterTheCoordinatorYieldPath(long app) {
        try (var engine = new FileParseToolFlowTestRuntime()) {
            var clock = new MutableClock(); var runtime = runtime(clock);
            var plan = FileParseFlowRuntimePostgresTest.compile(engine, node("inspect", "inspect", "{}"));
            var service = service(engine, runtime, plan, clock); var ref = service.open(admission(app, plan));
            clock.now = NOW.plusSeconds(2);
            var child = new FlowExecutionAuthority(7, 1, app == 10 ? 900L : 910L, 1, DEADLINE, 901L, 1,
                    null, null, HASH, HASH, NOW.plusSeconds(2));
            assertThatThrownBy(() -> service.advanceUntil(ref, child, NOW.plusSeconds(4))).hasMessage("FLOW_COORDINATOR_STALE");
        }
    }

    private static MybatisFileParseFlowRuntimeRepository runtime(Clock clock) {
        return new MybatisFileParseFlowRuntimeRepository(support(clock), (run, node) -> {
            long id = node.id()+20000; job(id, run.owner().scope().tenantId(), run.owner().scope().sourceAppId(), "PENDING", 0);
            ((MutableClock)clock).onSchedule.run(); return id;
        }, (run, node, source) -> { throw new AssertionError("no manifest expected"); }, (run, attempt, result) -> null);
    }
    private static FileParseFlowPersistenceSupport support(Clock clock) {
        return new FileParseFlowPersistenceSupport(jdbc, tx, JSON, IDS::incrementAndGet, clock,
                store.runs, store.nodes, store.attempts, store.decisions, store.items, store.dependencies);
    }
    private static FileParseFlowExecutionService service(FileParseToolFlowTestRuntime engine, MybatisFileParseFlowRuntimeRepository runtime,
            io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowPlan plan, Clock clock) {
        return new FileParseFlowExecutionService(runs, runtime, run -> new FileParseFlowPlanResolver.Resolved(plan, false, false),
                engine.expressions, new FileParseFlowReducer(), clock, (run, authority) -> { });
    }
    private static FileParseFlowAdmission admission(long app, io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowPlan plan) {
        long request = app == 10 ? 100 : 200, parent = app == 10 ? 900 : 910, profile = app == 10 ? 500 : 600;
        var owner = new FileParseFlowOwner.StageOwner(new FileParseFlowScope(7L, app), request, FileParseStageCode.EXTRACT);
        var input = new FileParseFlowInputSnapshot(new FileParseFlowRuntimeRecords.DefinitionReference(
                FileParseFlowRuntimeRecords.DefinitionKind.PUBLISHED_PROFILE, profile, null, null),
                new FileParseFlowRuntimeRecords.Payload(JSON.readTree("{}"), 262144));
        return new FileParseFlowAdmission(owner, plan, input, new FileParseFlowExecutionWindow(7, parent, request+300, 1,
                DEADLINE, null, null, "async-job:"+parent));
    }
    private static FlowExecutionAuthority authority(long app, Instant until) {
        long parent = app == 10 ? 900 : 910;
        return new FlowExecutionAuthority(7, 1, parent, 1, DEADLINE, parent, 1, null, null, HASH, HASH, until);
    }
    static final class MutableClock extends Clock {
        volatile Instant now = NOW;
        Runnable onSchedule = () -> { };
        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return this; }
        @Override public Instant instant() { return now; }
    }
}
