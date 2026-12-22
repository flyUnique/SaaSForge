package io.saasforge.asynctask.adapter.persistence.mybatis.job;

import com.baomidou.mybatisplus.annotation.DbType;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.extension.plugins.MybatisPlusInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.PaginationInnerInterceptor;
import com.baomidou.mybatisplus.spring.MybatisSqlSessionFactoryBean;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.asynctask.core.AsyncHookDispatcher;
import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobControlService;
import io.saasforge.asynctask.core.AsyncJobPageQuery;
import io.saasforge.asynctask.core.AsyncJobRequester;
import io.saasforge.asynctask.core.AsyncJobResult;
import io.saasforge.asynctask.core.AsyncJobResultTransitionService;
import io.saasforge.asynctask.core.AsyncJobService;
import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.asynctask.core.AsyncJobWorker;
import io.saasforge.asynctask.core.SubmitAsyncJobCommand;
import io.saasforge.asynctask.port.AsyncJobHandler;
import io.saasforge.asynctask.port.AsyncJobTrigger;
import io.saasforge.security.ExecutionScope;
import io.saasforge.security.PrincipalType;
import org.apache.ibatis.session.SqlSessionFactory;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Testcontainers(disabledWithoutDocker = true)
class AsyncJobQueuedTimeoutPostgresTest {
    @Test
    void currentSchemaAndRealMapperPreserveNullSystemIdentityAndClaimQueuedExpiryAtomically() throws Exception {
        try (var database = new PostgreSQLContainer("postgres:18-alpine")) {
            database.start();
            Store store = store(database);
            JdbcTemplate jdbc = store.jdbc();
            var sessions = store.sessions();
            Instant now = Instant.parse("2026-09-07T08:00:00Z");
            try (var session = sessions.openSession(false)) {
                var repository = new MybatisPlusAsyncJobRepository(session.getMapper(AsyncJobMapper.class), new tools.jackson.databind.json.JsonMapper(), deletion(store));
                repository.insert(job(1001L, 1L, 11L, now.minusSeconds(20)));
                repository.insert(job(1002L, 2L, 22L, now.minusSeconds(10)));
                repository.insert(job(1003L, 2L, 22L, now));
                session.commit();
            }
            jdbc.update("update async_job set status='WAITING_RETRY', attempts=1, next_run_at=? where job_id=1002", java.sql.Timestamp.from(now.plusSeconds(60)));
            assertThatThrownBy(() -> jdbc.execute("update async_job set requested_by_type='SYS_USER' where job_id=1001"))
                    .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
            // Two transactions prove SKIP LOCKED and commit visibility using the real mapper SQL.
            try (var firstSession = sessions.openSession(false); var secondSession = sessions.openSession(false)) {
                var first = new MybatisPlusAsyncJobRepository(firstSession.getMapper(AsyncJobMapper.class), new tools.jackson.databind.json.JsonMapper(), deletion(store));
                var second = new MybatisPlusAsyncJobRepository(secondSession.getMapper(AsyncJobMapper.class), new tools.jackson.databind.json.JsonMapper(), deletion(store));
                var pending = first.claimQueuedTimedOut(now, 1);
                assertThat(pending).singleElement().satisfies(job -> {
                    assertThat(job.jobId()).isEqualTo(1001L);
                    assertThat(job.status()).isEqualTo(AsyncJobStatus.TIMEOUT);
                    assertThat(job.requestedBy().actorType()).isEqualTo(PrincipalType.SYSTEM);
                    assertThat(job.requestedBy().actorId()).isNull();
                    assertThat(job.attempts()).isZero();
                    assertThat(job.startedAt()).isNull();
                    assertThat(job.payload()).containsEntry("executionReference", "scheduled-trigger:77");
                });
                assertThat(second.claimQueuedTimedOut(now, 1)).singleElement().satisfies(job -> {
                    assertThat(job.jobId()).isEqualTo(1002L);
                    assertThat(job.tenantId()).isEqualTo(2L);
                    assertThat(job.sourceAppId()).isEqualTo(22L);
                    assertThat(job.status()).isEqualTo(AsyncJobStatus.TIMEOUT);
                    assertThat(job.attempts()).isEqualTo(1);
                });
                firstSession.commit();
                secondSession.commit();
                assertThat(first.claimQueuedTimedOut(now, 10)).isEmpty();
            }
            assertThat(jdbc.queryForList("select status from async_job order by job_id", String.class))
                    .containsExactly("TIMEOUT", "TIMEOUT", "PENDING");
            assertThat(jdbc.queryForList("select requested_by_id from async_job", Long.class)).containsOnlyNulls();
        }
    }

    @Test
    void delayedClaimsAndTimeoutRecoveryPreserveFencingAndRetryBudgetsInPostgres() throws Exception {
        try (var database = new PostgreSQLContainer("postgres:18-alpine")) {
            database.start();
            Store store = store(database);
            Instant now = Instant.parse("2026-09-07T09:00:00Z");
            Instant due = now.plusSeconds(3600);
            try (var session = store.sessions().openSession(true)) {
                var repository = new MybatisPlusAsyncJobRepository(session.getMapper(AsyncJobMapper.class), new tools.jackson.databind.json.JsonMapper(), deletion(store));
                var command = new SubmitAsyncJobCommand(8L, 88L, "deferred", "generic", "1", Map.of(),
                        2, "delayed-1", AsyncJobTriggerMode.THREAD, 0, Duration.ofSeconds(10), due, true);
                repository.insert(AsyncJob.create(command, 2001L, new AsyncJobRequester(PrincipalType.SYSTEM, null), null, now));
                assertThat(repository.claimById(2001L, due.minusNanos(1000))).isEmpty();
                assertThat(repository.claimQueuedTimedOut(due.minusSeconds(1), 10)).isEmpty();
                var stale = repository.claimById(2001L, due).orElseThrow();
                assertThat(repository.claimById(2001L, due)).isEmpty();
                assertThat(stale.timeoutAt()).isEqualTo(due.plusSeconds(10));
                assertThat(stale.retryOnTimeout()).isTrue();
                var recovered = repository.claimRunningTimedOut(due.plusSeconds(10), 1);
                assertThat(recovered).singleElement().satisfies(job -> {
                    assertThat(job.status()).isEqualTo(AsyncJobStatus.WAITING_RETRY);
                    assertThat(job.nextRunAt()).isEqualTo(due.plusSeconds(10));
                    assertThat(job.timeoutAt()).isEqualTo(due.plusSeconds(20));
                    assertThat(job.attempts()).isOne();
                    assertThat(job.finishedAt()).isNull();
                });
                assertThat(repository.claimRunningTimedOut(due.plusSeconds(10), 1)).isEmpty();
                var retry = repository.claimById(2001L, due.plusSeconds(10)).orElseThrow();
                assertThat(retry.attempts()).isEqualTo(2);
                var transition = new AsyncJobResultTransitionService(Clock.fixed(due.plusSeconds(11), ZoneOffset.UTC),
                        Duration.ofSeconds(1), AsyncHookDispatcher.noop());
                long oldVersion = stale.versionNo();
                transition.apply(stale, AsyncJobResult.success(Map.of("stale", true)));
                assertThat(repository.updateIfVersionMatches(stale, oldVersion)).isFalse();
                long retryVersion = retry.versionNo();
                transition.apply(retry, AsyncJobResult.rescheduleAt(due.plusSeconds(30), Map.of("batch", 1)));
                assertThat(repository.updateIfVersionMatches(retry, retryVersion)).isTrue();
                var saved = repository.findById(2001L).orElseThrow();
                assertThat(saved.retryBaselineAttempt()).isEqualTo(2);
                assertThat(saved.queuedTimeoutCount()).isZero();
                assertThat(saved.status()).isEqualTo(AsyncJobStatus.PENDING);
                assertThat(saved.timeoutAt()).isEqualTo(due.plusSeconds(40));
                assertThat(repository.claimById(2001L, due.plusSeconds(29))).isEmpty();
                assertThat(repository.claimById(2001L, due.plusSeconds(30))).isPresent();
                assertThat(repository.claimRunningTimedOut(due.plusSeconds(40), 1)).singleElement()
                        .satisfies(job -> assertThat(job.status()).isEqualTo(AsyncJobStatus.WAITING_RETRY));
                assertThat(repository.claimById(2001L, due.plusSeconds(40))).isPresent();
                assertThat(repository.claimRunningTimedOut(due.plusSeconds(50), 1)).singleElement().satisfies(job -> {
                    assertThat(job.status()).isEqualTo(AsyncJobStatus.TIMEOUT);
                    assertThat(job.attempts()).isEqualTo(4);
                    assertThat(job.retryBaselineAttempt()).isEqualTo(2);
                });
            }
        }
    }

    @Test
    void queueTimeoutRecoveryIsAtomicBoundedAndCancellationCannotReenterTheQueue() throws Exception {
        try (var database = new PostgreSQLContainer("postgres:18-alpine")) {
            database.start();
            Store store = store(database);
            Instant now = Instant.parse("2026-09-07T09:00:00Z");
            try (var session = store.sessions().openSession(true)) {
                var repository = new MybatisPlusAsyncJobRepository(session.getMapper(AsyncJobMapper.class), new tools.jackson.databind.json.JsonMapper(), deletion(store));
                for (long id = 3001; id <= 3005; id++) {
                    var command = new SubmitAsyncJobCommand(id, id + 10, "deferred", "generic", "1", Map.of(),
                            2, "queued-" + id, AsyncJobTriggerMode.SCHEDULED, 0, Duration.ofSeconds(10), null, id != 3004);
                    repository.insert(AsyncJob.create(command, id, AsyncJobRequester.system(), null, now));
                }
            }
            store.jdbc().update("update async_job set status='WAITING_RETRY' where job_id=3002");
            store.jdbc().update("update async_job set status='RUNNING', attempts=1, cancellation_requested_at=? where job_id=3003",
                    java.sql.Timestamp.from(now.plusSeconds(1)));
            store.jdbc().update("update async_job set status='CANCELLED', cancellation_requested_at=? where job_id=3005",
                    java.sql.Timestamp.from(now.plusSeconds(1)));
            try (var firstSession = store.sessions().openSession(false); var secondSession = store.sessions().openSession(false)) {
                var first = new MybatisPlusAsyncJobRepository(firstSession.getMapper(AsyncJobMapper.class), new tools.jackson.databind.json.JsonMapper(), deletion(store));
                var second = new MybatisPlusAsyncJobRepository(secondSession.getMapper(AsyncJobMapper.class), new tools.jackson.databind.json.JsonMapper(), deletion(store));
                assertThat(first.claimQueuedTimedOut(now.plusSeconds(10), 1)).singleElement().satisfies(job -> {
                    assertThat(job.jobId()).isEqualTo(3001L);
                    assertThat(job.status()).isEqualTo(AsyncJobStatus.WAITING_RETRY);
                    assertThat(job.attempts()).isZero();
                    assertThat(job.queuedTimeoutCount()).isOne();
                    assertThat(job.nextRunAt()).isEqualTo(now.plusSeconds(10));
                    assertThat(job.timeoutAt()).isEqualTo(now.plusSeconds(20));
                });
                assertThat(second.claimQueuedTimedOut(now.plusSeconds(10), 1)).singleElement().satisfies(job -> {
                    assertThat(job.jobId()).isEqualTo(3002L);
                    assertThat(job.tenantId()).isEqualTo(3002L);
                    assertThat(job.sourceAppId()).isEqualTo(3012L);
                    assertThat(job.status()).isEqualTo(AsyncJobStatus.WAITING_RETRY);
                });
                firstSession.commit();
                secondSession.commit();
            }
            try (var session = store.sessions().openSession(true)) {
                var repository = new MybatisPlusAsyncJobRepository(session.getMapper(AsyncJobMapper.class), new tools.jackson.databind.json.JsonMapper(), deletion(store));
                assertThat(repository.claimQueuedTimedOut(now.plusSeconds(10), 10)).singleElement().satisfies(job -> {
                    assertThat(job.jobId()).isEqualTo(3004L);
                    assertThat(job.status()).isEqualTo(AsyncJobStatus.TIMEOUT);
                    assertThat(job.attempts()).isZero();
                    assertThat(job.queuedTimeoutCount()).isZero();
                });
                assertThat(repository.claimRunningTimedOut(now.plusSeconds(10), 10)).singleElement()
                        .satisfies(job -> assertThat(job.status()).isEqualTo(AsyncJobStatus.CANCELLED));
                assertThat(repository.claimQueuedTimedOut(now.plusSeconds(20), 10)).hasSize(2).allSatisfy(job -> {
                    assertThat(job.status()).isEqualTo(AsyncJobStatus.TIMEOUT);
                    assertThat(job.attempts()).isZero();
                    assertThat(job.queuedTimeoutCount()).isEqualTo(2);
                });
                assertThat(repository.claimRunnable(now.plusSeconds(20), 10)).isEmpty();
                assertThat(repository.findById(3005L).orElseThrow().status()).isEqualTo(AsyncJobStatus.CANCELLED);
            }
        }
    }

    @Test
    void platformAndTwoAppsPersistClaimAndExecuteWithIndependentVisibleBoundaries() throws Exception {
        try (var database = new PostgreSQLContainer("postgres:18-alpine")) {
            database.start();
            Store store = store(database);
            Instant now = Instant.parse("2026-09-20T00:00:00Z");
            Clock clock = Clock.fixed(now, ZoneOffset.UTC);
            var ids = new AtomicLong(4000);
            try (var session = store.sessions().openSession(true)) {
                var repository = new MybatisPlusAsyncJobRepository(session.getMapper(AsyncJobMapper.class), new tools.jackson.databind.json.JsonMapper(), deletion(store));
                var service = new AsyncJobService(
                repository,
                ids::incrementAndGet,
                clock,
                io.saasforge.asynctask.port.AsyncJobTrigger.scheduled()
        );
                var platform = service.submit(new SubmitAsyncJobCommand(1L, null, "platform", "technical", "1",
                        Map.of("executionReference", "scheduled-trigger:1"), 1, "platform", AsyncJobTriggerMode.SCHEDULED,
                        1, Duration.ofSeconds(10), null, false, ExecutionScope.PLATFORM));
                var firstApp = service.submit(new SubmitAsyncJobCommand(1L, 11L, "app", "technical", "1", Map.of(), 1));
                var secondApp = service.submit(new SubmitAsyncJobCommand(1L, 22L, "app", "technical", "1", Map.of(), 1));
                assertThat(repository.findById(1L, 11L, platform.jobId())).isEmpty();
                assertThat(repository.findById(1L, 22L, firstApp.jobId())).isEmpty();
                assertThat(repository.findById(1L, 11L, secondApp.jobId())).isEmpty();
                assertThat(repository.findPlatformById(firstApp.jobId())).isEmpty();
                assertThatThrownBy(() -> repository.findById(1L, null, platform.jobId())).isInstanceOf(NullPointerException.class);
                var query = new AsyncJobPageQuery(1L, 11L, Set.of(), null, null, null,
                        null, null, null, null, null, 1, 20);
                assertThat(repository.page(query).items()).extracting(AsyncJob::jobId).containsExactly(firstApp.jobId());
                var summaries = repository.pageVisibleSummaries(query);
                assertThat(summaries.total()).isEqualTo(2);
                assertThat(summaries.items()).extracting(item -> item.jobId())
                        .containsExactlyInAnyOrder(firstApp.jobId(), platform.jobId());
                assertThat(repository.pageVisibleSummaries(new AsyncJobPageQuery(1L, 22L, Set.of(), null, null, null,
                        null, null, null, null, null, 1, 20)).items()).extracting(item -> item.jobId())
                        .containsExactlyInAnyOrder(secondApp.jobId(), platform.jobId());
                assertThat(repository.pageVisibleSummaries(new AsyncJobPageQuery(2L, 11L, Set.of(), null, null, null,
                        null, null, null, null, null, 1, 20)).items()).isEmpty();
                assertThat(repository.pageVisible(query).items()).extracting(AsyncJob::jobId)
                        .containsExactlyInAnyOrder(firstApp.jobId(), platform.jobId());
                assertThat(repository.pageVisible(new AsyncJobPageQuery(1L, 22L, Set.of(), null, null, null,
                        null, null, null, null, null, 1, 20)).items()).extracting(AsyncJob::jobId)
                        .containsExactlyInAnyOrder(secondApp.jobId(), platform.jobId());
                assertThat(repository.pageVisible(new AsyncJobPageQuery(2L, 11L, Set.of(), null, null, null,
                        null, null, null, null, null, 1, 20)).items()).isEmpty();
                var claimed = repository.claimRunnable(now, 1);
                assertThat(claimed).singleElement().satisfies(job -> {
                    assertThat(job.jobId()).isEqualTo(platform.jobId());
                    assertThat(job.executionScope()).isEqualTo(ExecutionScope.PLATFORM);
                    assertThat(job.sourceAppId()).isNull();
                    assertThat(job.requestedBy().actorId()).isNull();
                });
                assertThat(repository.claimRunningTimedOut(now.plusSeconds(10), 1)).singleElement()
                        .satisfies(job -> assertThat(job.executionScope()).isEqualTo(ExecutionScope.PLATFORM));
                new AsyncJobControlService(repository, clock, AsyncJobTrigger.scheduled()).retryPlatform(platform.jobId());
                var handler = new AsyncJobHandler() {
                    public String jobType() { return "platform"; }
                    public boolean supportsExecutionScope(ExecutionScope scope) { return scope == ExecutionScope.PLATFORM; }
                    public AsyncJobResult handle(AsyncJob job) { return AsyncJobResult.success(Map.of("executed", true)); }
                };
                assertThat(new AsyncJobWorker(repository, List.of(handler), clock, Duration.ofSeconds(1))
                        .runById(platform.jobId())).isTrue();
                assertThat(repository.findPlatformById(platform.jobId()).orElseThrow().status()).isEqualTo(AsyncJobStatus.SUCCEEDED);
                assertThat(store.jdbc().queryForObject("select execution_scope from async_job where job_id=?",
                        String.class, platform.jobId())).isEqualTo("PLATFORM");
                assertThat(store.jdbc().queryForObject("select source_app_id from async_job where job_id=?",
                        Long.class, platform.jobId())).isNull();
            }
        }
    }

    @Test
    void idempotencyIsIndependentForTwoAppsAndPlatformInTheSameTenant() throws Exception {
        try (var database = new PostgreSQLContainer("postgres:18-alpine")) {
            database.start();
            Store store = store(database);
            Instant now = Instant.parse("2026-10-01T00:00:00Z");
            var repository = new MybatisPlusAsyncJobRepository(
                    new org.mybatis.spring.SqlSessionTemplate(store.sessions()).getMapper(AsyncJobMapper.class),
                    new tools.jackson.databind.json.JsonMapper(), deletion(store));
            var ids = new AtomicLong(5000);
            var service = new AsyncJobService(
                repository,
                ids::incrementAndGet,
                Clock.fixed(now, ZoneOffset.UTC),
                new io.saasforge.asynctask.adapter.trigger.MqAsyncJobTrigger(job -> { })
        );
            var firstCommand = new SubmitAsyncJobCommand(1L, 11L, "generic", "technical", "1", Map.of(),
                    1, "shared-key", AsyncJobTriggerMode.MQ, 0, null, null, false, ExecutionScope.APP);
            var secondCommand = new SubmitAsyncJobCommand(1L, 22L, "generic", "technical", "1", Map.of(),
                    1, "shared-key", AsyncJobTriggerMode.MQ, 0, null, null, false, ExecutionScope.APP);
            var platformCommand = new SubmitAsyncJobCommand(1L, null, "generic", "technical", "1", Map.of(),
                    1, "shared-key", AsyncJobTriggerMode.MQ, 0, null, null, false, ExecutionScope.PLATFORM);
            var first = service.submitOrGet(firstCommand);
            var second = service.submitOrGet(secondCommand);
            var platform = service.submitOrGet(platformCommand);
            assertThat(Set.of(first.jobId(), second.jobId(), platform.jobId())).hasSize(3);
            assertThat(service.submitOrGet(firstCommand).jobId()).isEqualTo(first.jobId());
            assertThat(service.submitOrGet(secondCommand).jobId()).isEqualTo(second.jobId());
            assertThat(service.submitOrGet(platformCommand).jobId()).isEqualTo(platform.jobId());
            assertThat(platform.executionScope()).isEqualTo(ExecutionScope.PLATFORM);
            assertThat(platform.sourceAppId()).isNull();
            assertThat(platform.triggerMode()).isEqualTo(AsyncJobTriggerMode.MQ);
            assertThat(store.jdbc().queryForObject("select count(*) from async_job where idempotency_key='shared-key'", Long.class))
                    .isEqualTo(3L);
            assertThatThrownBy(() -> repository.insert(AsyncJob.create(firstCommand, 5100L,
                    AsyncJobRequester.system(), null, now))).isInstanceOf(org.springframework.dao.DuplicateKeyException.class);
            assertThatThrownBy(() -> repository.insert(AsyncJob.create(platformCommand, 5101L,
                    AsyncJobRequester.system(), null, now))).isInstanceOf(org.springframework.dao.DuplicateKeyException.class);
        }
    }

    private record Store(JdbcTemplate jdbc, SqlSessionFactory sessions) { }

    private static Store store(PostgreSQLContainer database) throws Exception {
            var source = new DriverManagerDataSource(database.getJdbcUrl(), database.getUsername(), database.getPassword());
            JdbcTemplate jdbc = new JdbcTemplate(source);
            io.saasforge.testsupport.PlatformSchemaFixture.initialize(source);
            io.saasforge.testsupport.PlatformSchemaFixture.seedScope(source, 11L, 1L);
            io.saasforge.testsupport.PlatformSchemaFixture.seedScope(source, 22L, 2L);
            io.saasforge.testsupport.PlatformSchemaFixture.seedScope(source, 88L, 8L);
            for (long id = 3001; id <= 3005; id++) {
                io.saasforge.testsupport.PlatformSchemaFixture.seedScope(source, id + 10, id);
            }

            MybatisConfiguration configuration = new MybatisConfiguration();
            var pagination = new MybatisPlusInterceptor();
            pagination.addInnerInterceptor(new PaginationInnerInterceptor(DbType.POSTGRE_SQL));
            configuration.addInterceptor(pagination);
            configuration.addMapper(AsyncJobMapper.class);
            MybatisSqlSessionFactoryBean factory = new MybatisSqlSessionFactoryBean();
            factory.setDataSource(source);
            factory.setConfiguration(configuration);
            var sessions = factory.getObject();
            return new Store(jdbc, sessions);
    }

    private static AsyncJob job(Long id, Long tenantId, Long appId, Instant createdAt) {
        return AsyncJob.create(tenantId, appId, id, new AsyncJobRequester(PrincipalType.SYSTEM, null),
                "technical_job", "technical_process", "process-1", Map.of("executionReference", "scheduled-trigger:77"),
                3, "idempotency-" + id, AsyncJobTriggerMode.SCHEDULED, 0, Duration.ofSeconds(5), "trace-77", createdAt);
    }
    private static MybatisAsyncJobDeletion deletion(Store store) {
        var mapper = new org.mybatis.spring.SqlSessionTemplate(store.sessions()).getMapper(AsyncJobMapper.class);
        return new MybatisAsyncJobDeletion(mapper,
                new org.springframework.jdbc.datasource.DataSourceTransactionManager(store.jdbc().getDataSource()), List.of());
    }

}
