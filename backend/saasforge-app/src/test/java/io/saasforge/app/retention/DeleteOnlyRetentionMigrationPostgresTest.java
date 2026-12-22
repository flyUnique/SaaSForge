package io.saasforge.app.retention;

import io.saasforge.testsupport.PlatformSchemaFixture;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Testcontainers
class DeleteOnlyRetentionMigrationPostgresTest {
    @ParameterizedTest
    @ValueSource(strings = {"postgres:16-alpine", "postgres:18-alpine"})
    void currentBaselineProtectsImmutableFactsAndTheirDeletionDeadlines(String image) {
        try (var database = new PostgreSQLContainer(image)) {
            database.start();
            var source = new DriverManagerDataSource(database.getJdbcUrl(), database.getUsername(), database.getPassword());
            var latest = Flyway.configure().dataSource(source).locations("classpath:db/migration").load();
            int pending = latest.info().pending().length;
            assertThat(latest.migrate().migrationsExecuted).isEqualTo(pending);
            assertThat(latest.info().pending()).isEmpty();
            var jdbc = new JdbcTemplate(source);
            jdbc.update("""
                    insert into audit_log(id,source_app_id,tenant_id,event_id,event_type,schema_version,actor_type,
                        action,resource_type,outcome,occurred_at,payload_sensitivity,payload_persistence_policy,payload,
                        created_at,retention_class,retention_until,execution_scope,execution_reference)
                    select id,1,1,'delete-only-migration-'||id,'audit.recorded',1,'SYSTEM',
                        'test.action','test.resource','SUCCESS',now()-interval '100 days','INTERNAL','SUMMARY_ONLY',
                        '{"status":"KEEP"}'::jsonb,now()-interval '100 days','OPERATIONAL',deadline,'APP',
                        'test:delete-only-migration'
                    from (values (971001,now()+interval '30 days'),(971002,now()-interval '1 day'))
                        fixture(id,deadline)
                    """);
            var originalFacts = jdbc.queryForList("select to_jsonb(a)::text from audit_log a order by id", String.class);
            latest.validate();
            assertThat(latest.migrate().migrationsExecuted).isZero();
            assertThat(jdbc.queryForList("select to_jsonb(a)::text from audit_log a order by id", String.class))
                    .isEqualTo(originalFacts);
            assertThatThrownBy(() -> jdbc.update("""
                    update audit_log set payload='{}',failure_reason=null,client_ip=null,user_agent=null,
                        payload_redacted_at=now() where id=971002
                    """)).isInstanceOf(DataAccessException.class).hasMessageContaining("AUDIT_FACT_IMMUTABLE");
            assertThatThrownBy(() -> jdbc.update("delete from audit_log where id=971001"))
                    .isInstanceOf(DataAccessException.class).hasMessageContaining("AUDIT_FACT_RETENTION_NOT_DUE");
            assertThat(jdbc.update("delete from audit_log where id=971002")).isEqualTo(1);
            assertThat(jdbc.queryForList("select to_jsonb(a)::text from audit_log a order by id", String.class))
                    .containsExactly(originalFacts.getFirst());
            assertThat(jdbc.queryForObject("""
                    select count(*) from pg_tables where schemaname='public' and tablename <> 'flyway_schema_history'
                    """, Integer.class)).isEqualTo(PlatformSchemaFixture.CURRENT_PLATFORM_TABLE_COUNT);
        }
    }
}
