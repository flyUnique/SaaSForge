package io.saasforge.app.credential.httpprovider;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.MybatisSqlSessionFactoryBuilder;
import io.saasforge.ai.application.AiHttpProviderAttempt;
import io.saasforge.ai.core.AiModelProfile;
import io.saasforge.ai.port.AiModelProfileRegistry;
import io.saasforge.asynctask.adapter.persistence.mybatis.job.AsyncJobMapper;
import io.saasforge.asynctask.adapter.persistence.mybatis.job.MybatisAsyncJobDeletion;
import io.saasforge.asynctask.adapter.persistence.mybatis.job.MybatisPlusAsyncJobRepository;
import io.saasforge.asynctask.core.AsyncJobService;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.asynctask.core.SubmitAsyncJobCommand;
import io.saasforge.asynctask.port.AsyncJobTrigger;
import io.saasforge.common.http.ProviderHttpCredentials;
import io.saasforge.credential.core.service.CredentialException;
import io.saasforge.fileparsing.application.request.FileParseRequestSubmissionService;
import io.saasforge.fileparsing.application.scheduling.FileParseHttpProviderAttempt;
import io.saasforge.fileparsing.application.scheduling.FileParseResourceContext;
import io.saasforge.fileparsing.application.scheduling.FileParseResourcePermit;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.security.ExecutionScope;
import io.saasforge.testsupport.PlatformSchemaFixture;
import org.apache.ibatis.mapping.Environment;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.mybatis.spring.transaction.SpringManagedTransactionFactory;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@Testcontainers(disabledWithoutDocker = true)
class HttpProviderFormalAiLockOrderPostgresTest {
    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");
    private static final Long TENANT = 7L;
    private static final Long APP = 10L;
    private static final Long REQUEST = 100L;
    private static final String PROVIDER = "fixture-ai";
    private static final String PROFILE = "fixture-profile";
    private static final String MODEL = "fixture-model";

    @Test
    void formalAiWaitsForRequestBeforeLockingJobAndRechecksCancellation() throws Exception {
        var source = new DriverManagerDataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
        Flyway.configure().dataSource(source).locations("classpath:db/migration").load().migrate();
        PlatformSchemaFixture.seedScope(source, APP, TENANT);
        var jdbc = new JdbcTemplate(source);
        var dispatchJdbc = spy(new JdbcTemplate(source));
        var manager = new DataSourceTransactionManager(source);
        var transactions = new TransactionTemplate(manager);
        var configuration = new MybatisConfiguration();
        configuration.setMapUnderscoreToCamelCase(true);
        configuration.setEnvironment(new Environment("formal-ai-lock", new SpringManagedTransactionFactory(), source));
        configuration.addMapper(AsyncJobMapper.class);
        var sql = new SqlSessionTemplate(new MybatisSqlSessionFactoryBuilder().build(configuration));
        var mapper = sql.getMapper(AsyncJobMapper.class);
        var jobs = new MybatisPlusAsyncJobRepository(mapper, new JsonMapper(), new MybatisAsyncJobDeletion(mapper, manager, List.of()));
        var clock = Clock.systemUTC();
        var service = new AsyncJobService(jobs, () -> 800L, clock, AsyncJobTrigger.scheduled());
        var submitted = service.submit(new SubmitAsyncJobCommand(TENANT, APP, FileParseRequestSubmissionService.JOB_TYPE,
                "FILE_PARSE_REQUEST", REQUEST.toString(), Map.of("requestId", REQUEST.toString()), 1, "formal-ai-job",
                AsyncJobTriggerMode.SCHEDULED, 0, Duration.ofMinutes(2)));
        var job = jobs.claimById(submitted.jobId(), clock.instant()).orElseThrow();
        jdbc.update("""
                insert into file_parse_request(id,tenant_id,source_app_id,profile_id,profile_version_id,profile_code,
                    business_handler_code,input_file_code,input_digest,biz_type,biz_id,async_job_id,idempotency_key,status,
                    requested_by_type,requested_by_id,created_at,version_no,current_stage_code)
                values (?,?,?,499,500,'profile','handler','fixture-file',?,'TEST','fixture',?,'request','PROCESSING',
                    'SYS_USER',8,clock_timestamp(),0,'EXTRACT')
                """, REQUEST, TENANT, APP, "a".repeat(64), job.jobId());
        var profiles = mock(AiModelProfileRegistry.class);
        var model = mock(AiModelProfile.class);
        when(profiles.resolve(APP, PROFILE)).thenReturn(model);
        when(model.providerCode()).thenReturn(PROVIDER);
        var beans = new StaticListableBeanFactory(Map.of("profiles", profiles));
        var executions = new HttpProviderExecutions(dispatchJdbc, null, jobs, null, null, null, clock,
                beans.getBeanProvider(AiModelProfileRegistry.class), null, null, null, null, null, null, null, null, null);
        var request = formalAiRequest(job.jobId(), job.attempts(), job.timeoutAt());

        try (var worker = Executors.newSingleThreadExecutor()) {
            var dispatchPid = new AtomicInteger();
            var dispatch = transactions.execute(status -> {
                // File storage already owns this request when it moves on to its Job fence.
                int filePid = jdbc.queryForObject("select pg_backend_pid()", Integer.class);
                assertThat(jdbc.queryForObject("""
                        select id from file_parse_request where id=? and tenant_id=? and source_app_id=? for update
                        """, Long.class, REQUEST, TENANT, APP)).isEqualTo(REQUEST);
                var pending = worker.submit(() -> transactions.execute(dispatchStatus -> {
                    jdbc.execute("set local lock_timeout='15s'");
                    dispatchPid.set(jdbc.queryForObject("select pg_backend_pid()", Integer.class));
                    return executions.lock(request);
                }));
                await().atMost(Duration.ofSeconds(5)).untilAsserted(() -> {
                    assertThat(pending.isDone()).isFalse();
                    assertThat(jdbc.queryForObject("select ?=any(pg_blocking_pids(?))", Boolean.class, filePid, dispatchPid.get()))
                            .as("formal AI dispatch is blocked by the File transaction").isTrue();
                });
                assertThat(jdbc.queryForObject("""
                        select job_id from async_job where job_id=? and tenant_id=? and source_app_id=?
                            and execution_scope='APP' for update nowait
                        """, Long.class, job.jobId(), TENANT, APP)).isEqualTo(job.jobId());
                var locked = jobs.lockById(ExecutionScope.APP, TENANT, APP, job.jobId()).orElseThrow();
                long version = locked.versionNo();
                locked.requestCancellation(clock.instant());
                assertThat(jobs.updateIfVersionMatches(locked, version)).isTrue();
                return pending;
            });

            assertThatThrownBy(() -> dispatch.get(10, TimeUnit.SECONDS))
                    .hasCauseInstanceOf(CredentialException.class)
                    .hasRootCauseMessage("HTTP_PROVIDER_EXECUTION_DENIED");
            verify(dispatchJdbc, never()).query(contains("from file_parse_resource_lease"),
                    org.mockito.ArgumentMatchers.<RowMapper<Instant>>any(), any(Object[].class));
        }
    }

    private static ProviderHttpCredentials.Request formalAiRequest(Long jobId, int attempt, Instant deadline) {
        var context = new FileParseResourceContext(TENANT, APP, REQUEST, jobId, "fixture-ai-extract");
        var permit = new FileParseResourcePermit(50L, 60L, context, "fixture-token", deadline, deadline);
        var file = mock(FileParseHttpProviderAttempt.class);
        when(file.tenantId()).thenReturn(TENANT);
        when(file.sourceAppId()).thenReturn(APP);
        when(file.deadline()).thenReturn(deadline);
        when(file.permit()).thenReturn(permit);
        when(file.kind()).thenReturn("ai");
        when(file.provider()).thenReturn(PROVIDER);
        when(file.profile()).thenReturn(PROFILE);
        when(file.target()).thenReturn(MODEL);
        when(file.jobAttempt()).thenReturn(attempt);
        var ai = mock(AiHttpProviderAttempt.class);
        when(ai.tenantId()).thenReturn(TENANT);
        when(ai.sourceAppId()).thenReturn(APP);
        when(ai.deadline()).thenReturn(deadline);
        when(ai.invocationId()).thenReturn(900L);
        when(ai.attemptNo()).thenReturn(1);
        when(ai.owner()).thenReturn(file);
        var route = new ProviderHttpCredentials.Route(1L, 1L, MetadataOwner.tenant(APP, TENANT),
                ProviderHttpCredentials.Protocol.OPENAI_COMPATIBLE, PROVIDER, URI.create("https://example.test/chat"));
        return new ProviderHttpCredentials.Request(route, ai, ProviderHttpCredentials.Operation.AI_GENERATE,
                PROFILE, MODEL, Duration.ofSeconds(30));
    }
}
