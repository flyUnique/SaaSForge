package io.saasforge.app.metadatapublication.db;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Testcontainers
class AgentCapabilityPublicationSchemaPostgresTest {
    @Container static final PostgreSQLContainer DATABASE = new PostgreSQLContainer("postgres:16-alpine");
    private static JdbcTemplate jdbc;

    @BeforeAll static void initialize() {
        var source = new DriverManagerDataSource(DATABASE.getJdbcUrl(), DATABASE.getUsername(), DATABASE.getPassword());
        Flyway.configure().dataSource(source).locations("classpath:db/migration").load().migrate();
        jdbc = new JdbcTemplate(source);
    }

    @Test void stagedContentIsImmutableAndPublicationAndRetirementFactsCannotBeRewritten() {
        jdbc.update("""
                insert into agent_capability(id,app_id,capability_code,capability_name,capability_kind,status,
                    created_by,updated_by,created_at,updated_at,version_no)
                values (900000,1,'fixture.immutable-tool','Fixture tool','TOOL','ACTIVE',71,71,now(),now(),0)
                """);
        jdbc.update("""
                insert into agent_capability_version
                (id,app_id,capability_id,capability_version,capability_kind,execution_target,status,
                 input_schema,output_schema,data_classification,required_permissions,allowed_principal_types,
                 allowed_authentication_methods,audiences,risk_level,minimum_approval_mode,idempotency_mode,
                 retry_policy_payload,cost_model_payload,timeout_millis,max_input_bytes,max_output_bytes,
                 content_hash,created_by,created_at,updated_at,version_no)
                values (900001,1,900000,1,'TOOL','LOCAL_TRUSTED','STAGED',
                    '{"type":"object"}','{"type":"object"}','INTERNAL','[]','["SYS_USER"]',
                    '["BEARER"]','["agent"]','READ_ONLY','NONE','IDEMPOTENT',
                    '{}','{}',1000,4096,4096,repeat('a',64),71,now(),now(),0)
                """);
        assertThat(jdbc.queryForObject("select status from agent_capability_version where id=900001", String.class)).isEqualTo("STAGED");
        assertThatThrownBy(() -> jdbc.update("update agent_capability_version set input_schema='{}'::jsonb where id=900001"))
                .isInstanceOf(RuntimeException.class);
        assertThat(jdbc.update("update agent_capability_version set status='ACTIVE',published_at=now(),version_no=1 where id=900001 and app_id=2 and version_no=0")).isZero();
        assertThat(jdbc.update("update agent_capability_version set status='ACTIVE',published_at=now(),version_no=1 where id=900001 and app_id=1 and version_no=0")).isEqualTo(1);
        assertThat(jdbc.update("update agent_capability_version set status='ACTIVE',published_at=now(),version_no=1 where id=900001 and app_id=1 and version_no=0")).isZero();
        assertThatThrownBy(() -> jdbc.update("update agent_capability_version set published_at=published_at+interval '1 second' where id=900001"))
                .isInstanceOf(RuntimeException.class);
        assertThat(jdbc.update("update agent_capability_version set status='RETIRED',retired_by=71,retired_at=now(),version_no=2 where id=900001 and app_id=1 and version_no=1")).isEqualTo(1);
        assertThatThrownBy(() -> jdbc.update("update agent_capability_version set status='ACTIVE',retired_by=null,retired_at=null where id=900001"))
                .isInstanceOf(RuntimeException.class);
        assertThat(jdbc.queryForObject("select created_by from agent_capability_version where id=900001", Long.class)).isEqualTo(71L);
    }
}
