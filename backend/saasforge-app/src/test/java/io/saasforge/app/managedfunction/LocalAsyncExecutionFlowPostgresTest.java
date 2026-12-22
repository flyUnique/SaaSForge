package io.saasforge.app.managedfunction;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.adapter.security.HmacAsyncJobWritebackTokenService;
import io.saasforge.asynctask.core.AsyncJobControlService;
import io.saasforge.asynctask.core.AsyncJobInvocationLease;
import io.saasforge.asynctask.core.AsyncJobProgressService;
import io.saasforge.asynctask.core.AsyncJobResult;
import io.saasforge.asynctask.core.AsyncJobResultWritebackProcessor;
import io.saasforge.asynctask.core.AsyncJobWritebackContext;
import io.saasforge.asynctask.core.AsyncJobWritebackOperation;
import io.saasforge.asynctask.core.AsyncJobScheduler;
import io.saasforge.asynctask.core.AsyncJobService;
import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.asynctask.core.AsyncJobStepStatus;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.asynctask.core.AsyncJobWritebackException;
import io.saasforge.asynctask.core.SubmitAsyncJobCommand;
import io.saasforge.asynctask.port.AsyncJobHandler;
import io.saasforge.asynctask.port.AsyncJobLocalExecutionUseCase;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.managedfunction.application.FunctionDefinition;
import io.saasforge.managedfunction.adapter.async.LocalAsyncInvocationSupport;
import io.saasforge.managedfunction.adapter.async.TaskScopedManagedFunctionAsyncInvocationSupport;
import io.saasforge.managedfunction.application.ManagedFunctionInvokeCommand;
import io.saasforge.managedfunction.application.ManagedFunctionRouteView;
import io.saasforge.managedfunction.application.ManagedFunctionService;
import io.saasforge.managedfunction.application.ManagedFunctionSessionRouting;
import io.saasforge.managedfunction.application.ManagedFunctionTargetSnapshot;
import io.saasforge.managedfunction.domain.InvocationMode;
import io.saasforge.managedfunction.domain.ManagedFunctionPlatform;
import io.saasforge.managedfunction.domain.ManagedFunctionTransport;
import io.saasforge.managedfunction.port.FunctionDefinitionProvider;
import io.saasforge.managedfunction.port.LocalFunctionExecutor;
import io.saasforge.managedfunction.port.ManagedFunctionRouteRepository;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.scheduledtask.core.model.ScheduledTaskExecutionMode;
import io.saasforge.scheduledtask.core.model.ScheduledTaskSchedulerType;
import io.saasforge.scheduledtask.core.model.ScheduledTaskTriggerRecord;
import io.saasforge.scheduledtask.core.model.ScheduledTaskTriggerStatus;
import io.saasforge.scheduledtask.core.model.ScheduledTaskTriggerType;
import io.saasforge.scheduledtask.port.ScheduledTaskTriggerRecordRepository;
import io.saasforge.security.ExecutionScope;
import io.saasforge.testsupport.PlatformSchemaFixture;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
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

import javax.sql.DataSource;
import java.net.Proxy;
import java.net.ProxySelector;
import java.net.SocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Clock;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

/** Full application, real PostgreSQL/MyBatis and production LOCAL completion/Hook beans.
 * Only the function body/definition and initiating handler are controlled test extensions. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "saasforge.redis.enabled=false",
        "saasforge.scheduled-task.bootstrap-enabled=false",
        "saasforge.managed-function.bootstrap-from-config=false",
        "saasforge.external-automation.enabled=false",
        "saasforge.async-task.retry-delay=20ms",
        "saasforge.auth.token-secret=local-async-acceptance-only-secret-at-least-32-characters",
        "saasforge.verification.code-secret=local-async-acceptance-only-code-secret",
        "saasforge.verification.grant.secret=local-async-acceptance-only-grant-secret",
        "saasforge.security.api-key.pepper=local-async-acceptance-only-api-key-pepper",
        "logging.file.name=/tmp/saasforge-local-async-live-app.log"
})
@Testcontainers
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@Import(LocalAsyncExecutionFlowPostgresTest.ControlledFunctions.class)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class LocalAsyncExecutionFlowPostgresTest {
    private static final long TENANT = 270017L;
    private static final long APP = 270017L;
    private static final long OTHER_APP = 270018L;
    private static final long OTHER_TENANT = 270018L;
    private static final String FUNCTION = "acceptance.local-async";
    private static final String JOB_TYPE = "acceptance.local-async";
    private static final long DEFINITION = 27001701L;
    private static final long SCHEDULE = 27001702L;
    private static final AtomicInteger RECORD_ID = new AtomicInteger(27001800);

    @Container static final PostgreSQLContainer DB = new PostgreSQLContainer("postgres:16-alpine");
    @DynamicPropertySource static void properties(DynamicPropertyRegistry registry) {
        // PER_CLASS injects the application before JUnit beforeAll container callbacks.
        if (!DB.isRunning()) DB.start();
        registry.add("spring.datasource.url", DB::getJdbcUrl);
        registry.add("spring.datasource.username", DB::getUsername);
        registry.add("spring.datasource.password", DB::getPassword);
    }

    @Autowired DataSource dataSource;
    @Autowired JdbcTemplate jdbc;
    @Autowired AsyncJobRepository jobs;
    @Autowired AsyncJobService submissions;
    @Autowired AsyncJobScheduler scheduler;
    @Autowired AsyncJobProgressService progress;
    @Autowired AsyncJobControlService controls;
    @Autowired AsyncJobLocalExecutionUseCase completions;
    @Autowired LocalAsyncInvocationSupport localSupport;
    @Autowired tools.jackson.databind.ObjectMapper objectMapper;
    @Autowired AsyncJobResultWritebackProcessor writebacks;
    @Autowired ManagedFunctionService functions;
    @Autowired ManagedFunctionRouteRepository routes;
    @Autowired ScheduledTaskTriggerRecordRepository records;
    @Autowired PlatformTransactionManager transactionManager;
    @Autowired ControlledExecutor executor;
    @LocalServerPort int port;

    @BeforeAll void initializeFixtures() throws Exception {
        PlatformSchemaFixture.seedScope(dataSource, APP, TENANT);
        PlatformSchemaFixture.seedScope(dataSource, OTHER_APP, OTHER_TENANT);
        routes.insertIfAbsent(new ManagedFunctionRouteView(MetadataScope.APP, APP, FUNCTION, "acceptance-v1",
                Instant.now(), 0, List.of(new ManagedFunctionTargetSnapshot("controlled-local", ManagedFunctionPlatform.GENERIC,
                ManagedFunctionTransport.LOCAL, InvocationMode.ASYNC, 1, true, null, null, null, null, null,
                ManagedFunctionSessionRouting.none(), Duration.ofSeconds(30), "acceptance-v1"))), null);
        jdbc.update("""
                insert into scheduled_task_definition(id, app_id, task_code, task_name, task_source, handler_key,
                default_execution_mode, default_schedule_type, default_fixed_delay_seconds, default_timezone,
                status, created_at, updated_at, metadata_scope, created_by_type, created_by_reference,
                updated_by_type, updated_by_reference)
                values (?, ?, 'acceptance-local-async', 'Controlled local acceptance', 'CODE_REGISTERED', ?,
                'ASYNC_JOB', 'FIXED_DELAY', 60, 'UTC', 'ACTIVE', now(), now(), 'APP',
                'SYSTEM', 'LocalAsyncExecutionFlowPostgresTest', 'SYSTEM', 'LocalAsyncExecutionFlowPostgresTest')
                """, DEFINITION, APP, JOB_TYPE);
        jdbc.update("""
                insert into scheduled_task_schedule(id, tenant_id, source_app_id, definition_id, schedule_code,
                schedule_name, scheduler_type, execution_mode, schedule_type, fixed_delay_seconds, timezone,
                concurrency_policy, misfire_policy, max_attempts, timeout_seconds, status, created_at, updated_at, execution_scope)
                values (?, ?, ?, ?, 'acceptance-local-async', 'Controlled local acceptance', 'MANUAL', 'ASYNC_JOB',
                'FIXED_DELAY', 60, 'UTC', 'ALLOW', 'SKIP', 3, 30, 'DISABLED', now(), now(), 'APP')
                """, SCHEDULE, TENANT, APP, DEFINITION);
        jdbc.execute("create table acceptance_local_async_fault(record_id bigint primary key)");
        jdbc.execute("""
                create function acceptance_local_async_hook_failure() returns trigger language plpgsql as $$
                begin
                  if new.status = 'SUCCEEDED' and exists(select 1 from acceptance_local_async_fault where record_id=new.id) then
                    raise exception 'CONTROLLED_SCHEDULED_TASK_HOOK_FAILURE';
                  end if;
                  return new;
                end $$
                """);
        jdbc.execute("create trigger acceptance_local_async_hook_failure after update on scheduled_task_trigger_record "
                + "for each row execute function acceptance_local_async_hook_failure()");
    }

    @Test void liveHttpServerAndRealSchedulerCompleteTheTaskAndScheduledTriggerExactlyOnce() throws Exception {
        try (HttpClient client = HttpClient.newBuilder().proxy(new ProxySelector() {
            @Override public List<Proxy> select(URI uri) { return List.of(Proxy.NO_PROXY); }
            @Override public void connectFailed(URI uri, SocketAddress address, java.io.IOException failure) { }
        }).build()) {
            var response = client.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/actuator/health/liveness"))
                    .GET().build(), HttpResponse.BodyHandlers.ofString());
            assertThat(response.statusCode()).isEqualTo(200);
        }
        AsyncJob job = submit("success", Duration.ofSeconds(30), 3);
        long record = triggerRecord(job);
        Gate gate = start(job);
        AsyncJobInvocationLease lease = executor.lease(job, 1);
        gate.release.countDown();
        eventually(() -> current(job).status() == AsyncJobStatus.SUCCEEDED);
        assertThat(current(job).resultPayload()).containsEntry("case", "success");
        assertThat(records.findById(TENANT, record).orElseThrow().status()).isEqualTo(ScheduledTaskTriggerStatus.SUCCEEDED);
        long version = current(job).versionNo();
        assertThatThrownBy(() -> completions.complete(lease, AsyncJobResult.success(Map.of("case", "duplicate"))))
                .isInstanceOf(AsyncJobWritebackException.class);
        assertThat(current(job).versionNo()).isEqualTo(version);
        assertThatThrownBy(() -> functions.invoke(command(current(job), "success")))
                .isInstanceOf(AsyncJobWritebackException.class);
        assertThat(executor.calls.get("success").get()).isEqualTo(1);
    }

    @Test void wrongAppTenantInvocationAndLeaseCannotMutateTheRunningTask() {
        AsyncJob job = prepared("isolation", Duration.ofSeconds(30), 3);
        AsyncJobInvocationLease lease = completions.prepare(TENANT, APP, job.jobId(), invocation(job.jobId(), 1));
        long version = current(job).versionNo();
        assertThatThrownBy(() -> completions.prepare(TENANT, OTHER_APP, job.jobId(), lease.invocationCode()))
                .isInstanceOf(AsyncJobWritebackException.class);
        assertThatThrownBy(() -> completions.prepare(OTHER_TENANT, APP, job.jobId(), lease.invocationCode()))
                .isInstanceOf(AsyncJobWritebackException.class);
        assertThatThrownBy(() -> completions.prepare(TENANT, APP, job.jobId(), "other-invocation"))
                .isInstanceOf(AsyncJobWritebackException.class);
        for (AsyncJobInvocationLease forged : List.of(
                new AsyncJobInvocationLease(TENANT, OTHER_APP, job.jobId(), 1, lease.invocationCode(), lease.issuedAt(), lease.expiresAt()),
                new AsyncJobInvocationLease(OTHER_TENANT, APP, job.jobId(), 1, lease.invocationCode(), lease.issuedAt(), lease.expiresAt()),
                new AsyncJobInvocationLease(TENANT, APP, job.jobId(), 1, lease.invocationCode(), lease.issuedAt(), lease.expiresAt().minusMillis(1)))) {
            assertThatThrownBy(() -> completions.complete(forged, AsyncJobResult.success(Map.of())))
                    .isInstanceOf(AsyncJobWritebackException.class);
        }
        assertThat(current(job).versionNo()).isEqualTo(version);
        assertThat(current(job).status()).isEqualTo(AsyncJobStatus.RUNNING);
        for (long[] scope : List.of(new long[]{TENANT, OTHER_APP}, new long[]{OTHER_TENANT, APP})) {
            AsyncJob other = submissions.submit(new SubmitAsyncJobCommand(scope[0], scope[1], JOB_TYPE, "acceptance_scope",
                    "isolated", Map.of(), 1, null, AsyncJobTriggerMode.SCHEDULED, 0, Duration.ofSeconds(30)));
            jobs.claimById(other.jobId(), Instant.now()).orElseThrow();
            progress.updateStepResult(scope[0], scope[1], other.jobId(), "prepare-cloud-function-1-acceptance",
                    AsyncJobStepStatus.SUCCEEDED, Map.of("invocationCode", invocation(other.jobId(), 1)), null);
            var ownLease = completions.prepare(scope[0], scope[1], other.jobId(), invocation(other.jobId(), 1));
            completions.complete(ownLease, AsyncJobResult.success(Map.of("ownScope", true)));
            assertThat(jobs.findById(scope[0], scope[1], other.jobId()).orElseThrow().status()).isEqualTo(AsyncJobStatus.SUCCEEDED);
            assertThat(current(job).versionNo()).isEqualTo(version);
        }
        completions.complete(lease, AsyncJobResult.success(Map.of("isolated", true)));
    }

    @Test void platformTasksAndMissingSourceAppAreNotTreatedAsAppLocalExecutions() {
        AsyncJob platform = submissions.submit(new SubmitAsyncJobCommand(1L, null, JOB_TYPE, "acceptance_scope", "platform",
                Map.of(), 1, null, AsyncJobTriggerMode.MANUAL, 0, Duration.ofSeconds(30), null, false, ExecutionScope.PLATFORM));
        AsyncJob running = jobs.claimById(platform.jobId(), Instant.now()).orElseThrow();
        assertThatThrownBy(() -> completions.prepare(1L, null, platform.jobId(), "platform-invocation"))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> completions.prepare(1L, APP, platform.jobId(), "platform-invocation"))
                .isInstanceOf(AsyncJobWritebackException.class);
        assertThat(jobs.findPlatformById(platform.jobId()).orElseThrow().versionNo()).isEqualTo(running.versionNo());
        assertThat(jobs.findPlatformById(platform.jobId()).orElseThrow().sourceAppId()).isNull();
    }

    @ParameterizedTest
    @ValueSource(strings = {"prepare", "complete", "remote"})
    void rejectedAppInvocationsDoNotWaitForAnotherAppsRowLock(String operation) throws Exception {
        AsyncJob job = prepared("scope-lock-" + operation, Duration.ofSeconds(30), 3);
        var lease = completions.prepare(TENANT, APP, job.jobId(), invocation(job.jobId(), 1));
        var wrongAppLease = new AsyncJobInvocationLease(TENANT, OTHER_APP, job.jobId(), 1,
                lease.invocationCode(), lease.issuedAt(), lease.expiresAt());
        var remoteContext = new AsyncJobWritebackContext(TENANT, OTHER_APP, job.jobId(), 1,
                lease.invocationCode(), Set.of(AsyncJobWritebackOperation.RESULT), lease.issuedAt(), lease.expiresAt(), "acceptance");
        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        try (var blocker = dataSource.getConnection()) {
            blocker.setAutoCommit(false);
            try (var statement = blocker.prepareStatement("select job_id from async_job where job_id=? for update")) {
                statement.setLong(1, job.jobId());
                statement.executeQuery().close();
            }
            try {
                Runnable rejected = switch (operation) {
                    case "prepare" -> () -> completions.prepare(TENANT, OTHER_APP, job.jobId(), lease.invocationCode());
                    case "complete" -> () -> completions.complete(wrongAppLease, AsyncJobResult.success(Map.of()));
                    case "remote" -> () -> writebacks.requireCurrentJob(remoteContext, AsyncJobWritebackOperation.RESULT, Instant.now());
                    default -> throw new IllegalArgumentException(operation);
                };
                assertThatThrownBy(() -> tx.executeWithoutResult(status -> {
                    jdbc.execute("set local lock_timeout = '200ms'");
                    rejected.run();
                })).as("wrong-App rejection must precede row locking: " + operation)
                        .isInstanceOf(AsyncJobWritebackException.class);
            } finally { blocker.rollback(); }
        }
        assertThat(current(job).versionNo()).isEqualTo(job.versionNo());
        completions.complete(lease, AsyncJobResult.success(Map.of("ownApp", true)));
    }

    @Test void tokenAdmissionRejectsWrongAppBeforeWaitingForAnotherAppsRowLock() throws Exception {
        AsyncJob job = prepared("token-scope-lock", Duration.ofSeconds(30), 3);
        var tokens = new HmacAsyncJobWritebackTokenService(objectMapper, Clock.systemUTC(), "acceptance",
                Map.of("acceptance", Base64.getUrlEncoder().withoutPadding().encodeToString(
                        "acceptance-only-hmac-key-32-bytes-long".getBytes(StandardCharsets.UTF_8))),
                Duration.ofMinutes(5), Duration.ZERO);
        var support = new TaskScopedManagedFunctionAsyncInvocationSupport(jobs, tokens,
                URI.create("https://acceptance.example.invalid"), "acceptance", Clock.systemUTC(), localSupport);
        var wrongAppCommand = new ManagedFunctionInvokeCommand(FUNCTION, InvocationMode.ASYNC, Map.of(),
                invocation(job.jobId(), 1), job.jobId().toString(), TENANT + "", OTHER_APP + "", "acceptance-local");
        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        try (var blocker = dataSource.getConnection()) {
            blocker.setAutoCommit(false);
            try (var statement = blocker.prepareStatement("select job_id from async_job where job_id=? for update")) {
                statement.setLong(1, job.jobId());
                statement.executeQuery().close();
            }
            try {
                assertThatThrownBy(() -> tx.executeWithoutResult(status -> {
                    jdbc.execute("set local lock_timeout = '200ms'");
                    support.createWriteback(wrongAppCommand);
                })).as("wrong-App token admission must precede row locking").isInstanceOf(IllegalStateException.class);
            } finally { blocker.rollback(); }
        }
        var writeback = tx.execute(status -> support.createWriteback(command(job, "token-scope-lock")));
        assertThat(writeback.token()).isNotBlank();
        assertThat(current(job).versionNo()).isEqualTo(job.versionNo());
        completions.complete(completions.prepare(TENANT, APP, job.jobId(), invocation(job.jobId(), 1)),
                AsyncJobResult.success(Map.of("tokenScope", true)));
    }

    @Test void cancelledLocalCallableCannotPublishItsLateSuccess() {
        AsyncJob job = submit("cancel", Duration.ofSeconds(30), 3);
        Gate gate = start(job);
        controls.cancel(TENANT, APP, job.jobId());
        AsyncJob before = current(job);
        gate.release.countDown();
        eventually(() -> gate.returned.getCount() == 0);
        await().during(Duration.ofMillis(150)).atMost(Duration.ofSeconds(3)).untilAsserted(() -> {
            assertThat(current(job).status()).isEqualTo(before.status());
            assertThat(current(job).resultPayload()).doesNotContainEntry("case", "cancel");
        });
        assertThat(current(job).cancellationRequestedAt()).isNotNull();
    }

    @Test void expiredLeaseIsRejectedWithoutPublishingSuccess() {
        AsyncJob job = prepared("expired", Duration.ofMillis(100), 3);
        var lease = completions.prepare(TENANT, APP, job.jobId(), invocation(job.jobId(), 1));
        eventually(() -> Instant.now().isAfter(lease.expiresAt()));
        assertThatThrownBy(() -> completions.complete(lease, AsyncJobResult.success(Map.of("expired", true))))
                .isInstanceOf(AsyncJobWritebackException.class);
        assertThat(current(job).status()).isEqualTo(AsyncJobStatus.RUNNING);
        scheduler.runDueJobs(1);
        eventually(() -> current(job).status() == AsyncJobStatus.TIMEOUT);
    }

    @Test void anOldAttemptCannotPolluteTheNewLocalExecution() {
        AsyncJob job = submit("late-attempt", Duration.ofSeconds(30), 3);
        Gate first = start(job);
        var oldLease = executor.lease(job, 1);
        completions.complete(oldLease, AsyncJobResult.failure("CONTROLLED_RETRY"));
        eventually(() -> !current(job).nextRunAt().isAfter(Instant.now()));
        scheduler.runDueJobs(1);
        Gate second = executor.gate("late-attempt", 2);
        eventually(() -> second.entered.getCount() == 0 && current(job).status() == AsyncJobStatus.WAITING_CALLBACK);
        assertThat(current(job).attempts()).isEqualTo(2);
        first.release.countDown();
        eventually(() -> first.returned.getCount() == 0);
        assertThatThrownBy(() -> completions.complete(oldLease, AsyncJobResult.success(Map.of("stale", true))))
                .isInstanceOf(AsyncJobWritebackException.class);
        assertThat(current(job).status()).isEqualTo(AsyncJobStatus.WAITING_CALLBACK);
        second.release.countDown();
        eventually(() -> current(job).status() == AsyncJobStatus.SUCCEEDED);
        assertThat(current(job).resultPayload()).containsEntry("attempt", 2).doesNotContainKey("stale");
    }

    @Test void realScheduledHookDatabaseFailureRollsBackSuccessAndRetryCompletesBothRows() {
        AsyncJob job = submit("hook-retry", Duration.ofSeconds(30), 3);
        long record = triggerRecord(job);
        jdbc.update("insert into acceptance_local_async_fault values (?)", record);
        Gate first = start(job);
        first.release.countDown();
        eventually(() -> current(job).status() == AsyncJobStatus.WAITING_RETRY);
        assertThat(current(job).resultPayload()).doesNotContainEntry("case", "hook-retry");
        assertThat(records.findById(TENANT, record).orElseThrow().status()).isEqualTo(ScheduledTaskTriggerStatus.RUNNING);
        jdbc.update("delete from acceptance_local_async_fault where record_id=?", record);
        eventually(() -> !current(job).nextRunAt().isAfter(Instant.now()));
        scheduler.runDueJobs(1);
        Gate second = executor.gate("hook-retry", 2);
        eventually(() -> second.entered.getCount() == 0 && current(job).status() == AsyncJobStatus.WAITING_CALLBACK);
        second.release.countDown();
        eventually(() -> current(job).status() == AsyncJobStatus.SUCCEEDED);
        assertThat(current(job).attempts()).isEqualTo(2);
        assertThat(records.findById(TENANT, record).orElseThrow().status()).isEqualTo(ScheduledTaskTriggerStatus.SUCCEEDED);
    }

    @Test void realScheduledHookFailureWithExhaustedBudgetRecordsFailureRatherThanSuccess() {
        AsyncJob job = submit("hook-exhausted", Duration.ofSeconds(30), 1);
        long record = triggerRecord(job);
        jdbc.update("insert into acceptance_local_async_fault values (?)", record);
        Gate first = start(job);
        first.release.countDown();
        eventually(() -> current(job).status() == AsyncJobStatus.FAILED);
        assertThat(current(job).resultPayload()).doesNotContainEntry("case", "hook-exhausted");
        assertThat(current(job).lastError()).contains("CONTROLLED_SCHEDULED_TASK_HOOK_FAILURE");
        assertThat(records.findById(TENANT, record).orElseThrow().status()).isEqualTo(ScheduledTaskTriggerStatus.FAILED);
        jdbc.update("delete from acceptance_local_async_fault where record_id=?", record);
    }

    @Test void callerTransactionRollbackDoesNotScheduleTheLocalFunctionOrKeepSubmittedJob() {
        AsyncJob job = prepared("rollback", Duration.ofSeconds(30), 3);
        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        tx.executeWithoutResult(status -> {
            functions.invoke(command(job, "rollback"));
            status.setRollbackOnly();
        });
        await().during(Duration.ofMillis(150)).atMost(Duration.ofSeconds(3)).untilAsserted(() ->
                assertThat(executor.calls).doesNotContainKey("rollback"));
        assertThat(current(job).status()).isEqualTo(AsyncJobStatus.RUNNING);
        long[] rolledBack = new long[1];
        tx.executeWithoutResult(status -> {
            rolledBack[0] = submit("submit-rollback", Duration.ofSeconds(30), 3).jobId();
            status.setRollbackOnly();
        });
        scheduler.runDueJobs(1);
        assertThat(jobs.findById(TENANT, APP, rolledBack[0])).isEmpty();
        assertThat(executor.calls).doesNotContainKey("submit-rollback");
        completions.complete(completions.prepare(TENANT, APP, job.jobId(), invocation(job.jobId(), 1)),
                AsyncJobResult.permanentFailure("fixture finished"));
    }

    private AsyncJob submit(String name, Duration timeout, int attempts) {
        return submissions.submit(new SubmitAsyncJobCommand(TENANT, APP, JOB_TYPE, "scheduled_task", SCHEDULE + "",
                Map.of("case", name), attempts, "acceptance-local-" + UUID.randomUUID(), AsyncJobTriggerMode.SCHEDULED,
                0, timeout));
    }
    private AsyncJob prepared(String name, Duration timeout, int attempts) {
        AsyncJob job = submit(name, timeout, attempts);
        jobs.claimById(job.jobId(), Instant.now()).orElseThrow();
        progress.updateStepResult(TENANT, APP, job.jobId(), "prepare-cloud-function-1-acceptance",
                AsyncJobStepStatus.SUCCEEDED, Map.of("invocationCode", invocation(job.jobId(), 1)), null);
        return current(job);
    }
    private Gate start(AsyncJob job) {
        scheduler.runDueJobs(1);
        Gate gate = executor.gate((String) job.payload().get("case"), 1);
        eventually(() -> gate.entered.getCount() == 0 && current(job).status() == AsyncJobStatus.WAITING_CALLBACK);
        return gate;
    }
    private AsyncJob current(AsyncJob job) { return jobs.findById(TENANT, APP, job.jobId()).orElseThrow(); }
    private long triggerRecord(AsyncJob job) {
        long id = RECORD_ID.incrementAndGet();
        Instant now = Instant.now();
        records.insert(ScheduledTaskTriggerRecord.rehydrate(id, TENANT, APP, SCHEDULE, DEFINITION,
                ScheduledTaskSchedulerType.MANUAL, ScheduledTaskExecutionMode.ASYNC_JOB, ScheduledTaskTriggerType.MANUAL,
                now, now, "acceptance-local-node", "acceptance-local-" + id, "acceptance-local-" + id,
                ScheduledTaskTriggerStatus.RUNNING, job.jobId(), Map.of(), null, null, null, now, now, 0, ExecutionScope.APP));
        return id;
    }
    private static ManagedFunctionInvokeCommand command(AsyncJob job, String name) {
        return new ManagedFunctionInvokeCommand(FUNCTION, InvocationMode.ASYNC,
                Map.of("case", name, "attempt", job.attempts()), invocation(job.jobId(), job.attempts()),
                job.jobId().toString(), TENANT + "", APP + "", "acceptance-local");
    }
    private static String invocation(long id, int attempt) { return "acceptance-local-" + id + "-" + attempt; }
    private static void eventually(BooleanSupplier condition) {
        await().atMost(Duration.ofSeconds(12)).pollInterval(Duration.ofMillis(20)).until(condition::getAsBoolean);
    }
    static final class Gate {
        final CountDownLatch entered = new CountDownLatch(1);
        final CountDownLatch release = new CountDownLatch(1);
        final CountDownLatch returned = new CountDownLatch(1);
    }
    static final class ControlledExecutor implements LocalFunctionExecutor {
        final Map<String, Gate> gates = new ConcurrentHashMap<>();
        final Map<String, AsyncJobInvocationLease> leases = new ConcurrentHashMap<>();
        AsyncJobInvocationLease lease(AsyncJob job, int attempt) { return leases.get(job.jobId() + "-" + attempt); }
        final Map<String, AtomicInteger> calls = new ConcurrentHashMap<>();
        Gate gate(String name, int attempt) { return gates.computeIfAbsent(name + "-" + attempt, ignored -> new Gate()); }
        @Override public boolean supports(String code) { return FUNCTION.equals(code); }
        @Override public Map<String, Object> execute(Map<String, Object> input) {
            String name = (String) input.get("case");
            int attempt = ((Number) input.get("attempt")).intValue();
            calls.computeIfAbsent(name, ignored -> new AtomicInteger()).incrementAndGet();
            Gate gate = gate(name, attempt);
            gate.entered.countDown();
            try {
                if (!gate.release.await(15, TimeUnit.SECONDS)) throw new IllegalStateException("controlled function timed out");
                return Map.of("case", name, "attempt", attempt);
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(exception);
            } finally { gate.returned.countDown(); }
        }
    }
    @TestConfiguration(proxyBeanMethods = false)
    static class ControlledFunctions {
        @Bean ControlledExecutor acceptanceLocalExecutor() { return new ControlledExecutor(); }
        @Bean FunctionDefinitionProvider acceptanceLocalDefinitions() {
            return () -> List.of(new FunctionDefinition(FUNCTION, Set.of(InvocationMode.ASYNC), Set.of(ManagedFunctionTransport.LOCAL),
                    Duration.ofSeconds(30), 4096, 4096, value -> value.containsKey("case"), value -> value.containsKey("attempt")));
        }
        @Bean AsyncJobHandler acceptanceLocalHandler(ManagedFunctionService functions, AsyncJobProgressService progress,
                AsyncJobLocalExecutionUseCase completions, ControlledExecutor executor) {
            return new AsyncJobHandler() {
                @Override public String jobType() { return JOB_TYPE; }
                @Override public AsyncJobResult handle(AsyncJob job) {
                    String name = (String) job.payload().get("case");
                    progress.updateStepResult(TENANT, APP, job.jobId(), "prepare-cloud-function-" + job.attempts() + "-acceptance",
                            AsyncJobStepStatus.SUCCEEDED, Map.of("invocationCode", invocation(job.jobId(), job.attempts())), null);
                    executor.leases.put(job.jobId() + "-" + job.attempts(), completions.prepare(TENANT, APP, job.jobId(),
                            invocation(job.jobId(), job.attempts())));
                    functions.invoke(command(job, name));
                    return AsyncJobResult.waitingForCallback("controlled local invocation accepted", Map.of());
                }
            };
        }
    }
}
