package io.saasforge.app.retention;

import io.saasforge.app.credential.upgrade.HttpProviderAdoptionFixture;
import io.saasforge.retention.adapter.metrics.DataRetentionMetrics;
import io.saasforge.retention.application.CreateRetentionHoldCommand;
import io.saasforge.retention.application.DataRetentionProperties;
import io.saasforge.retention.application.RetentionCleanupCoordinator;
import io.saasforge.retention.application.RetentionExecutionLock;
import io.saasforge.retention.application.RetentionHoldService;
import io.saasforge.retention.application.RetentionPolicyRegistry;
import io.saasforge.retention.application.RetentionScanProgressStore;
import io.saasforge.retention.core.RetentionAction;
import io.saasforge.retention.core.RetentionCandidate;
import io.saasforge.retention.core.RetentionCandidateBatch;
import io.saasforge.retention.core.RetentionCleanupContext;
import io.saasforge.retention.core.RetentionCursor;
import io.saasforge.retention.core.RetentionMutationResult;
import io.saasforge.retention.core.RetentionPolicyView;
import io.saasforge.retention.core.RetentionResourceScope;
import io.saasforge.retention.core.RetentionRunRequest;
import io.saasforge.retention.core.RetentionTenantPage;
import io.saasforge.retention.port.RetentionCleanupContributor;
import io.saasforge.retention.port.RetentionHoldLookup;
import io.saasforge.security.AppContext;
import io.saasforge.security.ExecutionScope;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import io.saasforge.testsupport.PlatformSchemaFixture;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.flyway.autoconfigure.FlywayMigrationStrategy;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The database is a disposable Testcontainers database; no existing business records are cleaned. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE, properties = {
        "saasforge.ai.enabled=true", "saasforge.ai.provider=test-gateway", "saasforge.ai.protocol=openai-compatible",
        "saasforge.ai.openai-compatible.base-url=" + ResourceRetentionProgressPostgresTest.AI_BASE_URL,
        "saasforge.ai.openai-compatible.provider-id=" + HttpProviderAdoptionFixture.AI_ID,
        "saasforge.redis.enabled=false", "saasforge.messaging.enabled=false"
})
@Import(ResourceRetentionProgressPostgresTest.AiRegistration.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@Testcontainers
class ResourceRetentionProgressPostgresTest {
    static final String AI_BASE_URL = "http://127.0.0.1:9/v1";
    @Container static final PostgreSQLContainer DATABASE = new PostgreSQLContainer("postgres:16-alpine");
    private static final Instant NOW = Instant.now();
    @Autowired JdbcTemplate jdbc;
    @Autowired io.saasforge.asynctask.port.AsyncJobRepository jobs;
    @Autowired RetentionExecutionLock lock;
    @Autowired RetentionScanProgressStore progress;
    @Autowired RetentionHoldLookup holdLookup;
    @Autowired RetentionHoldService holds;
    @Autowired PlatformTransactionManager transactions;
    @Autowired List<io.saasforge.asynctask.port.AsyncJobHook> applicationHooks;
    private boolean failMutation;
    private final java.util.List<Instant> observedSnapshotTimes = new java.util.ArrayList<>();

    @DynamicPropertySource static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", DATABASE::getJdbcUrl);
        registry.add("spring.datasource.username", DATABASE::getUsername);
        registry.add("spring.datasource.password", DATABASE::getPassword);
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class AiRegistration {
        @Bean
        FlywayMigrationStrategy prepareProvider() {
            return flyway -> HttpProviderAdoptionFixture.migrate(flyway, Map.of(
                    "AI_ENABLED", "true", "AI_PROVIDER", "test-gateway", "AI_OPENAI_COMPATIBLE_BASE_URL", AI_BASE_URL,
                    "AI_OPENAI_COMPATIBLE_API_KEY", "synthetic-retention-fixture"));
        }
    }

    @BeforeEach void setup() throws Exception {
        PlatformSchemaFixture.seedScope(jdbc.getDataSource(), 1L, 2L);
        PlatformSchemaFixture.seedScope(jdbc.getDataSource(), 2L, 2L);
        jdbc.execute("create table if not exists retention_engine_probe(id bigint primary key, tenant_id bigint, source_app_id bigint)");
        jdbc.execute("truncate retention_engine_probe, data_retention_hold");
        jdbc.update("delete from async_job where job_type = ?", io.saasforge.retention.adapter.asynctask.DataRetentionAsyncJobHandler.JOB_TYPE);
        failMutation = false;
        observedSnapshotTimes.clear();
        for (long tenant : new long[]{1, 2}) {
            for (long app : new long[]{1, 2}) {
                for (long suffix : new long[]{1, 2, 3}) {
                    jdbc.update("insert into retention_engine_probe values(?,?,?)", tenant * 100 + app * 10 + suffix, tenant, app);
                }
            }
        }
    }

    @Test void realWorkerReschedulesSameDurableJobAndRestartsFromPersistedStepWithoutANewTable() {
        assertThat(jdbc.queryForObject("select to_regclass('data_retention_scan_progress')::text", String.class)).isNull();
        var own = holds.create(actor(1L), new CreateRetentionHoldCommand(1L, 1L, "messaging-outbox", 111L, "held prefix", null));
        holds.create(actor(2L), new CreateRetentionHoldCommand(2L, 1L, "messaging-outbox", 112L, "other App", null));
        holds.create(actor(1L), new CreateRetentionHoldCommand(1L, 2L, "messaging-outbox", 112L, "other tenant", null));
        createJob(991L, ExecutionScope.APP, 1L, false, false);
        assertThat(worker(1).runById(991L)).isTrue();
        var first = jobs.findById(991L).orElseThrow();
        assertThat(first.status()).isEqualTo(io.saasforge.asynctask.core.AsyncJobStatus.PENDING);
        assertThat(first.steps()).hasSize(1);
        assertThat(first.steps().getFirst().resultPayload()).containsEntry("cursorResourceId", "111");
        assertThat(first.retryAttempts()).isZero();
        // Rebuild handler and coordinator for every worker turn; only PostgreSQL carries the scan position.
        for (int turn = 0; turn < 10 && jobs.findById(991L).orElseThrow().status()
                == io.saasforge.asynctask.core.AsyncJobStatus.PENDING; turn++) {
            assertThat(worker(1).runById(991L)).isTrue();
            assertThat(jobs.findById(991L).orElseThrow().retryAttempts()).isZero();
        }
        var completed = jobs.findById(991L).orElseThrow();
        assertThat(completed.status()).isEqualTo(io.saasforge.asynctask.core.AsyncJobStatus.SUCCEEDED);
        assertThat(completed.attempts()).isGreaterThan(3);
        assertThat(completed.steps()).hasSize(1);
        assertThat(completed.steps().getFirst().status()).isEqualTo(io.saasforge.asynctask.core.AsyncJobStepStatus.SUCCEEDED);
        assertThat(completed.resultPayload().get("candidateCount").toString()).isEqualTo("6");
        assertThat(completed.resultPayload().get("deletedCount").toString()).isEqualTo("5");
        assertThat(completed.steps().getFirst().resultPayload()).containsEntry("runNow", NOW.toString());
        assertThat(jdbc.queryForList("select id from retention_engine_probe where source_app_id=1", Long.class)).containsExactly(111L);
        assertThat(jdbc.queryForObject("select count(*) from retention_engine_probe where source_app_id=2", Long.class)).isEqualTo(6);
        holds.release(actor(1L), own.id());
        createJob(992L, ExecutionScope.APP, 1L, false, false);
        assertThat(worker(10).runById(992L)).isTrue();
        assertThat(jdbc.queryForObject("select count(*) from retention_engine_probe where source_app_id=1", Long.class)).isZero();
    }

    @Test void simulationUsesItsOwnJobAndNeverAltersRealCheckpoint() {
        holds.create(actor(1L), new CreateRetentionHoldCommand(1L, 1L, "messaging-outbox", 111L, "held prefix", null));
        createJob(991L, ExecutionScope.APP, 1L, false, false);
        worker(1).runById(991L);
        String checkpoint = jdbc.queryForObject("select steps_payload::text from async_job where job_id=991", String.class);
        createJob(992L, ExecutionScope.APP, 1L, true, false);
        worker(1).runById(992L);
        assertThat(jobs.findById(992L).orElseThrow().status()).isEqualTo(io.saasforge.asynctask.core.AsyncJobStatus.SUCCEEDED);
        assertThat(jobs.findById(992L).orElseThrow().steps()).isEmpty();
        assertThat(jdbc.queryForObject("select steps_payload::text from async_job where job_id=991", String.class)).isEqualTo(checkpoint);
        assertThat(jdbc.queryForObject("select count(*) from retention_engine_probe", Long.class)).isEqualTo(12);
        worker(10).runById(991L);
        assertThat(jobs.findById(991L).orElseThrow().resultPayload().get("deletedCount").toString()).isEqualTo("5");
    }

    @Test void platformFailureKeepsTheCleanupErrorThroughRealApplicationHooks() {
        failMutation = true;
        createJob(991L, ExecutionScope.PLATFORM, null, false, false);
        assertThat(applicationHooks).anyMatch(hook -> hook instanceof io.saasforge.ai.adapter.asynctask.AiInvocationAsyncJobHook);
        var worker = new io.saasforge.asynctask.core.AsyncJobWorker(jobs,
                List.of(new io.saasforge.retention.adapter.asynctask.DataRetentionAsyncJobHandler(coordinator(1))),
                Clock.fixed(NOW, ZoneOffset.UTC), Duration.ZERO,
                new io.saasforge.asynctask.core.AsyncHookDispatcher(applicationHooks));

        for (int attempt = 0; attempt < 3; attempt++) {
            assertThat(worker.runById(991L)).isTrue();
        }

        var failed = jobs.findById(991L).orElseThrow();
        assertThat(failed.status()).isEqualTo(io.saasforge.asynctask.core.AsyncJobStatus.FAILED);
        assertThat(failed.lastError()).isEqualTo("DATA_RETENTION_TARGET_FAILED");
        assertThat(failed.steps()).isEmpty();
        assertThat(jdbc.queryForObject("select count(*) from retention_engine_probe", Long.class)).isEqualTo(12);
    }

    @Test void failedMutationRollsBackRowsAndCheckpointAndWorkerRetriesSamePosition() {
        createJob(991L, ExecutionScope.APP, 1L, false, false);
        failMutation = true;
        worker(1).runById(991L);
        assertThat(jobs.findById(991L).orElseThrow().status()).isEqualTo(io.saasforge.asynctask.core.AsyncJobStatus.WAITING_RETRY);
        assertThat(jobs.findById(991L).orElseThrow().steps()).isEmpty();
        assertThat(jdbc.queryForObject("select count(*) from retention_engine_probe", Long.class)).isEqualTo(12);
        failMutation = false;
        worker(1).runById(991L);
        assertThat(jdbc.queryForObject("select count(*) from retention_engine_probe where id=111", Long.class)).isZero();
        assertThat(jobs.findById(991L).orElseThrow().steps().getFirst().resultPayload()).containsEntry("cursorResourceId", "111");
        assertThat(jobs.findById(991L).orElseThrow().status()).isEqualTo(io.saasforge.asynctask.core.AsyncJobStatus.PENDING);
        assertThat(jobs.findById(991L).orElseThrow().retryAttempts()).isZero();
    }

    @Test void expiredJobStopsWithoutAutomaticRecoveryAndRejectsStaleAttemptAfterExplicitRetry() {
        createJob(991L, ExecutionScope.APP, 1L, false, true);
        var staleAttempt = jobs.findById(991L).orElseThrow();
        assertThat(coordinator(1).run(request(false), staleAttempt).deletedCount()).isOne();
        Instant recoveredAt = NOW.plus(Duration.ofMinutes(31));
        var recovery = new io.saasforge.asynctask.core.AsyncJobWorker(jobs,
                List.of(new io.saasforge.retention.adapter.asynctask.DataRetentionAsyncJobHandler(coordinator(1))),
                Clock.fixed(recoveredAt, ZoneOffset.UTC), Duration.ZERO);
        assertThat(recovery.expireRunningJobs(10)).isOne();
        assertThat(jobs.findById(991L).orElseThrow().status()).isEqualTo(io.saasforge.asynctask.core.AsyncJobStatus.TIMEOUT);
        assertThat(jobs.claimById(991L, recoveredAt)).isEmpty();
        assertThat(jobs.findById(991L).orElseThrow().steps().getFirst().resultPayload()).containsEntry("cursorResourceId", "111");
        new io.saasforge.asynctask.core.AsyncJobControlService(jobs, Clock.fixed(recoveredAt, ZoneOffset.UTC),
                io.saasforge.asynctask.port.AsyncJobTrigger.scheduled()).retry(1L, 1L, 991L);
        var newAttempt = jobs.claimById(991L, recoveredAt).orElseThrow();
        assertThat(newAttempt.attempts()).isEqualTo(2);
        assertThat(coordinator(1).run(request(false), staleAttempt).failedTargetCount()).isOne();
        assertThat(jdbc.queryForObject("select count(*) from retention_engine_probe where id=112", Long.class)).isOne();
        assertThat(coordinator(1).run(request(false), newAttempt).deletedCount()).isEqualTo(2);
        assertThat(jdbc.queryForObject("select count(*) from retention_engine_probe where id=112", Long.class)).isZero();
        assertThat(jobs.findById(991L).orElseThrow().steps().getFirst().resultPayload()).containsEntry("cursorResourceId", "112");
    }

    @Test void resumedWorkerKeepsTheOriginalSnapshotTimeWhileReceivingANewChunkBudget() {
        createJob(991L, ExecutionScope.APP, 1L, false, false);
        worker(1).runById(991L);
        Clock later = Clock.fixed(NOW.plus(Duration.ofMinutes(5)), ZoneOffset.UTC);
        var resumed = new io.saasforge.asynctask.core.AsyncJobWorker(jobs,
                List.of(new io.saasforge.retention.adapter.asynctask.DataRetentionAsyncJobHandler(coordinator(10, later))), later, Duration.ZERO);
        assertThat(resumed.runById(991L)).isTrue();
        assertThat(jobs.findById(991L).orElseThrow().status()).isEqualTo(io.saasforge.asynctask.core.AsyncJobStatus.SUCCEEDED);
        assertThat(observedSnapshotTimes).containsOnly(NOW);
    }

    @Test void platformAndAppJobsHaveSeparateProgressAndOnlyCleanTheirTrustedResources() {
        createJob(991L, ExecutionScope.PLATFORM, null, false, false);
        worker(1).runById(991L);
        createJob(992L, ExecutionScope.APP, 2L, false, false);
        worker(10).runById(992L);
        assertThat(jobs.findById(991L).orElseThrow().steps().getFirst().resultPayload()).containsEntry("cursorResourceId", "111");
        worker(20).runById(991L);
        assertThat(jobs.findById(991L).orElseThrow().status()).isEqualTo(io.saasforge.asynctask.core.AsyncJobStatus.SUCCEEDED);
        assertThat(jobs.findById(991L).orElseThrow().sourceAppId()).isNull();
        assertThat(jdbc.queryForObject("select count(*) from retention_engine_probe", Long.class)).isZero();
        assertThatThrownBy(() -> lock.lockResource(1L, 1L, "messaging-outbox"))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("active database transaction");
    }

    @Test void waitingForAHoldLockConsumesTheChunkBudgetAndDoesNotWaitIndefinitely() throws Exception {
        createJob(991L, ExecutionScope.APP, 1L, false, true);
        var inserted = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var holding = executor.submit(() -> new TransactionTemplate(transactions).execute(status -> {
                holds.create(actor(1L), new CreateRetentionHoldCommand(1L, 1L, "messaging-outbox", 111L, "budget lock", null));
                inserted.countDown(); await(release); return null;
            }));
            assertThat(inserted.await(10, TimeUnit.SECONDS)).isTrue();
            var waiting = executor.submit(() -> coordinator(10, Clock.systemUTC(), Duration.ofMillis(100))
                    .run(request(false), ExecutionScope.APP, 1L, 991L));
            try {
                var summary = waiting.get(2, TimeUnit.SECONDS);
                assertThat(summary.truncated()).isTrue();
                assertThat(summary.failedTargetCount()).isZero();
                assertThat(jdbc.queryForObject("select count(*) from retention_engine_probe", Long.class)).isEqualTo(12);
                assertThat(jobs.findById(991L).orElseThrow().steps()).isEmpty();
            } finally { release.countDown(); }
            holding.get(10, TimeUnit.SECONDS);
        } finally { release.countDown(); }
    }

    @Test void holdCommittedAfterScanStartsIsRecheckedUnderTheSameDatabaseLock() throws Exception {
        createJob(991L, ExecutionScope.APP, 1L, false, true);
        var inserted = new CountDownLatch(1);
        var commit = new CountDownLatch(1);
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var holding = executor.submit(() -> new TransactionTemplate(transactions).execute(status -> {
                var hold = holds.create(actor(1L), new CreateRetentionHoldCommand(1L, 1L, "messaging-outbox", 111L, "concurrent", null));
                inserted.countDown(); await(commit); return hold;
            }));
            assertThat(inserted.await(10, TimeUnit.SECONDS)).isTrue();
            var cleanup = executor.submit(() -> coordinator(10).run(request(false), ExecutionScope.APP, 1L, 991L));
            try {
                assertThatThrownBy(() -> cleanup.get(200, TimeUnit.MILLISECONDS)).isInstanceOf(TimeoutException.class);
                assertThat(jdbc.queryForObject("select count(*) from retention_engine_probe where id=111", Long.class)).isOne();
            } finally { commit.countDown(); }
            holding.get(10, TimeUnit.SECONDS);
            var result = cleanup.get(20, TimeUnit.SECONDS);
            assertThat(result.failedTargetCount()).isZero();
            assertThat(result.heldCount()).isOne();
            assertThat(result.deletedCount()).isEqualTo(5);
        } finally { commit.countDown(); }
    }

    private void createJob(Long id, ExecutionScope scope, Long app, boolean dryRun, boolean claim) {
        var command = new io.saasforge.asynctask.core.SubmitAsyncJobCommand(1L, app,
                io.saasforge.retention.adapter.asynctask.DataRetentionAsyncJobHandler.JOB_TYPE, "retention-probe", "probe",
                java.util.Map.of("dryRun", dryRun, "targetCodes", List.of("messaging-outbox")), 3, null,
                io.saasforge.asynctask.core.AsyncJobTriggerMode.SCHEDULED, 0, Duration.ofMinutes(30), null, false, scope);
        jobs.insert(io.saasforge.asynctask.core.AsyncJob.create(command, id,
                io.saasforge.asynctask.core.AsyncJobRequester.system(), "retention-probe", NOW));
        if (claim) { assertThat(jobs.claimById(id, NOW)).isPresent(); }
    }
    private io.saasforge.asynctask.core.AsyncJobWorker worker(int budget) {
        return new io.saasforge.asynctask.core.AsyncJobWorker(jobs,
                List.of(new io.saasforge.retention.adapter.asynctask.DataRetentionAsyncJobHandler(coordinator(budget))),
                Clock.fixed(NOW, ZoneOffset.UTC), Duration.ZERO);
    }

    private RetentionCleanupCoordinator coordinator(int budget) {
        return coordinator(budget, Clock.fixed(NOW, ZoneOffset.UTC));
    }
    private RetentionCleanupCoordinator coordinator(int budget, Clock chunkClock) {
        return coordinator(budget, chunkClock, Duration.ofMinutes(20));
    }
    private RetentionCleanupCoordinator coordinator(int budget, Clock chunkClock, Duration maxRuntime) {
        var settings = new DataRetentionProperties();
        settings.setBatchSize(1);
        settings.setMaxRowsPerRun(budget);
        settings.setMaxRuntime(maxRuntime);
        var contributor = new ProbeContributor();
        return new RetentionCleanupCoordinator(new RetentionPolicyRegistry(List.of(contributor), settings),
                (after, limit) -> new RetentionTenantPage(List.of(1L, 2L).stream().filter(id -> after == null || id > after).toList(), null, false), tenant -> List.of(1L, 2L),
                holdLookup, List.of(), settings, chunkClock, transactions,
                DataRetentionMetrics.noop(), lock, progress);
    }
    private static RetentionRunRequest request(boolean dry) { return new RetentionRunRequest(dry, Set.of("messaging-outbox")); }
    private static SecurityContext actor(Long app) {
        return new SecurityContext(new TenantContext(1L,"platform","PLATFORM","Platform",0L),
                new AppContext(app,"test-" + app,"Test",0L),
                new SecurityActor(PrincipalType.SYS_USER,31L,"Operator","INTERNAL"),
                Set.of(), Set.of("maintenance:data-retention:hold"), List.of(), "retention-probe");
    }
    private static void await(CountDownLatch latch) {
        try { if (!latch.await(20, TimeUnit.SECONDS)) { throw new IllegalStateException("test synchronization timed out"); } }
        catch (InterruptedException ex) { Thread.currentThread().interrupt(); throw new IllegalStateException(ex); }
    }
    private final class ProbeContributor implements RetentionCleanupContributor {
        public String targetCode() { return "engine-probe-stage"; }
        public String resourceTargetCode() { return "messaging-outbox"; }
        public int order() { return 1; }
        public RetentionResourceScope resourceScope() { return RetentionResourceScope.APP; }
        public RetentionPolicyView policy() {
            return new RetentionPolicyView(targetCode(), 1, RetentionAction.DELETE, Duration.ZERO, Duration.ZERO, true);
        }
        public RetentionCandidateBatch findCandidates(RetentionCleanupContext context, RetentionCursor cursor, int limit) {
            observedSnapshotTimes.add(context.now());
            List<Long> ids = jdbc.queryForList("select id from retention_engine_probe where tenant_id=? and source_app_id=? and id>? order by id limit ?",
                    Long.class, context.tenantId(), context.sourceAppId(), cursor == null ? 0 : cursor.resourceId(), limit + 1);
            boolean more = ids.size() > limit;
            var selected = ids.stream().limit(limit).map(id -> new RetentionCandidate(id, RetentionAction.DELETE, NOW)).toList();
            return new RetentionCandidateBatch(selected,
                    selected.isEmpty() ? null : new RetentionCursor(NOW, selected.getLast().resourceId()), more);
        }
        public RetentionMutationResult apply(RetentionCleanupContext context, RetentionAction action, List<Long> ids) {
            int deleted = 0;
            for (Long id : ids) {
                deleted += jdbc.update("delete from retention_engine_probe where id=? and tenant_id=? and source_app_id=?", id, context.tenantId(), context.sourceAppId());
            }
            if (failMutation) { throw new IllegalStateException("synthetic failure after deletion"); }
            return RetentionMutationResult.deleted(deleted);
        }
    }
}
