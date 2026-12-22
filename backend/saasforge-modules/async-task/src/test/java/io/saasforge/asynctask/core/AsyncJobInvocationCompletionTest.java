package io.saasforge.asynctask.core;

import io.saasforge.asynctask.adapter.memory.InMemoryAsyncJobRepository;
import io.saasforge.asynctask.adapter.transaction.TransactionalAsyncJobLocalExecutionService;
import io.saasforge.asynctask.adapter.transaction.TransactionalAsyncJobResultWritebackService;
import io.saasforge.asynctask.port.AsyncJobHook;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.asynctask.port.AsyncJobResultWritebackHandler;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AsyncJobInvocationCompletionTest {
    private static final Instant NOW = Instant.parse("2026-10-17T01:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);
    private final InMemoryAsyncJobRepository snapshots = new InMemoryAsyncJobRepository();
    private final AtomicInteger hookCalls = new AtomicInteger();
    private final AtomicInteger handlerCalls = new AtomicInteger();
    private AsyncJobRepository repository;
    private JdbcTemplate jdbc;
    private JdbcTemplate observer;
    private TransactionTemplate transactions;
    private AsyncJobResultWritebackProcessor processor;
    private TransactionalAsyncJobLocalExecutionService local;
    private TransactionalAsyncJobResultWritebackService remote;
    private boolean rejectCas;
    private boolean failHook;

    @BeforeEach
    void setUp() {
        String url = "jdbc:h2:mem:invocation-" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1";
        var dataSource = new DriverManagerDataSource(url, "sa", "");
        jdbc = new JdbcTemplate(dataSource);
        observer = new JdbcTemplate(new DriverManagerDataSource(url, "sa", ""));
        transactions = new TransactionTemplate(new DataSourceTransactionManager(dataSource));
        jdbc.execute("create table job_projection(id bigint primary key, status varchar(32))");
        jdbc.update("insert into job_projection values(9001, 'RUNNING')");
        jdbc.execute("create table business_completion(job_id bigint primary key, result varchar(32))");
        snapshots.save(job(7L, 42L, AsyncJobStatus.RUNNING, 1, NOW.plusSeconds(60), "inv-1"));
        repository = mock(AsyncJobRepository.class);
        when(repository.findByIdForUpdate(anyLong(), anyLong(), anyLong())).thenAnswer(call ->
                snapshots.findById(call.getArgument(0), call.getArgument(1), call.getArgument(2)));
        when(repository.updateIfVersionMatches(any(), anyLong())).thenAnswer(call -> {
            if (rejectCas) { return false; }
            AsyncJob updated = call.getArgument(0);
            jdbc.update("update job_projection set status=? where id=9001", updated.status().name());
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void afterCommit() { snapshots.save(updated); }
            });
            return true;
        });
        AsyncJobHook hook = new AsyncJobHook() {
            @Override public void onSucceeded(AsyncJob job) {
                assertThat(jdbc.queryForObject("select status from job_projection where id=9001", String.class))
                        .isEqualTo("SUCCEEDED");
                jdbc.update("insert into business_completion values(9001, 'DONE')");
                hookCalls.incrementAndGet();
                if (failHook) { throw new IllegalStateException("hook failure"); }
            }
        };
        AsyncJobResultWritebackHandler handler = new AsyncJobResultWritebackHandler() {
            public String jobType() { return "test.local"; }
            public String evidenceStepName(AsyncJobWritebackContext context) { return "writeback-" + context.attempt(); }
            public AsyncJobWritebackDecision handle(AsyncJob job, AsyncJobWritebackCommand command) {
                handlerCalls.incrementAndGet();
                return new AsyncJobWritebackDecision(AsyncJobResult.success(Map.of("ok", true)), Map.of());
            }
        };
        processor = new AsyncJobResultWritebackProcessor(repository, List.of(handler),
                new AsyncJobResultTransitionService(CLOCK, Duration.ofSeconds(1), new AsyncHookDispatcher(List.of(hook))));
        local = new TransactionalAsyncJobLocalExecutionService(processor, CLOCK, transactions);
        remote = new TransactionalAsyncJobResultWritebackService(processor, new AsyncJobProgressService(repository, CLOCK),
                CLOCK, transactions, io.saasforge.asynctask.port.AsyncJobTrigger.scheduled());
    }

    @ParameterizedTest
    @ValueSource(longs = {7L, 8L})
    void bothAppsAndTenantsCanCompleteOnlyTheirOwnCapturedLease(long tenant) {
        for (long app : List.of(42L, 43L)) {
            snapshots.save(job(tenant, app, AsyncJobStatus.RUNNING, 1, NOW.plusSeconds(60), "inv-1"));
            var lease = local.prepare(tenant, app, 9001L, "inv-1");
            jdbc.update("delete from business_completion");
            assertThat(local.complete(lease, AsyncJobResult.success(Map.of("ok", true))).status())
                    .isEqualTo(AsyncJobStatus.SUCCEEDED);
        }
        assertThat(hookCalls).hasValue(2);
    }

    @ParameterizedTest
    @ValueSource(strings = {"app", "tenant", "attempt", "invocation", "expiry", "lease", "cancel"})
    void localAndRemoteRejectInvalidCompletionIdentityWithoutHooksOrHandlers(String change) {
        var lease = local.prepare(7L, 42L, 9001L, "inv-1");
        AsyncJob changed = job(change.equals("tenant") ? 8L : 7L, change.equals("app") ? 43L : 42L,
                AsyncJobStatus.RUNNING, change.equals("attempt") ? 2 : 1,
                change.equals("expiry") ? NOW : change.equals("lease") ? NOW.plusSeconds(30) : NOW.plusSeconds(60),
                change.equals("invocation") ? "another-invocation" : "inv-1");
        if (change.equals("cancel")) { changed.requestCancellation(NOW); }
        snapshots.save(changed);
        assertThatThrownBy(() -> local.complete(lease, AsyncJobResult.success(Map.of("ok", true))))
                .isInstanceOf(AsyncJobWritebackException.class);
        assertThatThrownBy(() -> remote.writeResult(command()))
                .isInstanceOf(AsyncJobWritebackException.class);
        assertThat(hookCalls).hasValue(0);
        assertThat(handlerCalls).hasValue(0);
    }

    @ParameterizedTest
    @EnumSource(value = AsyncJobStatus.class, names = {"SUCCEEDED", "FAILED", "CANCELLED", "TIMEOUT", "PENDING", "WAITING_RETRY", "WAITING_INPUT"})
    void localAndRemoteRejectNonCompletableStates(AsyncJobStatus status) {
        var lease = local.prepare(7L, 42L, 9001L, "inv-1");
        snapshots.save(job(7L, 42L, status, 1, NOW.plusSeconds(60), "inv-1"));
        assertThatThrownBy(() -> local.complete(lease, AsyncJobResult.success(Map.of())))
                .isInstanceOf(AsyncJobWritebackException.class);
        assertThatThrownBy(() -> remote.writeResult(command())).isInstanceOf(AsyncJobWritebackException.class);
        assertThat(hookCalls).hasValue(0);
        assertThat(handlerCalls).hasValue(0);
    }

    @Test
    void localCanCompleteTheSameAttemptAfterWorkerPersistsWaitingCallbackAndDuplicateIsRejected() {
        var lease = local.prepare(7L, 42L, 9001L, "inv-1");
        snapshots.save(job(7L, 42L, AsyncJobStatus.WAITING_CALLBACK, 1, NOW.plusSeconds(60), "inv-1"));
        local.complete(lease, AsyncJobResult.success(Map.of("ok", true)));
        assertThatThrownBy(() -> local.complete(lease, AsyncJobResult.success(Map.of("ok", true))))
                .isInstanceOf(AsyncJobWritebackException.class);
        assertThat(hookCalls).hasValue(1);
    }

    @Test
    void casAndOuterTransactionRollbackDoNotCommitLocalOrRemoteHookBusinessWrites() {
        var lease = local.prepare(7L, 42L, 9001L, "inv-1");
        rejectCas = true;
        assertThatThrownBy(() -> local.complete(lease, AsyncJobResult.success(Map.of())))
                .isInstanceOf(OptimisticLockingFailureException.class);
        rejectCas = false;
        transactions.executeWithoutResult(tx -> {
            local.complete(lease, AsyncJobResult.success(Map.of()));
            assertThat(observer.queryForObject("select count(*) from business_completion", Integer.class)).isZero();
            tx.setRollbackOnly();
        });
        assertThat(observer.queryForObject("select count(*) from business_completion", Integer.class)).isZero();
        assertThat(observer.queryForObject("select status from job_projection", String.class)).isEqualTo("RUNNING");
        snapshots.save(job(7L, 42L, AsyncJobStatus.WAITING_CALLBACK, 1, NOW.plusSeconds(60), "inv-1"));
        transactions.executeWithoutResult(tx -> {
            remote.writeResult(command());
            assertThat(observer.queryForObject("select count(*) from business_completion", Integer.class)).isZero();
            tx.setRollbackOnly();
        });
        assertThat(observer.queryForObject("select count(*) from business_completion", Integer.class)).isZero();
        assertThat(observer.queryForObject("select status from job_projection", String.class)).isEqualTo("RUNNING");
    }

    @Test
    void remoteHookFailureRollsBackStateEvidenceAndBusinessWritesBeforeSameDigestRetry() {
        snapshots.save(job(7L, 42L, AsyncJobStatus.WAITING_CALLBACK, 1, NOW.plusSeconds(60), "inv-1"));
        failHook = true;
        assertThatThrownBy(() -> remote.writeResult(command())).hasMessage("hook failure");
        assertThat(snapshots.findById(9001L).orElseThrow().status()).isEqualTo(AsyncJobStatus.WAITING_CALLBACK);
        assertThat(observer.queryForObject("select count(*) from business_completion", Integer.class)).isZero();
        failHook = false;
        assertThat(remote.writeResult(command()).status()).isEqualTo(AsyncJobStatus.SUCCEEDED);
        assertThat(remote.writeResult(command()).status()).isEqualTo(AsyncJobStatus.SUCCEEDED);
        assertThat(observer.queryForObject("select count(*) from business_completion", Integer.class)).isEqualTo(1);
        assertThat(hookCalls).hasValue(2);
        assertThat(handlerCalls).hasValue(2);
    }

    @Test
    void localHookFailureRollsBackBusinessWritesAndUsesExistingWorkerRetryTransition() {
        var lease = local.prepare(7L, 42L, 9001L, "inv-1");
        failHook = true;
        AsyncJob retried = local.complete(lease, AsyncJobResult.success(Map.of("ok", true)));
        assertThat(retried.status()).isEqualTo(AsyncJobStatus.WAITING_RETRY);
        assertThat(retried.lastError()).isEqualTo("hook failure");
        assertThat(observer.queryForObject("select count(*) from business_completion", Integer.class)).isZero();
        assertThat(observer.queryForObject("select status from job_projection", String.class)).isEqualTo("WAITING_RETRY");
        assertThatThrownBy(() -> local.complete(lease, AsyncJobResult.success(Map.of())))
                .isInstanceOf(AsyncJobWritebackException.class);
        snapshots.save(job(7L, 42L, AsyncJobStatus.RUNNING, 2, NOW.plusSeconds(60), "inv-2"));
        failHook = false;
        var nextLease = local.prepare(7L, 42L, 9001L, "inv-2");
        assertThat(local.complete(nextLease, AsyncJobResult.success(Map.of("ok", true))).status())
                .isEqualTo(AsyncJobStatus.SUCCEEDED);
        assertThat(observer.queryForObject("select count(*) from business_completion", Integer.class)).isEqualTo(1);
        assertThat(hookCalls).hasValue(2);
    }

    @Test
    void admissionRequiresCurrentAppTenantRunningStateInvocationAndFutureLease() {
        assertThatThrownBy(() -> local.prepare(7L, 43L, 9001L, "inv-1")).isInstanceOf(AsyncJobWritebackException.class);
        assertThatThrownBy(() -> local.prepare(8L, 42L, 9001L, "inv-1")).isInstanceOf(AsyncJobWritebackException.class);
        assertThatThrownBy(() -> local.prepare(7L, 42L, 9001L, "wrong-invocation"))
                .isInstanceOf(AsyncJobWritebackException.class);
        for (AsyncJobStatus status : AsyncJobStatus.values()) {
            if (status == AsyncJobStatus.RUNNING) { continue; }
            snapshots.save(job(7L, 42L, status, 1, NOW.plusSeconds(60), "inv-1"));
            assertThatThrownBy(() -> local.prepare(7L, 42L, 9001L, "inv-1"))
                    .isInstanceOf(AsyncJobWritebackException.class);
        }
    }

    private static AsyncJobWritebackCommand command() {
        return new AsyncJobWritebackCommand(new AsyncJobWritebackContext(7L, 42L, 9001L, 1, "inv-1",
                Set.of(AsyncJobWritebackOperation.RESULT), NOW.minusSeconds(1), NOW.plusSeconds(60), "key"),
                Map.of("ok", true), "same-digest", NOW);
    }

    private static AsyncJob job(Long tenant, Long app, AsyncJobStatus status, int attempt, Instant timeout, String invocation) {
        return AsyncJob.rehydrate(tenant, app, 9001L, AsyncJobRequester.system(), "test.local", "test", "1", Map.of(),
                3, null, AsyncJobTriggerMode.SCHEDULED, 0, timeout, null, NOW.minusSeconds(30),
                List.of(AsyncJobStep.succeeded("prepare-cloud-function-" + attempt + "-1", Map.of("invocationCode", invocation))),
                status, attempt, 0, "", Map.of(), null, NOW.minusSeconds(30), NOW.minusSeconds(20), null, NOW, 1);
    }
}
