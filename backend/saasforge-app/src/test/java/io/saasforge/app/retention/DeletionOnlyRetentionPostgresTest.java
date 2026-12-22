package io.saasforge.app.retention;

import io.saasforge.retention.application.DataRetentionException;
import io.saasforge.retention.application.RetentionCleanupCoordinator;
import io.saasforge.retention.application.RetentionPolicyRegistry;
import io.saasforge.retention.core.RetentionAction;
import io.saasforge.retention.core.RetentionRunRequest;
import io.saasforge.retention.core.RetentionRunSummary;
import io.saasforge.security.ExecutionScope;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.temporal.ChronoUnit;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@Testcontainers(disabledWithoutDocker = true)
class DeletionOnlyRetentionPostgresTest {
    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");

    @Autowired JdbcTemplate jdbc;
    @Autowired RetentionCleanupCoordinator coordinator;
    @Autowired RetentionPolicyRegistry policies;
    @Autowired Clock clock;

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Test
    void catalogContainsOnlyDeletionAndRemovedResourcesCannotBeSelected() {
        assertThat(policies.targets()).hasSize(29);
        assertThat(policies.policies()).hasSize(43);
        assertThat(policies.policies()).allSatisfy(policy -> assertThat(policy.action()).isEqualTo(RetentionAction.DELETE));
        for (String target : Set.of("verification", "ai-invocation", "ocr-recognition", "agent-scope-session",
                "agent-message", "agent-tool-call", "agent-approval")) {
            assertThatThrownBy(() -> policies.selected(Set.of(target))).isInstanceOf(DataRetentionException.class);
        }
    }

    @Test
    void asyncBodiesRemainUntilTheirOriginalRecordDeletionAges() {
        seedJob(971001L, "SUCCEEDED", 31);
        seedJob(971002L, "FAILED", 91);
        seedJob(971003L, "SUCCEEDED", 91);
        seedJob(971004L, "FAILED", 366);
        String youngSuccess = jobSnapshot(971001L);
        String youngFailure = jobSnapshot(971002L);

        var result = run("async-job");

        assertThat(result.failedTargetCount()).isZero();
        assertThat(result.deletedCount()).isEqualTo(2);
        assertThat(jobSnapshot(971001L)).isEqualTo(youngSuccess);
        assertThat(jobSnapshot(971002L)).isEqualTo(youngFailure);
        assertThat(jdbc.queryForObject("select count(*) from async_job where job_id in (971003,971004)", Integer.class)).isZero();
    }

    @Test
    void notificationContentRemainsUntilWholeRequestDeletion() {
        seedNotification(972001L, "OPERATIONAL", 31);
        seedNotification(972002L, "SECURITY", 31);
        seedNotification(972003L, "OPERATIONAL", 181);
        String ordinary = requestSnapshot(972001L);
        String security = requestSnapshot(972002L);

        var result = run("notification");

        assertThat(result.failedTargetCount()).isZero();
        assertThat(result.deletedCount()).isEqualTo(1);
        assertThat(requestSnapshot(972001L)).isEqualTo(ordinary);
        assertThat(requestSnapshot(972002L)).isEqualTo(security);
        assertThat(jdbc.queryForObject("select count(*) from message_request where id=972003", Integer.class)).isZero();
    }

    @Test
    void auditContentRemainsIntactBeforeItsPersistedDeletionDeadline() {
        seedAudit(973001L, "OPERATIONAL", 100);
        seedAudit(973002L, "SECURITY", 366);
        String ordinary = auditSnapshot(973001L);
        String security = auditSnapshot(973002L);

        var result = run("audit-log");

        assertThat(result.failedTargetCount()).isZero();
        assertThat(result.deletedCount()).isZero();
        assertThat(auditSnapshot(973001L)).isEqualTo(ordinary);
        assertThat(auditSnapshot(973002L)).isEqualTo(security);
    }

    @Test
    void databaseRejectsTheRetiredAuditBodyErasureOperation() {
        seedAudit(974001L, "OPERATIONAL", 100);
        String before = auditSnapshot(974001L);
        assertThatThrownBy(() -> jdbc.update("""
                update audit_log set payload='{}', failure_reason=null, client_ip=null, user_agent=null,
                    payload_redacted_at=now() where id=974001
                """))
                .isInstanceOf(org.springframework.dao.DataAccessException.class);
        assertThat(auditSnapshot(974001L)).isEqualTo(before);
    }

    private RetentionRunSummary run(String target) {
        return coordinator.run(new RetentionRunRequest(false, Set.of(target)), ExecutionScope.APP, 1L,
                RetentionJobFixture.running(jdbc, clock, ExecutionScope.APP, 1L));
    }

    private void seedJob(Long id, String status, int days) {
        var old = Timestamp.from(clock.instant().minus(days, ChronoUnit.DAYS));
        jdbc.update("""
                insert into async_job(job_id,tenant_id,source_app_id,execution_scope,requested_by_type,
                    job_type,biz_type,biz_id,trigger_mode,status,payload,result_payload,last_error,
                    max_attempts,attempts,next_run_at,created_at,updated_at,finished_at)
                values(?,1,1,'APP','SYSTEM','delete-only-fixture','fixture',?,'MANUAL',?,
                    '{"input":"keep input"}','{"output":"keep output"}','keep error',1,1,?,?,?,?)
                """, id, id.toString(), status, old, old, old, old);
    }

    private String jobSnapshot(Long id) {
        return jdbc.queryForObject("select to_jsonb(j)::text from async_job j where job_id=?", String.class, id);
    }

    private void seedNotification(Long id, String retentionClass, int days) {
        var old = Timestamp.from(clock.instant().minus(days, ChronoUnit.DAYS));
        jdbc.update("""
                insert into message_request(id,tenant_id,source_app_id,request_source,message_type,biz_type,biz_id,
                    idempotency_key,status,retention_class,variable_snapshot,recipient_snapshot,
                    created_by_type,execution_reference,created_at,updated_at,version_no)
                values(?,1,1,'SYSTEM','OPERATIONS','delete-only-fixture',?,?,'COMPLETED',?,
                    '{"text":"keep ordinary content"}','{"recipients":[],"strategies":[]}',
                    'SYSTEM','test:delete-only-retention',?,?,0)
                """, id, id.toString(), "delete-only-" + id, retentionClass, old, old);
    }

    private String requestSnapshot(Long id) {
        return jdbc.queryForObject("select to_jsonb(r)::text from message_request r where id=?", String.class, id);
    }

    private void seedAudit(Long id, String retentionClass, int days) {
        var old = Timestamp.from(clock.instant().minus(days, ChronoUnit.DAYS));
        var deadline = Timestamp.from(clock.instant().plus(30, ChronoUnit.DAYS));
        jdbc.update("""
                insert into audit_log(id,source_app_id,tenant_id,event_id,event_type,schema_version,actor_type,
                    action,resource_type,outcome,occurred_at,payload_sensitivity,payload_persistence_policy,payload,
                    created_at,retention_class,retention_until,execution_scope,execution_reference)
                values(?,1,1,?,'audit.recorded',1,'SYSTEM','test.action','test.resource','SUCCESS',?,
                    'INTERNAL','SUMMARY_ONLY','{"status":"KEEP"}',?,?,?,'APP','test:delete-only-retention')
                """, id, "delete-only-" + id, old, old, retentionClass, deadline);
    }

    private String auditSnapshot(Long id) {
        return jdbc.queryForObject("select to_jsonb(a)::text from audit_log a where id=?", String.class, id);
    }
}
