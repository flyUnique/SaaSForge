package io.saasforge.app.db;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.postgresql.PostgreSQLContainer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CredentialUseActorMigrationPostgresTest {
    @ParameterizedTest
    @ValueSource(strings = {"postgres:16-alpine", "postgres:18-alpine"})
    void credentialUseFactsRequireValidActorAndExecutionScope(String image) {
        try (var database = new PostgreSQLContainer(image)) {
            database.start();
            var source = new DriverManagerDataSource(database.getJdbcUrl(), database.getUsername(), database.getPassword());
            var jdbc = new JdbcTemplate(source);
            Flyway.configure().dataSource(source).locations("classpath:db/migration").load().migrate();
            insert(jdbc, 41L, "SYS_USER", 22L, "APP", 11L, "file-storage:session:23");
            insert(jdbc, 42L, "SYSTEM", null, "PLATFORM", null, "job:24");
            assertThat(foreignKeys(jdbc)).isZero();
            insert(jdbc, 43L, "CUSTOMER", 33L, "APP", 11L, "file-storage:session:25");
            assertThat(jdbc.queryForMap("select actor_type,actor_id,execution_reference from credential_use_log where id=43"))
                    .containsEntry("actor_type", "CUSTOMER").containsEntry("actor_id", 33L)
                    .containsEntry("execution_reference", "file-storage:session:25");
            assertThatThrownBy(() -> insert(jdbc, 44L, "CUSTOMER", null, "APP", 11L, "file-storage:session:25"))
                    .isInstanceOf(DataIntegrityViolationException.class);
            assertThatThrownBy(() -> insert(jdbc, 45L, "CUSTOMER", 0L, "APP", 11L, "file-storage:session:25"))
                    .isInstanceOf(DataIntegrityViolationException.class);
            assertThatThrownBy(() -> insert(jdbc, 46L, "CUSTOMER", 33L, "PLATFORM", null, "file-storage:session:25"))
                    .isInstanceOf(DataIntegrityViolationException.class);
            assertThatThrownBy(() -> insert(jdbc, 47L, "SYSTEM", 33L, "APP", 11L, "job:25"))
                    .isInstanceOf(DataIntegrityViolationException.class);
            assertThatThrownBy(() -> insert(jdbc, 48L, "GRANT", 33L, "APP", 11L, "grant:25"))
                    .isInstanceOf(DataIntegrityViolationException.class);
            assertThatThrownBy(() -> insert(jdbc, 49L, "CUSTOMER", 33L, "APP", 11L, " "))
                    .isInstanceOf(DataIntegrityViolationException.class);
            assertThatThrownBy(() -> jdbc.update("delete from credential_use_log where id=43"))
                    .hasMessageContaining("CREDENTIAL_HISTORY_IMMUTABLE");
        }
    }

    private static void insert(JdbcTemplate jdbc, Long id, String actor, Long actorId, String scope, Long sourceApp, String reference) {
        jdbc.update("""
                insert into credential_use_log(id,owner_scope,credential_id,material_version,binding_id,binding_generation,
                    permit_id,consumer_type,consumer_id,admission_phase,outcome_code,actor_type,actor_id,execution_reference,
                    occurred_at,consumer_owner_scope,execution_scope,source_app_id,execution_tenant_id)
                values (?,'GLOBAL',17,1,18,1,19,'FILE_STORAGE_TARGET',20,'DISPATCH_ADMITTED','CREDENTIAL_USE_ADMITTED',
                    ?,?,?,now(),'GLOBAL',?,?,1)
                """, id, actor, actorId, reference, scope, sourceApp);
    }

    private static Long foreignKeys(JdbcTemplate jdbc) {
        return jdbc.queryForObject("select count(*) from pg_constraint where contype='f'", Long.class);
    }
}
