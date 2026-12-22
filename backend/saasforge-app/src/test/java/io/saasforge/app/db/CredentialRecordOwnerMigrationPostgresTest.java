package io.saasforge.app.db;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CredentialRecordOwnerMigrationPostgresTest {
    @Test
    void credentialRecordsRequireExplicitOwnerAndPreserveEnvelopeAndAuditFacts() {
        try (var database = new PostgreSQLContainer("postgres:18-alpine")) {
            database.start();
            var source = new DriverManagerDataSource(database.getJdbcUrl(), database.getUsername(), database.getPassword());
            Flyway.configure().dataSource(source).locations("classpath:db/migration").load().migrate();
            var jdbc = new JdbcTemplate(source);
            jdbc.update("""
                    INSERT INTO credential (id, owner_scope, app_id, tenant_id, credential_code, credential_name, material_kind,
                        status, current_version, policy_generation, version_no, created_by_type,
                        created_execution_reference, created_at, updated_by_type, updated_by_id, updated_at)
                    VALUES (70001, 'TENANT', 10, 20, 'explicit-owner', 'Fixture', 'API_KEY', 'ACTIVE', 1, 1, 0,
                        'SYSTEM', 'credential-upgrade:fixture', CURRENT_TIMESTAMP, 'SYS_USER', 101, CURRENT_TIMESTAMP)
                    """);
            jdbc.update("""
                    INSERT INTO credential_version (id, owner_scope, app_id, tenant_id, credential_id, material_version, material_kind,
                        actor_type, execution_reference, created_at)
                    VALUES (70002, 'TENANT', 10, 20, 70001, 1, 'API_KEY', 'SYSTEM', 'credential-upgrade:fixture', CURRENT_TIMESTAMP)
                    """);
            jdbc.update("""
                    INSERT INTO credential_secret (id, owner_scope, app_id, tenant_id, credential_id, version_id, material_version,
                        ciphertext, nonce, key_version, wrap_version, material_state, write_execution_reference, created_at, updated_at)
                    VALUES (70003, 'TENANT', 10, 20, 70001, 70002, 1, 'synthetic-envelope', 'synthetic-nonce', 'v1', 0, 'AVAILABLE',
                        'credential-action:70004', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)
                    """);
            jdbc.update("""
                    INSERT INTO credential_action (id, owner_scope, app_id, tenant_id, credential_id, action_type, to_material_version,
                        actor_type, execution_reference, occurred_at)
                    VALUES (70004, 'TENANT', 10, 20, 70001, 'IMPORT', 1, 'SYSTEM', 'credential-upgrade:fixture', CURRENT_TIMESTAMP)
                    """);

            var tables = List.of("credential", "credential_version", "credential_secret", "credential_action");
            for (String table : tables) {
                assertThat(jdbc.queryForMap("SELECT owner_scope,app_id,tenant_id FROM " + table))
                        .containsEntry("owner_scope", "TENANT").containsEntry("app_id", 10L).containsEntry("tenant_id", 20L);
            }
            assertThat(jdbc.queryForMap("SELECT ciphertext,nonce,key_version FROM credential_secret WHERE id=70003"))
                    .containsEntry("ciphertext", "synthetic-envelope").containsEntry("nonce", "synthetic-nonce")
                    .containsEntry("key_version", "v1");
            assertThatThrownBy(() -> jdbc.update("DELETE FROM credential_version WHERE id=70002"))
                    .hasMessageContaining("CREDENTIAL_HISTORY_IMMUTABLE");
            assertThatThrownBy(() -> jdbc.update("DELETE FROM credential_action WHERE id=70004"))
                    .hasMessageContaining("CREDENTIAL_HISTORY_IMMUTABLE");
            assertThat(jdbc.queryForList("""
                    SELECT table_name FROM information_schema.columns
                    WHERE table_schema = 'public' AND column_name = 'owner_scope'
                      AND table_name IN ('credential', 'credential_version', 'credential_secret', 'credential_action')
                      AND is_nullable = 'NO' AND column_default IS NULL
                    """, String.class)).containsExactlyInAnyOrderElementsOf(tables);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM pg_constraint WHERE contype = 'f'", Long.class)).isZero();
            assertThatThrownBy(() -> jdbc.update("UPDATE credential SET owner_scope = 'APP' WHERE id = 70001"))
                    .isInstanceOf(DataIntegrityViolationException.class);
            assertThatThrownBy(() -> jdbc.update("UPDATE credential SET app_id = NULL WHERE id = 70001"))
                    .isInstanceOf(DataIntegrityViolationException.class);
            assertThatThrownBy(() -> jdbc.update("UPDATE credential_secret SET tenant_id = NULL WHERE id = 70003"))
                    .isInstanceOf(DataIntegrityViolationException.class);
        }
    }
}
