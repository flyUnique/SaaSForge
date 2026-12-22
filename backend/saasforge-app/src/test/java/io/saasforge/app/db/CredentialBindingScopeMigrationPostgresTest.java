package io.saasforge.app.db;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.postgresql.PostgreSQLContainer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CredentialBindingScopeMigrationPostgresTest {
    @Test
    void tenantBindingsAndUseFactsRequireExactScopeAndImmutableHistory() {
        try (var database = new PostgreSQLContainer("postgres:18-alpine")) {
            database.start();
            var source = new DriverManagerDataSource(database.getJdbcUrl(), database.getUsername(), database.getPassword());
            Flyway.configure().dataSource(source).locations("classpath:db/migration").load().migrate();
            var jdbc = new JdbcTemplate(source);
            jdbc.update("""
                    INSERT INTO credential_binding(id,app_id,tenant_id,credential_id,consumer_type,consumer_id,use_purpose,
                        target_origin,authentication_scheme,policy_generation,binding_generation,allowed_scopes,status,version_no,
                        bound_by_type,bound_execution_reference,bound_at,owner_scope,consumer_owner_scope,
                        consumer_app_id,consumer_tenant_id,target_kind,target_identity)
                    VALUES (170001,10,20,170002,'HTTP_PROFILE',170003,'HTTP_AUTH','https://partner.example:443',
                        'API_KEY',3,9,'[]','ACTIVE',0,'SYSTEM','credential-upgrade:fixture',CURRENT_TIMESTAMP,
                        'TENANT','TENANT',10,20,'HTTPS','https://partner.example:443')
                    """);
            jdbc.update("""
                    INSERT INTO credential_use_log(id,app_id,tenant_id,credential_id,material_version,binding_id,binding_generation,
                        permit_id,consumer_type,consumer_id,admission_phase,outcome_code,actor_type,actor_id,execution_reference,occurred_at,
                        owner_scope,consumer_owner_scope,consumer_app_id,consumer_tenant_id,execution_scope,source_app_id,execution_tenant_id)
                    VALUES (170004,10,20,170002,4,170001,9,170005,'HTTP_PROFILE',170003,'DISPATCH_ADMITTED',
                        'CREDENTIAL_USE_ADMITTED','SYS_USER',101,'request:fixture',CURRENT_TIMESTAMP,'TENANT','TENANT',10,20,'APP',10,20)
                    """);
            var binding = jdbc.queryForMap("select * from credential_binding where id=170001");
            assertThat(binding).containsEntry("owner_scope", "TENANT")
                    .containsEntry("consumer_owner_scope", "TENANT").containsEntry("consumer_app_id", 10L)
                    .containsEntry("consumer_tenant_id", 20L).containsEntry("target_kind", "HTTPS")
                    .containsEntry("target_identity", "https://partner.example:443")
                    .containsEntry("consumer_policy_revision", null).containsEntry("security_configuration_digest", null)
                    .containsEntry("fixed_material_version", null);
            var use = jdbc.queryForMap("select * from credential_use_log where id=170004");
            assertThat(use).containsEntry("owner_scope", "TENANT")
                    .containsEntry("consumer_owner_scope", "TENANT").containsEntry("consumer_app_id", 10L)
                    .containsEntry("consumer_tenant_id", 20L).containsEntry("execution_scope", "APP")
                    .containsEntry("source_app_id", 10L).containsEntry("execution_tenant_id", 20L);
            assertThatThrownBy(() -> jdbc.update("update credential_binding set consumer_app_id=11 where id=170001"))
                    .isInstanceOf(DataAccessException.class);
            assertThatThrownBy(() -> jdbc.update("update credential_binding set consumer_tenant_id=21 where id=170001"))
                    .isInstanceOf(DataAccessException.class);
            assertThatThrownBy(() -> jdbc.update("update credential_use_log set execution_tenant_id=21 where id=170004"))
                    .isInstanceOf(DataAccessException.class).hasMessageContaining("CREDENTIAL_HISTORY_IMMUTABLE");
            assertThatThrownBy(() -> jdbc.update("delete from credential_use_log where id=170004"))
                    .isInstanceOf(DataAccessException.class).hasMessageContaining("CREDENTIAL_HISTORY_IMMUTABLE");
            assertThat(jdbc.queryForObject("""
                    select count(*) from pg_trigger where tgrelid='credential_use_log'::regclass
                        and tgname='credential_use_log_immutable' and tgenabled='O'
                    """, Long.class)).isEqualTo(1);
        }
    }
}
