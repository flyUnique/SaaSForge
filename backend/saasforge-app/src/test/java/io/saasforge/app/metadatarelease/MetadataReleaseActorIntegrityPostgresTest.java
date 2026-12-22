package io.saasforge.app.metadatarelease;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Testcontainers
class MetadataReleaseActorIntegrityPostgresTest {
    @Container static final PostgreSQLContainer DATABASE = new PostgreSQLContainer("postgres:16-alpine");
    private JdbcTemplate jdbc;
    @BeforeEach void initialize() {
        var source = new DriverManagerDataSource(DATABASE.getJdbcUrl(), DATABASE.getUsername(), DATABASE.getPassword());
        jdbc = new JdbcTemplate(source);
        jdbc.execute("drop schema public cascade");
        jdbc.execute("create schema public");
        Flyway.configure().dataSource(source).locations("classpath:db/migration").load().migrate();
    }
    @Test void metadataActionsRejectUnknownOrNonManagementActors() {
        for (String type : java.util.List.of("FAKE", "CUSTOMER", "GRANT", "ANONYMOUS")) {
            assertThatThrownBy(() -> action(100, type, 31L, null)).isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
        }
    }
    @Test void metadataActionFactsCannotBeRewrittenOrDeleted() {
        action(100, "SYS_USER", 31L, null);
        assertThatThrownBy(() -> jdbc.update("update audit_log set actor_id=32 where id=100"))
                .isInstanceOf(org.springframework.dao.DataAccessException.class);
        assertThatThrownBy(() -> jdbc.update("delete from audit_log where id=100"))
                .isInstanceOf(org.springframework.dao.DataAccessException.class);
        assertThat(jdbc.queryForObject("select actor_id from audit_log where id=100", Long.class)).isEqualTo(31L);
    }
    @Test void systemExecutionKeepsNullIdentityAndExplicitValidatedReference() {
        action(100, "SYSTEM", null, "async-job:73");
        assertThatThrownBy(() -> action(101, "SYSTEM", 0L, "async-job:73")).isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
        assertThatThrownBy(() -> action(102, "SYSTEM", null, "async-job:73\nsecret")).isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
        assertThatThrownBy(() -> action(103, "SYSTEM", null, "  job:73")).isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
    }
    @Test void bindingRevisionRejectsUnknownActorAndPreservesImmutableFact() {
        CurrentMetadataFixture.installation(jdbc, 1L, 21L);
        jdbc.update("""
                insert into metadata_environment_binding(id,app_id,installation_id,logical_key,version_no,
                created_by_type,created_by_id,updated_by_type,updated_by_id,created_at,updated_at)
                values(31,1,21,'tenant:1',0,'SYS_USER',31,'SYS_USER',31,now(),now())
                """);
        jdbc.update("""
                insert into metadata_environment_binding_revision(id,app_id,binding_id,revision_no,value_json,
                target_config_revision,target_evidence_digest,binding_digest,created_by_type,created_by_id,created_at)
                values(100,1,31,1,'{"kind":"TENANT","tenantId":"1"}'::jsonb,'tenant:1',repeat('a',64),repeat('b',64),'SYS_USER',31,now())
                """);
        assertThatThrownBy(() -> jdbc.update("update metadata_environment_binding_revision set binding_digest=repeat('c',64) where id=100"))
                .isInstanceOf(org.springframework.dao.DataAccessException.class);
        assertThatThrownBy(() -> jdbc.update("delete from metadata_environment_binding_revision where id=100"))
                .isInstanceOf(org.springframework.dao.DataAccessException.class);
        assertThatThrownBy(() -> jdbc.update("""
                insert into metadata_environment_binding_revision(id,app_id,binding_id,revision_no,value_json,
                target_config_revision,target_evidence_digest,binding_digest,created_by_type,created_by_id,created_at)
                values(101,1,31,2,'{"kind":"TENANT","tenantId":"1"}'::jsonb,'tenant:1',repeat('a',64),repeat('b',64),'FAKE',31,now())
                """)).isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
    }
    private void action(long id, String type, Long actor, String reference) {
        jdbc.update("""
                insert into audit_log(id,source_app_id,tenant_id,event_id,event_type,schema_version,resource_type,action,
                    actor_type,actor_id,execution_reference,outcome,occurred_at,payload_sensitivity,payload_persistence_policy,
                    created_at,retention_class,execution_scope)
                values(?,1,1,?,'audit.recorded',1,'METADATA_RELEASE','BOUND_ENVIRONMENT',?,?,?,'SUCCESS',now(),
                    'INTERNAL','FULL_INTERNAL',now(),'REGULATED','APP')
                """, id, "actor-test-" + id, type, actor, reference);
    }
}
