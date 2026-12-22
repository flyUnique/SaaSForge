package io.saasforge.fileparsing.adapter.retention;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.spring.MybatisSqlSessionFactoryBean;
import io.saasforge.asynctask.adapter.retention.AsyncJobRetentionContributor;
import io.saasforge.asynctask.core.AsyncJobControlService;
import io.saasforge.asynctask.core.AsyncJobNotFoundException;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.asynctask.port.AsyncJobTrigger;
import io.saasforge.asynctask.autoconfigure.AsyncTaskPersistenceAutoConfiguration;
import io.saasforge.fileparsing.autoconfigure.FileParsingPersistenceAutoConfiguration;
import io.saasforge.fileparsing.core.payload.FileParsePayloadJsonCodec;
import io.saasforge.retention.core.RetentionAction;
import io.saasforge.retention.core.RetentionCleanupContext;
import io.saasforge.retention.core.RetentionMutationResult;
import io.saasforge.retention.core.RetentionResourceScope;
import io.saasforge.retention.port.RetentionReferenceGuard;
import io.saasforge.testsupport.PlatformSchemaFixture;
import org.apache.ibatis.session.SqlSessionFactory;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.ObjectMapper;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Testcontainers
class FileParseAsyncJobRetentionPostgresTest {
    @Container
    static final PostgreSQLContainer DATABASE = new PostgreSQLContainer("postgres:18-alpine");
    private static final Instant NOW = Instant.parse("2026-10-22T00:00:00Z");
    private static final Instant CUTOFF = NOW.minusSeconds(90L * 86400);
    private static final Long CURRENT_JOB = 991L;
    private static JdbcTemplate jdbc;
    private static SqlSessionFactory sessions;
    private static TransactionTemplate transaction;

    @BeforeAll
    static void initialize() throws Exception {
        var source = new DriverManagerDataSource(DATABASE.getJdbcUrl(), DATABASE.getUsername(), DATABASE.getPassword());
        PlatformSchemaFixture.initialize(source);
        PlatformSchemaFixture.seedScope(source, 2L, 1L);
        PlatformSchemaFixture.seedScope(source, 1L, 2L);
        jdbc = new JdbcTemplate(source);
        transaction = new TransactionTemplate(new DataSourceTransactionManager(source));
        var configuration = new MybatisConfiguration();
        configuration.setMapUnderscoreToCamelCase(true);
        var factory = new MybatisSqlSessionFactoryBean();
        factory.setDataSource(source);
        factory.setConfiguration(configuration);
        sessions = factory.getObject();
    }

    @BeforeEach
    void clear() {
        jdbc.execute("truncate file_parse_submission_item, file_parse_submission_batch, async_job");
    }

    private ApplicationContextRunner runner() {
        return new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(AsyncTaskPersistenceAutoConfiguration.class,
                        FileParsingPersistenceAutoConfiguration.class))
                .withBean(SqlSessionFactory.class, () -> sessions)
                .withBean(org.springframework.transaction.PlatformTransactionManager.class, transaction::getTransactionManager)
                .withBean(ObjectMapper.class, ObjectMapper::new)
                .withBean(FileParsePayloadJsonCodec.class, () -> new FileParsePayloadJsonCodec(new ObjectMapper()));
    }

    @Test
    void registeredCleanupDetachesOnlyDeletedJobsInTheirExactAppAndTenant() {
        seed(11L, 1L, 1L, "SUCCEEDED", CUTOFF, false);
        seed(12L, 1L, 2L, "SUCCEEDED", CUTOFF, false);
        seed(13L, 2L, 1L, "SUCCEEDED", CUTOFF, false);
        seed(14L, 1L, 1L, "RUNNING", CUTOFF, false);
        seed(15L, 1L, 1L, "SUCCEEDED", CUTOFF.plusSeconds(1), false);
        seed(16L, 1L, 1L, "FAILED", CUTOFF, false);
        seed(CURRENT_JOB, 1L, 1L, "SUCCEEDED", CUTOFF, false);
        runner().run(context -> {
            assertThat(context).hasNotFailed();
            var cleanup = context.getBean("asyncJobRetentionContributor", AsyncJobRetentionContributor.class);
            assertThat(transaction.<RetentionMutationResult>execute(status -> cleanup.apply(context(), RetentionAction.DELETE,
                    List.of(11L, 12L, 13L, 14L, 15L, 16L, CURRENT_JOB))))
                    .isEqualTo(RetentionMutationResult.deleted(1));
        });
        assertThat(jdbc.queryForObject("select async_job_id from file_parse_submission_item where id=11", Long.class)).isNull();
        assertThat(jdbc.queryForObject("select version_no from file_parse_submission_item where id=11", Long.class)).isEqualTo(1L);
        assertThat(jdbc.queryForList("select async_job_id from file_parse_submission_item where id<>11 order by id", Long.class))
                .containsExactly(12L, 13L, 14L, 15L, 16L, CURRENT_JOB);
        assertThat(jdbc.queryForList("select job_id from async_job order by job_id", Long.class))
                .containsExactly(12L, 13L, 14L, 15L, 16L, CURRENT_JOB);
        assertThat(jdbc.queryForObject("select error_summary from file_parse_submission_item where id=11", String.class))
                .isEqualTo("retained submission result");
    }

    @Test
    void cleanupRollsBackDetachedReferencesAndDeletedJobsTogether() {
        seed(21L, 1L, 1L, "SUCCEEDED", CUTOFF, false);
        runner().run(context -> {
            assertThat(context).hasNotFailed();
            var cleanup = context.getBean("asyncJobRetentionContributor", AsyncJobRetentionContributor.class);
            assertThatThrownBy(() -> transaction.executeWithoutResult(status -> {
                assertThat(cleanup.apply(context(), RetentionAction.DELETE, List.of(21L)))
                        .isEqualTo(RetentionMutationResult.deleted(1));
                assertThat(jdbc.queryForObject("select async_job_id from file_parse_submission_item where id=21", Long.class)).isNull();
                throw new IllegalStateException("cleanup rollback");
            })).isInstanceOf(IllegalStateException.class).hasMessage("cleanup rollback");
        });
        assertThat(jdbc.queryForObject("select async_job_id from file_parse_submission_item where id=21", Long.class)).isEqualTo(21L);
        assertThat(jdbc.queryForObject("select count(*) from async_job where job_id=21", Long.class)).isEqualTo(1L);
        assertThat(jdbc.queryForObject("select version_no from file_parse_submission_item where id=21", Long.class)).isZero();
    }

    @Test
    void acceptedSubmissionReferencesRemainProtectedByGuardAndDirectCleanupRecheck() {
        seed(31L, 1L, 1L, "SUCCEEDED", CUTOFF, true);
        seed(32L, 1L, 1L, "SUCCEEDED", CUTOFF, false);
        seed(33L, 2L, 1L, "SUCCEEDED", CUTOFF, true);
        runner().run(context -> {
            assertThat(context).hasNotFailed();
            Set<Long> blocked = context.getBeansOfType(RetentionReferenceGuard.class).values().stream()
                    .filter(guard -> guard.supports("async-job"))
                    .flatMap(guard -> guard.blockedResourceIds(1L, Set.of(31L, 32L, 33L), NOW).stream())
                    .collect(java.util.stream.Collectors.toSet());
            assertThat(blocked).containsExactly(31L);
            var cleanup = context.getBean("asyncJobRetentionContributor", AsyncJobRetentionContributor.class);
            assertThatThrownBy(() -> transaction.executeWithoutResult(status ->
                    cleanup.apply(context(), RetentionAction.DELETE, List.of(31L, 32L))))
                    .isInstanceOf(IllegalStateException.class);
        });
        assertThat(jdbc.queryForList("select async_job_id from file_parse_submission_item order by id", Long.class))
                .containsExactly(31L, 32L, 33L);
        assertThat(jdbc.queryForObject("select count(*) from async_job", Long.class)).isEqualTo(3L);
    }

    @Test
    void platformCleanupDoesNotDetachAppSubmissionReferences() {
        seed(41L, 1L, 1L, "SUCCEEDED", CUTOFF, false);
        jdbc.update("update async_job set execution_scope='PLATFORM', source_app_id=null where job_id=41");
        runner().run(context -> {
            assertThat(context).hasNotFailed();
            var cleanup = context.getBean("asyncJobPlatformRetentionContributor", AsyncJobRetentionContributor.class);
            var platform = new RetentionCleanupContext(1L, null, CURRENT_JOB, NOW, CUTOFF, false, RetentionResourceScope.TENANT);
            assertThat(transaction.<RetentionMutationResult>execute(status -> cleanup.apply(platform, RetentionAction.DELETE, List.of(41L))))
                    .isEqualTo(RetentionMutationResult.deleted(1));
        });
        assertThat(jdbc.queryForObject("select async_job_id from file_parse_submission_item where id=41", Long.class)).isEqualTo(41L);
    }

    @Test
    void directControlDeletionCleansNullableReferenceWithoutCallerTransactionAndUsesExactScope() {
        seed(51L, 1L, 1L, "SUCCEEDED", CUTOFF, false);
        seed(52L, 1L, 2L, "SUCCEEDED", CUTOFF, false);
        seed(53L, 2L, 1L, "SUCCEEDED", CUTOFF, false);
        seed(54L, 1L, 1L, "RUNNING", CUTOFF, false);
        runner().run(context -> {
            assertThat(context).hasNotFailed();
            var control = control(context.getBean(AsyncJobRepository.class));
            assertThatThrownBy(() -> control.deleteTerminal(1L, 1L, 52L)).isInstanceOf(AsyncJobNotFoundException.class);
            assertThatThrownBy(() -> control.deleteTerminal(1L, 1L, 53L)).isInstanceOf(AsyncJobNotFoundException.class);
            assertThatThrownBy(() -> control.deleteTerminal(1L, 1L, 54L)).isInstanceOf(IllegalStateException.class);
            assertThat(control.deleteTerminal(1L, 1L, 51L)).isTrue();
        });
        assertThat(jdbc.queryForObject("select async_job_id from file_parse_submission_item where id=51", Long.class)).isNull();
        assertThat(jdbc.queryForObject("select version_no from file_parse_submission_item where id=51", Long.class)).isEqualTo(1L);
        assertThat(jdbc.queryForList("select async_job_id from file_parse_submission_item where id<>51 order by id", Long.class))
                .containsExactly(52L, 53L, 54L);
        assertThat(jdbc.queryForList("select job_id from async_job order by job_id", Long.class)).containsExactly(52L, 53L, 54L);
    }

    @Test
    void directControlDeletionRejectsAcceptedSubmissionReferences() {
        seed(61L, 1L, 1L, "SUCCEEDED", CUTOFF, true);
        runner().run(context -> {
            assertThat(context).hasNotFailed();
            var control = control(context.getBean(AsyncJobRepository.class));
            assertThatThrownBy(() -> control.deleteTerminal(1L, 1L, 61L)).isInstanceOf(IllegalStateException.class);
        });
        assertThat(jdbc.queryForObject("select async_job_id from file_parse_submission_item where id=61", Long.class)).isEqualTo(61L);
        assertThat(jdbc.queryForObject("select count(*) from async_job where job_id=61", Long.class)).isEqualTo(1L);
    }

    @Test
    void directControlDeletionRollsBackDetachedReferencesWhenParentDeletionFails() {
        seed(71L, 1L, 1L, "SUCCEEDED", CUTOFF, false);
        jdbc.execute("""
                create function reject_async_job_cleanup_test() returns trigger language plpgsql as $$
                begin raise exception 'parent-delete-failure'; end $$
                """);
        jdbc.execute("create trigger reject_async_job_cleanup_test before delete on async_job "
                + "for each row execute function reject_async_job_cleanup_test()");
        try {
            runner().run(context -> {
                assertThat(context).hasNotFailed();
                var control = control(context.getBean(AsyncJobRepository.class));
                assertThatThrownBy(() -> control.deleteTerminal(1L, 1L, 71L))
                        .isInstanceOf(org.springframework.dao.DataAccessException.class)
                        .hasStackTraceContaining("parent-delete-failure");
            });
            assertThat(jdbc.queryForObject("select async_job_id from file_parse_submission_item where id=71", Long.class)).isEqualTo(71L);
            assertThat(jdbc.queryForObject("select version_no from file_parse_submission_item where id=71", Long.class)).isZero();
            assertThat(jdbc.queryForObject("select count(*) from async_job where job_id=71", Long.class)).isEqualTo(1L);
        } finally {
            jdbc.execute("drop trigger reject_async_job_cleanup_test on async_job");
            jdbc.execute("drop function reject_async_job_cleanup_test()");
        }
    }

    @Test
    void staleVersionAndNonterminalDeletionLeaveOwnedReferencesUntouched() {
        seed(81L, 1L, 1L, "SUCCEEDED", CUTOFF, false);
        seed(82L, 1L, 1L, "RUNNING", CUTOFF, false);
        runner().run(context -> {
            assertThat(context).hasNotFailed();
            var repository = context.getBean(AsyncJobRepository.class);
            assertThat(repository.deleteIfVersionMatches(1L, 1L, 81L, 1L)).isFalse();
            assertThat(repository.deleteIfVersionMatches(1L, 2L, 81L, 0L)).isFalse();
            assertThat(repository.deleteIfVersionMatches(2L, 1L, 81L, 0L)).isFalse();
            assertThat(repository.deleteIfVersionMatches(1L, 1L, 82L, 0L)).isFalse();
        });
        assertThat(jdbc.queryForList("select async_job_id from file_parse_submission_item order by id", Long.class))
                .containsExactly(81L, 82L);
        assertThat(jdbc.queryForObject("select count(*) from file_parse_submission_item where version_no=0", Long.class)).isEqualTo(2L);
        assertThat(jdbc.queryForObject("select count(*) from async_job", Long.class)).isEqualTo(2L);
    }

    @Test
    void directPlatformDeletionUsesPlatformScopeWithoutDetachingAppReferences() {
        seed(91L, 1L, 1L, "SUCCEEDED", CUTOFF, false);
        seed(92L, 1L, 1L, "SUCCEEDED", CUTOFF, false);
        jdbc.update("update async_job set execution_scope='PLATFORM', source_app_id=null where job_id=91");
        runner().run(context -> {
            assertThat(context).hasNotFailed();
            var control = control(context.getBean(AsyncJobRepository.class));
            assertThatThrownBy(() -> control.deletePlatformTerminal(92L)).isInstanceOf(IllegalArgumentException.class);
            assertThat(control.deletePlatformTerminal(91L)).isTrue();
        });
        assertThat(jdbc.queryForList("select async_job_id from file_parse_submission_item order by id", Long.class))
                .containsExactly(91L, 92L);
        assertThat(jdbc.queryForList("select job_id from async_job", Long.class)).containsExactly(92L);
    }

    private static AsyncJobControlService control(AsyncJobRepository repository) {
        return new AsyncJobControlService(repository, java.time.Clock.fixed(NOW, java.time.ZoneOffset.UTC),
                AsyncJobTrigger.scheduled());
    }

    private static RetentionCleanupContext context() {
        return new RetentionCleanupContext(1L, 1L, CURRENT_JOB, NOW, CUTOFF, false, RetentionResourceScope.APP);
    }

    private static void seed(Long id, Long tenant, Long app, String status, Instant finishedAt, boolean accepted) {
        jdbc.update("""
                insert into async_job(job_id, tenant_id, source_app_id, execution_scope, job_type, biz_type, biz_id,
                    trigger_mode, status, max_attempts, next_run_at, finished_at, requested_by_type, created_at, updated_at)
                values (?, ?, ?, 'APP', 'file-parse-test', 'FILE_PARSE_REQUEST', ?, 'SCHEDULED', ?, 1, ?, ?, 'SYSTEM', ?, ?)
                """, id, tenant, app, id.toString(), status, Timestamp.from(finishedAt), Timestamp.from(finishedAt),
                Timestamp.from(finishedAt), Timestamp.from(finishedAt));
        jdbc.update("""
                insert into file_parse_submission_batch(id,tenant_id,source_app_id,profile_code,biz_type,biz_id,
                    idempotency_key,request_digest,status,expected_item_count,requested_by_type,requested_by_id,created_at,updated_at)
                values (?,?,?,'retention-test','TEST',?,?,?,'PARTIAL',1,'SYS_USER',1,?,?)
                """, id, tenant, app, id.toString(), "retention-" + id, "a".repeat(64), Timestamp.from(NOW), Timestamp.from(NOW));
        jdbc.update("""
                insert into file_parse_submission_item(id,batch_id,tenant_id,source_app_id,item_order,source_item_order,
                    source_file_code,safe_filename,content_type,size_bytes,checksum_sha256,biz_role,request_group_key,
                    status,file_code,request_id,async_job_id,error_code,error_summary,created_at,updated_at)
                values (?,?,?,?,0,0,'retained-input','input.pdf','application/pdf',1,?,'INPUT','main',?,
                    'retained-result',?,?, 'SUBMISSION_FAILED', 'retained submission result',?,?)
                """, id, id, tenant, app, "b".repeat(64), accepted ? "ACCEPTED" : "FAILED", id, id,
                Timestamp.from(NOW), Timestamp.from(NOW));
    }
}
