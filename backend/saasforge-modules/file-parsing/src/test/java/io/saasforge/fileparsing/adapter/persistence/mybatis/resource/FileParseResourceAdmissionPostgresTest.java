package io.saasforge.fileparsing.adapter.persistence.mybatis.resource;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.fileparsing.application.request.FileParseRequestSubmissionService;
import io.saasforge.fileparsing.application.scheduling.FileParseExecutionDeadline;
import io.saasforge.fileparsing.application.scheduling.FileParseResourcePolicy;
import io.saasforge.security.ExecutionScope;
import io.saasforge.fileparsing.application.scheduling.FileParseResourceContext;
import io.saasforge.fileparsing.application.scheduling.FileParseResourceWait;
import io.saasforge.testsupport.PlatformSchemaFixture;
import org.apache.ibatis.datasource.unpooled.UnpooledDataSource;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.CyclicBarrier;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Testcontainers(disabledWithoutDocker = true)
class FileParseResourceAdmissionPostgresTest {
    @Container static final PostgreSQLContainer DATABASE = new PostgreSQLContainer("postgres:18-alpine");
    static final Instant NOW = Instant.parse("2026-10-27T13:00:00Z");
    static UnpooledDataSource source;
    static JdbcTemplate jdbc;
    @BeforeAll static void initialize() throws Exception {
        source = new UnpooledDataSource("org.postgresql.Driver", DATABASE.getJdbcUrl(), DATABASE.getUsername(), DATABASE.getPassword());
        PlatformSchemaFixture.initialize(source);
        jdbc = new JdbcTemplate(source);
    }
    @BeforeEach void reset() {
        jdbc.execute("truncate file_parse_resource_lease, file_parse_resource_pool_state");
    }

    @Test void ownedNativeInspectionClearsOnlyTheExactScopedOriginalDeadline() {
        var context=new FileParseResourceContext(7L,10L,100L,200L,"inspect:original");var admission=instance(NOW);
        var plan=new io.saasforge.fileparsing.core.toolflow.nativecall.NativeCallPlan("PREPROCESS_UNIT","pdfbox.inspect","1","a".repeat(64),"b".repeat(64),"preprocess",1,NOW.plusSeconds(1));
        var ref=new io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords.NativeReference(plan.nativeKind(),501L,
                io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords.NativeUse.DISPATCH,plan.slot(),plan.targetBindingDigest());
        var permit=admission.tryAcquire(context,policy(false,Set.of(),2,2,20),plan.deadline());admission.markNativeDispatched(permit,ref);
        var outcome=new io.saasforge.fileparsing.core.toolflow.nativecall.NativeCallOutcome.KnownReturned(ref,new tools.jackson.databind.json.JsonMapper().readTree("{}"));
        var restarted=instance(NOW.plusSeconds(40));
        assertThat(restarted.confirmOwnedNativeOutcome(7L,20L,FileParseResourceContext.OwnerType.REQUEST,100L,plan,outcome)).isZero();
        var changed=new io.saasforge.fileparsing.core.toolflow.nativecall.NativeCallPlan(plan.nativeKind(),plan.targetCode(),plan.targetVersion(),plan.targetBindingDigest(),plan.inputDigest(),plan.purpose(),plan.ordinal(),NOW.plusSeconds(2));
        assertThat(restarted.confirmOwnedNativeOutcome(7L,10L,FileParseResourceContext.OwnerType.REQUEST,100L,changed,outcome)).isZero();
        assertThat(restarted.hasUnknownCalls(7L,10L,100L)).isTrue();
        assertThat(restarted.confirmOwnedNativeOutcome(7L,10L,FileParseResourceContext.OwnerType.REQUEST,100L,plan,outcome)).isEqualTo(1);
        assertThat(restarted.hasUnknownCalls(7L,10L,100L)).isFalse();
    }

    @Test void nativeUncertaintyOutlivesQuotaAndLateKnownConfirmationDoesNotExtendItsDeadline() {
        var context=new FileParseResourceContext(7L,10L,100L,200L,"node:1:attempt:1:ai");
        var admission=instance(NOW);
        var permit=admission.tryAcquire(context,policy(false,Set.of(),2,2,20),NOW.plusSeconds(1));
        var ref=new io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords.NativeReference("AI_INVOCATION",501L,
                io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords.NativeUse.DISPATCH,"extract:1","a".repeat(64));
        admission.markNativeDispatched(permit,ref);
        assertThat(admission.release(permit,true)).isFalse();
        var restarted=instance(NOW.plusSeconds(40));
        assertThatThrownBy(() -> restarted.tryAcquire(context,policy(false,Set.of(),2,2,20),NOW.plusSeconds(60)))
                .hasMessage("FILE_PARSE_NATIVE_OUTCOME_UNKNOWN");
        var outcome=new io.saasforge.fileparsing.core.toolflow.nativecall.NativeCallOutcome.KnownReturned(ref,new tools.jackson.databind.json.JsonMapper().readTree("{}"));
        var wrong=new io.saasforge.fileparsing.application.scheduling.FileParseResourcePermit(permit.leaseId(),permit.poolId(),context,"wrong-token",permit.deadline(),permit.leaseUntil());
        assertThat(restarted.confirmNativeOutcome(wrong,outcome)).isFalse();
        assertThat(restarted.hasUnknownCalls(7L,10L,100L)).isTrue();
        assertThat(restarted.confirmNativeOutcome(permit,outcome)).isTrue();
        assertThat(restarted.hasUnknownCalls(7L,10L,100L)).isFalse();
        assertThat(jdbc.queryForObject("select deadline from file_parse_resource_lease where id=?",java.sql.Timestamp.class,permit.leaseId()).toInstant()).isEqualTo(permit.deadline());
    }

    @Test void unknownOcrOutcomeCannotRedispatchAfterQuotaExpiryOrRestart() {
        var requests = org.mockito.Mockito.mock(io.saasforge.fileparsing.port.FileParseRequestRepository.class);
        var request = org.mockito.Mockito.mock(io.saasforge.fileparsing.port.FileParseRequestSnapshot.class);
        org.mockito.Mockito.when(requests.findSnapshotById(7L, 10L, 100L)).thenReturn(java.util.Optional.of(request));
        org.mockito.Mockito.when(request.status()).thenReturn(io.saasforge.fileparsing.core.request.FileParseRequestStatus.PROCESSING);
        org.mockito.Mockito.when(request.createdAt()).thenReturn(NOW);
        org.mockito.Mockito.when(request.asyncJobId()).thenReturn(200L);
        var effects = new java.util.concurrent.atomic.AtomicInteger();
        try (var calls = calls(requests, NOW)) {
            assertThatThrownBy(() -> calls.execute(7L, 10L, 100L, "ocr:unknown", "ocr", "actual", "default",
                    Duration.ofMillis(200), () -> {
                        effects.incrementAndGet();
                        try { new java.util.concurrent.CountDownLatch(1).await(); }
                        catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); }
                        return "response lost after remote acceptance";
                    })).isInstanceOf(io.saasforge.fileparsing.core.stage.FileParseStageExecutionException.class)
                    .hasMessage("FILE_PARSE_RESOURCE_CALL_TIMEOUT");
        }
        assertThat(effects).hasValue(1);
        try (var restarted = calls(requests, NOW.plusSeconds(31))) {
            assertThatThrownBy(() -> restarted.execute(7L, 10L, 100L, "ocr:unknown", "ocr", "actual", "default",
                    Duration.ofSeconds(1), () -> { effects.incrementAndGet(); return "duplicate"; }))
                    .isInstanceOf(io.saasforge.fileparsing.core.stage.FileParseStageExecutionException.class)
                    .hasMessage("FILE_PARSE_OCR_OUTCOME_UNKNOWN")
                    .satisfies(failure -> assertThat(((io.saasforge.fileparsing.core.stage.FileParseStageExecutionException) failure).retryable()).isFalse());
        }
        assertThat(effects).hasValue(1);
    }

    private static io.saasforge.fileparsing.application.scheduling.FileParseResourceCalls calls(
            io.saasforge.fileparsing.port.FileParseRequestRepository requests, Instant now) {
        var request = requests.findSnapshotById(7L, 10L, 100L).orElseThrow();
        org.mockito.Mockito.when(request.tenantId()).thenReturn(7L);
        org.mockito.Mockito.when(request.sourceAppId()).thenReturn(10L);
        org.mockito.Mockito.when(request.requestId()).thenReturn(100L);
        org.mockito.Mockito.when(request.bizType()).thenReturn("test");
        org.mockito.Mockito.when(request.bizId()).thenReturn("100");
        var jobs = org.mockito.Mockito.mock(AsyncJobRepository.class);
        var job = org.mockito.Mockito.mock(AsyncJob.class);
        org.mockito.Mockito.when(job.executionScope()).thenReturn(ExecutionScope.APP);
        org.mockito.Mockito.when(job.tenantId()).thenReturn(7L);
        org.mockito.Mockito.when(job.sourceAppId()).thenReturn(10L);
        org.mockito.Mockito.when(job.jobId()).thenReturn(200L);
        org.mockito.Mockito.when(job.jobType()).thenReturn(FileParseRequestSubmissionService.JOB_TYPE);
        org.mockito.Mockito.when(job.bizType()).thenReturn("test");
        org.mockito.Mockito.when(job.bizId()).thenReturn("100");
        org.mockito.Mockito.when(job.payload()).thenReturn(java.util.Map.of("requestId", "100"));
        org.mockito.Mockito.when(job.timeoutAt()).thenReturn(NOW.plusSeconds(900));
        org.mockito.Mockito.when(job.attempts()).thenReturn(1);
        org.mockito.Mockito.when(jobs.findById(7L, 10L, 200L)).thenReturn(java.util.Optional.of(job));
        var deadline = new FileParseExecutionDeadline(jobs);
        return new io.saasforge.fileparsing.application.scheduling.FileParseResourceCalls(instance(now), requests,
                new io.saasforge.fileparsing.config.FileParsingProperties(), Clock.fixed(now, ZoneOffset.UTC), List.of())
                .withExecutionDeadline(deadline);
    }

    @Test void unknownOutcomeSurvivesExpiryAndIsIsolatedByAppTenantAndRequest() {
        var admission = instance(NOW);
        var context = new FileParseResourceContext(7L, 10L, 100L, 200L, "ocr:scope");
        var permit = admission.tryAcquire(context, policy(false, Set.of(), 2, 2, 20), NOW.plusSeconds(1));
        admission.markOcrDispatched(permit);
        assertThat(admission.hasUnknownCalls(7L, 10L, 100L)).isTrue();
        assertThat(admission.hasUnknownCalls(7L, 20L, 100L)).isFalse();
        assertThat(admission.hasUnknownCalls(8L, 10L, 100L)).isFalse();
        assertThat(admission.hasUnknownCalls(7L, 10L, 101L)).isFalse();
        assertThatThrownBy(() -> instance(NOW.plusSeconds(20)).tryAcquire(context,
                policy(false, Set.of(), 2, 2, 20), NOW.plusSeconds(30)))
                .hasMessage("FILE_PARSE_OCR_OUTCOME_UNKNOWN");
        assertThat(instance(NOW.plusSeconds(20)).hasUnknownCalls(7L, 10L, 100L)).isTrue();
    }

    @Test void onlyKnownTokenBoundCompletionClearsUnknownOutcome() {
        var admission = instance(NOW);
        var context = new FileParseResourceContext(7L, 10L, 100L, 200L, "ocr:known");
        var policy = policy(false, Set.of(), 2, 2, 20);
        var permit = admission.tryAcquire(context, policy, NOW.plusSeconds(10));
        admission.markOcrDispatched(permit);
        assertThat(admission.release(permit, false)).isFalse();
        assertThat(admission.hasUnknownCalls(7L, 10L, 100L)).isTrue();
        var wrongToken = new io.saasforge.fileparsing.application.scheduling.FileParseResourcePermit(
                permit.leaseId(), permit.poolId(), context, "wrong-token", permit.deadline(), permit.leaseUntil());
        assertThat(admission.release(wrongToken, true)).isFalse();
        assertThat(admission.hasUnknownCalls(7L, 10L, 100L)).isTrue();
        assertThat(admission.release(permit, true)).isTrue();
        assertThat(admission.hasUnknownCalls(7L, 10L, 100L)).isFalse();
        assertThat(admission.tryAcquire(context, policy, NOW.plusSeconds(10))).isNotNull();
    }

    @Test void knownOcrFailureCanRetryAndEveryDispatchIsMarkedBeforeProviderExecution() {
        jdbc.update("""
                insert into async_job(job_id,tenant_id,source_app_id,execution_scope,requested_by_type,job_type,
                    biz_type,biz_id,trigger_mode,status,payload,max_attempts,attempts,progress_percent,next_run_at,started_at,created_at,updated_at)
                values (200,7,10,'APP','SYSTEM','file-parsing.pipeline','test','100','MANUAL','RUNNING',
                    '{"requestId":"100"}'::jsonb,2,1,0,now(),now(),now(),now())
                """);
        var requests = org.mockito.Mockito.mock(io.saasforge.fileparsing.port.FileParseRequestRepository.class);
        var request = org.mockito.Mockito.mock(io.saasforge.fileparsing.port.FileParseRequestSnapshot.class);
        org.mockito.Mockito.when(requests.findSnapshotById(7L, 10L, 100L)).thenReturn(java.util.Optional.of(request));
        org.mockito.Mockito.when(request.status()).thenReturn(io.saasforge.fileparsing.core.request.FileParseRequestStatus.PROCESSING);
        org.mockito.Mockito.when(request.createdAt()).thenReturn(NOW);
        org.mockito.Mockito.when(request.asyncJobId()).thenReturn(200L);
        var admission = instance(NOW);
        var effects = new java.util.concurrent.atomic.AtomicInteger();
        try (var calls = calls(requests, NOW)) {
            assertThatThrownBy(() -> calls.execute(7L, 10L, 100L, "ocr:returned-failure", "ocr", "actual", "default",
                    Duration.ofSeconds(1), () -> {
                        assertThat(admission.hasUnknownCalls(7L, 10L, 100L)).isTrue();
                        effects.incrementAndGet();
                        throw new io.saasforge.ocr.application.OcrCapabilityException("OCR_PROVIDER_UNAVAILABLE", "known response", true, true);
                    })).hasMessage("known response");
            assertThat(admission.hasUnknownCalls(7L, 10L, 100L)).isFalse();
            assertThat(jdbc.queryForObject("select ocr_retry_attempt from file_parse_resource_lease where call_identity='ocr:returned-failure'",
                    Integer.class)).isEqualTo(1);
        }
        try (var restarted = calls(requests, NOW.plusSeconds(2))) {
            assertThat(restarted.execute(7L, 10L, 100L, "ocr:returned-failure", "ocr", "actual", "default", Duration.ofSeconds(1), () -> {
                assertThat(admission.hasUnknownCalls(7L, 10L, 100L)).isTrue();
                effects.incrementAndGet();
                return "confirmed result";
            })).isEqualTo("confirmed result");
        }
        assertThat(effects).hasValue(2);
        assertThat(admission.hasUnknownCalls(7L, 10L, 100L)).isFalse();
    }
    @Test void twoInstancesNeverExceedSharedConcurrencyOrTenantShareAndRateIsNotRefunded() throws Exception {
        var first = instance(NOW); var second = instance(NOW);
        var policy = policy(false, Set.of(), 1, 1, 2);
        var barrier = new CyclicBarrier(2);
        try (var workers = Executors.newFixedThreadPool(2)) {
            var results = workers.invokeAll(List.of(
                () -> { barrier.await(); return acquire(first, context(10, 1, "one"), policy); },
                () -> { barrier.await(); return acquire(second, context(10, 2, "two"), policy); }));
            assertThat(results.stream().map(f -> { try { return f.get(); } catch (Exception e) { throw new RuntimeException(e); } }).filter(Boolean.TRUE::equals)).hasSize(1);
        }
        assertThat(jdbc.queryForObject("select count(*) from file_parse_resource_lease where state='ACTIVE'", Integer.class)).isOne();
        var active = jdbc.queryForMap("select * from file_parse_resource_lease");
        jdbc.update("update file_parse_resource_lease set state='RELEASED' where id=?", active.get("id"));
        var permit = second.tryAcquire(context(10, 1, "three"), policy, NOW.plusSeconds(30));
        second.release(permit, true);
        assertThatThrownBy(() -> first.tryAcquire(context(10, 2, "four"), policy, NOW.plusSeconds(30)))
                .isInstanceOf(FileParseResourceWait.class);
    }
    @Test void independentInstancesSerializeRateEvenWhenConcurrencyIsAvailable() throws Exception {
        var policy = policy(false, Set.of(), 4, 2, 1);
        var barrier = new CyclicBarrier(2);
        try (var workers = Executors.newFixedThreadPool(2)) {
            var results = workers.invokeAll(List.of(
                    () -> { barrier.await(); return acquire(instance(NOW), context(10, 1, "rate-one"), policy); },
                    () -> { barrier.await(); return acquire(instance(NOW), context(10, 2, "rate-two"), policy); }));
            assertThat(results.stream().map(f -> { try { return f.get(); } catch (Exception e) { throw new RuntimeException(e); } }).filter(Boolean.TRUE::equals)).hasSize(1);
        }
        assertThat(jdbc.queryForObject("select window_admissions from file_parse_resource_pool_state", Integer.class)).isOne();
        var permit = instance(NOW.plusSeconds(61)).tryAcquireApp(context(10, 2, "next-window"), policy, NOW.plusSeconds(80));
        assertThat(permit).isNotNull();
        assertThatThrownBy(() -> instance(NOW).tryAcquireGlobal(context(10, 1, "wrong-scope"), policy, NOW.plusSeconds(10)))
                .isInstanceOf(IllegalArgumentException.class);
    }
    @Test void appPoolsAreSeparateGlobalPoolRequiresExplicitAuthorizationAndTenantShareIsIndependent() {
        var admission = instance(NOW);
        var app = policy(false, Set.of(), 2, 1, 20);
        admission.tryAcquire(context(10, 1, "one"), app, NOW.plusSeconds(30));
        assertThatThrownBy(() -> admission.tryAcquire(context(10, 1, "two"), app, NOW.plusSeconds(30)))
                .isInstanceOf(FileParseResourceWait.class);
        admission.tryAcquire(context(10, 2, "three"), app, NOW.plusSeconds(30));
        admission.tryAcquire(context(20, 1, "four"), app, NOW.plusSeconds(30));
        var global = policy(true, Set.of(10L, 20L), 1, 1, 20);
        admission.tryAcquire(context(10, 1, "global-one"), global, NOW.plusSeconds(30));
        assertThatThrownBy(() -> admission.tryAcquire(context(20, 2, "global-two"), global, NOW.plusSeconds(30)))
                .isInstanceOf(FileParseResourceWait.class);
        assertThatThrownBy(() -> admission.tryAcquire(context(30, 1, "forbidden"), global, NOW.plusSeconds(30)))
                .isInstanceOf(SecurityException.class);
    }
    @Test void timeoutKeepsOccupancyThroughDeadlineAndGraceAndLateReleaseCannotReleaseRenewal() {
        var policy = policy(false, Set.of(), 1, 1, 20);
        var original = instance(NOW).tryAcquire(context(10, 1, "same-call"), policy, NOW.plusSeconds(30));
        instance(NOW.plusSeconds(1)).release(original, false);
        assertThatThrownBy(() -> instance(NOW.plusSeconds(31)).tryAcquire(context(10, 2, "other"), policy, NOW.plusSeconds(40)))
                .isInstanceOf(FileParseResourceWait.class);
        var renewed = instance(NOW.plusSeconds(41)).tryAcquire(context(10, 1, "same-call"), policy, NOW.plusSeconds(60));
        assertThat(instance(NOW.plusSeconds(42)).release(original, true)).isFalse();
        assertThat(instance(NOW.plusSeconds(42)).release(renewed, true)).isTrue();
    }
    @Test void debugRunAndRequestWithSameNumericIdHaveIndependentStableCallsInSameQuotaPool() {
        var admission = instance(NOW);
        var policy = policy(false, Set.of(), 3, 3, 20);
        var debug = new io.saasforge.fileparsing.application.debug.FileParseDebugExecution(
                new io.saasforge.fileparsing.core.debug.FileParseDebugRecords.Scope(1L, 10L), 100L, 101L, 200L, 0, 1, "token", 1);
        var request = admission.tryAcquire(context(10, 1, "case:101:ocr"), policy, NOW.plusSeconds(30));
        var run = admission.tryAcquire(debug.resourceContext("ocr"), policy, NOW.plusSeconds(30));
        assertThat(run.leaseId()).isNotEqualTo(request.leaseId());
        assertThat(jdbc.queryForObject("select request_id from file_parse_resource_lease where id=?", Long.class, run.leaseId())).isNull();
        assertThat(jdbc.queryForObject("select owner_type from file_parse_resource_lease where id=?", String.class, run.leaseId())).isEqualTo("DEBUG_RUN");
        assertThatThrownBy(() -> admission.tryAcquire(debug.resourceContext("ocr"), policy, NOW.plusSeconds(30)))
                .isInstanceOf(FileParseResourceWait.class);
        assertThat(admission.release(run, true)).isTrue();
        assertThat(jdbc.queryForObject("select state from file_parse_resource_lease where id=?", String.class, request.leaseId())).isEqualTo("ACTIVE");
    }

    @Test void usedIdlePoolAcceptsControlledNewPolicyWithoutResettingRate() {
        var admission=instance(NOW);
        var old=policy(false,Set.of(),1,1,2);
        var first=admission.tryAcquireApp(context(10,1,"old"),old,NOW.plusSeconds(30));
        admission.release(first,true);
        var changed=new FileParseResourcePolicy(false,Set.of(),old.resourceKey(),2,2,2,Duration.ofMinutes(1),old.releaseGrace(),2);
        var next=admission.tryAcquireApp(context(10,1,"new"),changed,NOW.plusSeconds(30));
        assertThat(next.poolId()).isEqualTo(first.poolId());
        assertThat(jdbc.queryForObject("select window_admissions from file_parse_resource_pool_state",Integer.class)).isEqualTo(2);
        assertThatThrownBy(() -> admission.tryAcquireApp(context(10,2,"rate"),changed,NOW.plusSeconds(30))).isInstanceOf(FileParseResourceWait.class);
    }

    @Test void activeUnknownBlocksGenerationAndOldNodesCannotDowngradeAfterIdleChange() {
        var admission=instance(NOW);
        var old=policy(false,Set.of(),1,1,10);
        var unknown=admission.tryAcquireApp(context(10,1,"unknown"),old,NOW.plusSeconds(30));
        assertThat(admission.release(unknown,false)).isFalse();
        var next=new FileParseResourcePolicy(false,Set.of(),old.resourceKey(),2,2,10,Duration.ofSeconds(1),old.releaseGrace(),2);
        assertThatThrownBy(() -> admission.tryAcquireApp(context(10,2,"new"),next,NOW.plusSeconds(30))).isInstanceOf(FileParseResourceWait.class);
        assertThat(jdbc.queryForObject("select policy_generation from file_parse_resource_pool_state",Long.class)).isEqualTo(1L);
        var later=instance(NOW.plusSeconds(41));
        var changed=later.tryAcquireApp(context(10,2,"new"),next,NOW.plusSeconds(50));
        assertThat(changed.poolId()).isEqualTo(unknown.poolId());
        assertThat(jdbc.queryForObject("select window_admissions from file_parse_resource_pool_state",Integer.class)).isEqualTo(2);
        assertThat(jdbc.queryForObject("select window_ends_at from file_parse_resource_pool_state",java.sql.Timestamp.class).toInstant()).isEqualTo(NOW.plusSeconds(60));
        assertThatThrownBy(() -> later.tryAcquireApp(context(10,1,"stale"),old,NOW.plusSeconds(50))).hasMessage("FILE_PARSE_RESOURCE_POLICY_STALE");
        assertThat(jdbc.queryForObject("select count(*) from file_parse_resource_pool_state",Integer.class)).isOne();
    }
    @Test void globalAllowlistUpdateNeedsNewGenerationAndDoesNotGrantRemovedApp() {
        var admission=instance(NOW);
        var old=policy(true,Set.of(10L,20L),1,1,10);
        var first=admission.tryAcquireGlobal(context(10,1,"old"),old,NOW.plusSeconds(30)); admission.release(first,true);
        var next=new FileParseResourcePolicy(true,Set.of(20L),old.resourceKey(),2,2,10,old.window(),old.releaseGrace(),2);
        assertThatThrownBy(() -> admission.tryAcquireGlobal(context(10,1,"removed"),next,NOW.plusSeconds(30))).isInstanceOf(SecurityException.class);
        admission.tryAcquireGlobal(context(20,1,"allowed"),next,NOW.plusSeconds(30));
        assertThatThrownBy(() -> admission.tryAcquireGlobal(context(10,1,"stale"),old,NOW.plusSeconds(30))).hasMessage("FILE_PARSE_RESOURCE_POLICY_STALE");
    }

    @Test void sameGenerationDriftIsRejectedAndRateWaitStillCommitsNewGenerationFence() {
        var admission=instance(NOW);
        var original=policy(false,Set.of(),1,1,2);
        var first=admission.tryAcquireApp(context(10,1,"first"),original,NOW.plusSeconds(30));
        admission.release(first,true);
        var drift=policy(false,Set.of(),2,2,1);
        assertThatThrownBy(() -> admission.tryAcquireApp(context(10,1,"drift"),drift,NOW.plusSeconds(30))).hasMessage("FILE_PARSE_RESOURCE_POLICY_CHANGED");
        var next=new FileParseResourcePolicy(false,Set.of(),original.resourceKey(),2,2,1,original.window(),original.releaseGrace(),2);
        assertThatThrownBy(() -> admission.tryAcquireApp(context(10,1,"next"),next,NOW.plusSeconds(30))).isInstanceOf(FileParseResourceWait.class);
        assertThat(jdbc.queryForObject("select policy_generation from file_parse_resource_pool_state",Long.class)).isEqualTo(2L);
        assertThat(jdbc.queryForObject("select window_admissions from file_parse_resource_pool_state",Integer.class)).isOne();
        assertThatThrownBy(() -> admission.tryAcquireApp(context(10,1,"stale"),original,NOW.plusSeconds(30))).hasMessage("FILE_PARSE_RESOURCE_POLICY_STALE");
        assertThat(instance(NOW.plusSeconds(61)).tryAcquireApp(context(10,1,"later"),next,NOW.plusSeconds(80))).isNotNull();
    }

    private static boolean acquire(PostgresFileParseResourceAdmission instance, FileParseResourceContext context, FileParseResourcePolicy policy) {
        try { instance.tryAcquire(context, policy, NOW.plusSeconds(30)); return true; }
        catch (FileParseResourceWait wait) { return false; }
    }
    private static PostgresFileParseResourceAdmission instance(Instant now) {
        return new PostgresFileParseResourceAdmission(new JdbcTemplate(source),
                new TransactionTemplate(new DataSourceTransactionManager(source)), Clock.fixed(now, ZoneOffset.UTC));
    }
    private static FileParseResourceContext context(long app, long tenant, String call) {
        return new FileParseResourceContext(tenant, app, 100L, 200L, call);
    }
    private static FileParseResourcePolicy policy(boolean global, Set<Long> apps, int concurrency, int tenant, int rate) {
        return new FileParseResourcePolicy(global, apps, "ocr:provider:profile:credential-resource", concurrency, tenant, rate,
                Duration.ofMinutes(1), Duration.ofSeconds(10));
    }
}
