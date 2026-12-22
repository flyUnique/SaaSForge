package io.saasforge.asynctask.adapter.retention;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.spring.MybatisSqlSessionFactoryBean;
import io.saasforge.asynctask.adapter.persistence.mybatis.job.AsyncJobMapper;
import io.saasforge.asynctask.adapter.persistence.mybatis.job.MybatisAsyncJobDeletion;
import io.saasforge.retention.core.RetentionAction;
import io.saasforge.retention.core.RetentionCandidate;
import io.saasforge.retention.core.RetentionCleanupContext;
import io.saasforge.retention.core.RetentionMutationResult;
import io.saasforge.retention.core.RetentionResourceScope;
import io.saasforge.security.ExecutionScope;
import io.saasforge.testsupport.PlatformSchemaFixture;
import org.apache.ibatis.session.SqlSessionFactory;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

@Testcontainers(disabledWithoutDocker = true)
class AsyncJobDeleteOnlyRetentionPostgresTest {

    private static final Instant NOW = Instant.parse("2026-10-16T00:00:00Z");
    private static final Long CURRENT_JOB_ID = 991L;

    @Container
    private static final PostgreSQLContainer DATABASE = new PostgreSQLContainer("postgres:18-alpine");

    private static JdbcTemplate jdbc;
    private static SqlSessionFactory sessions;
    private static org.springframework.transaction.support.TransactionTemplate transaction;

    @BeforeAll
    static void initialize() throws Exception {
        var source = new DriverManagerDataSource(DATABASE.getJdbcUrl(), DATABASE.getUsername(), DATABASE.getPassword());
        PlatformSchemaFixture.initialize(source);
        PlatformSchemaFixture.seedScope(source, 2L, 2L);
        PlatformSchemaFixture.seedScope(source, 3L, 1L);
        jdbc = new JdbcTemplate(source);
        transaction = new org.springframework.transaction.support.TransactionTemplate(
                new org.springframework.jdbc.datasource.DataSourceTransactionManager(source));
        var configuration = new MybatisConfiguration();
        configuration.addMapper(AsyncJobMapper.class);
        var factory = new MybatisSqlSessionFactoryBean();
        factory.setDataSource(source);
        factory.setConfiguration(configuration);
        sessions = factory.getObject();
    }

    @BeforeEach
    void clearJobs() {
        jdbc.update("delete from async_job");
    }

    @Test
    void successDeletionKeepsBodiesUntilNinetyDaysAndProtectsCurrentActiveAndOtherScopes() {
        Instant cutoff = NOW.minusSeconds(90L * 86400);
        seed(11L, "SUCCEEDED", 1L, 1L, cutoff);
        seed(12L, "CANCELLED", 1L, 1L, cutoff.minusSeconds(1));
        seed(13L, "SUCCEEDED", 1L, 1L, cutoff.plusSeconds(1));
        seed(14L, "FAILED", 1L, 1L, cutoff.minusSeconds(1));
        seed(15L, "RUNNING", 1L, 1L, cutoff.minusSeconds(1));
        seed(CURRENT_JOB_ID, "SUCCEEDED", 1L, 1L, cutoff);
        seed(16L, "SUCCEEDED", 1L, 3L, cutoff);
        seed(17L, "SUCCEEDED", 2L, 2L, cutoff);
        seed(18L, "SUCCEEDED", 1L, null, cutoff);
        transaction.executeWithoutResult(status -> {
            var session = new org.mybatis.spring.SqlSessionTemplate(sessions);
            var contributor = new AsyncJobRetentionContributor(session.getMapper(AsyncJobMapper.class), false, ExecutionScope.APP, new MybatisAsyncJobDeletion(session.getMapper(AsyncJobMapper.class), transaction.getTransactionManager(), List.of()));
            var context = context(1L, 1L, cutoff, RetentionResourceScope.APP);
            assertThat(contributor.findCandidates(context, null, 50).candidates())
                    .extracting(RetentionCandidate::resourceId).containsExactly(12L, 11L);
            assertThat(jdbc.queryForObject("select payload::text from async_job where job_id = 11", String.class))
                    .contains("body");
            assertThat(contributor.apply(context, RetentionAction.DELETE,
                    List.of(11L, 12L, 13L, 14L, 15L, 16L, 17L, 18L, CURRENT_JOB_ID)))
                    .isEqualTo(RetentionMutationResult.deleted(2));
        });
        assertThat(jdbc.queryForList("select job_id from async_job order by job_id", Long.class))
                .containsExactly(13L, 14L, 15L, 16L, 17L, 18L, CURRENT_JOB_ID);
        assertThat(jdbc.queryForObject("select count(*) from async_job where payload <> '{}'::jsonb and result_payload <> '{}'::jsonb and steps_payload <> '[]'::jsonb", Long.class))
                .isEqualTo(7);
    }

    @Test
    void failureDeletionUsesThreeHundredSixtyFiveDaysWithoutAnEarlierBodyErasure() {
        Instant cutoff = NOW.minusSeconds(365L * 86400);
        seed(21L, "FAILED", 1L, 1L, cutoff);
        seed(22L, "TIMEOUT", 1L, 1L, cutoff.minusSeconds(1));
        seed(23L, "FAILED", 1L, 1L, cutoff.plusSeconds(1));
        seed(24L, "WAITING_RETRY", 1L, 1L, cutoff.minusSeconds(1));
        transaction.executeWithoutResult(status -> {
            var session = new org.mybatis.spring.SqlSessionTemplate(sessions);
            var contributor = new AsyncJobRetentionContributor(session.getMapper(AsyncJobMapper.class), true, ExecutionScope.APP, new MybatisAsyncJobDeletion(session.getMapper(AsyncJobMapper.class), transaction.getTransactionManager(), List.of()));
            var context = context(1L, 1L, cutoff, RetentionResourceScope.APP);
            assertThat(contributor.findCandidates(context, null, 50).candidates())
                    .extracting(RetentionCandidate::resourceId).containsExactly(22L, 21L);
            assertThat(contributor.apply(context, RetentionAction.DELETE, List.of(21L, 22L, 23L, 24L)))
                    .isEqualTo(RetentionMutationResult.deleted(2));
        });
        assertThat(jdbc.queryForList("select job_id from async_job order by job_id", Long.class))
                .containsExactly(23L, 24L);
        assertThat(jdbc.queryForObject("select last_error from async_job where job_id = 23", String.class))
                .isEqualTo("retained failure");
    }

    @Test
    void platformDeletionDoesNotClaimAppJobsOrTenantAppAuthorization() {
        Instant cutoff = NOW.minusSeconds(90L * 86400);
        seed(31L, "SUCCEEDED", 1L, null, cutoff);
        seed(32L, "SUCCEEDED", 1L, 1L, cutoff);
        transaction.executeWithoutResult(status -> {
            var session = new org.mybatis.spring.SqlSessionTemplate(sessions);
            var contributor = new AsyncJobRetentionContributor(session.getMapper(AsyncJobMapper.class), false, ExecutionScope.PLATFORM, new MybatisAsyncJobDeletion(session.getMapper(AsyncJobMapper.class), transaction.getTransactionManager(), List.of()));
            var context = context(1L, null, cutoff, RetentionResourceScope.TENANT);
            assertThat(contributor.resourceTargetCode()).isEqualTo("async-job-platform");
            assertThat(contributor.findCandidates(context, null, 50).candidates())
                    .extracting(RetentionCandidate::resourceId).containsExactly(31L);
            assertThat(contributor.apply(context, RetentionAction.DELETE, List.of(31L, 32L)))
                    .isEqualTo(RetentionMutationResult.deleted(1));
        });
        assertThat(jdbc.queryForList("select job_id from async_job", Long.class)).containsExactly(32L);
    }

    private static RetentionCleanupContext context(Long tenantId, Long appId, Instant cutoff, RetentionResourceScope scope) {
        return new RetentionCleanupContext(tenantId, appId, CURRENT_JOB_ID, NOW, cutoff, false, scope);
    }

    private static void seed(Long id, String status, Long tenantId, Long appId, Instant finishedAt) {
        jdbc.update("""
                insert into async_job (job_id, tenant_id, source_app_id, execution_scope,
                    job_type, biz_type, biz_id, trigger_mode, status, payload, result_payload, steps_payload,
                    max_attempts, next_run_at, finished_at, requested_by_type, created_at, updated_at,
                    last_error, progress_description)
                values (?, ?, ?, ?, 'retention-regression', 'technical-process', ?, 'SCHEDULED', ?,
                    '{"body":"retained input"}'::jsonb, '{"body":"retained output"}'::jsonb,
                    '[{"body":"retained step"}]'::jsonb, 1, ?, ?, 'SYSTEM', ?, ?, 'retained failure', 'retained progress')
                """, id, tenantId, appId, appId == null ? "PLATFORM" : "APP", id.toString(), status,
                Timestamp.from(finishedAt), Timestamp.from(finishedAt), Timestamp.from(finishedAt), Timestamp.from(finishedAt));
    }
}
