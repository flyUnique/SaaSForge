package io.saasforge.app.db;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Testcontainers
class FileParseUnknownOutcomeMigrationPostgresTest {

    @Test
    void debugLeaseCannotRecordUnknownOutcomeWithoutNativeBinding() {
        try (var database = new PostgreSQLContainer("postgres:18-alpine")) {
            database.start();
            var source = new DriverManagerDataSource(database.getJdbcUrl(), database.getUsername(), database.getPassword());
            Flyway.configure().dataSource(source).locations("classpath:db/migration").load().migrate();
            var jdbc = new JdbcTemplate(source);
            jdbc.update("""
                    INSERT INTO file_parse_resource_pool_state
                        (id,pool_scope,app_id,resource_key,policy_digest,window_started_at,window_admissions,
                         execution_ref,version_no,policy_generation,window_ends_at)
                    VALUES (1,'APP',10,'test:ocr',repeat('a',64),now(),4,'migration-test:pool',0,1,now()+interval '1 minute')
                    """);
            jdbc.update("""
                    INSERT INTO file_parse_resource_lease
                        (id,pool_id,tenant_id,source_app_id,request_id,async_job_id,call_identity,lease_token,
                         deadline,lease_until,state,execution_ref,admitted_at,owner_type,owner_id,outcome_unknown)
                    SELECT id,1,7,10,CASE WHEN owner='REQUEST' THEN 100 ELSE NULL END,200,
                        'old-'||id,'token-'||id,now()+interval '1 second',now()+interval '31 seconds',
                        state,'async-job:200:file-parse-call:old-'||id,now(),owner,100,owner='REQUEST' AND state IN ('ACTIVE','EXPIRED')
                    FROM (VALUES (1,'REQUEST','ACTIVE'),(2,'REQUEST','EXPIRED'),
                        (3,'REQUEST','RELEASED'),(4,'DEBUG_RUN','ACTIVE')) fixture(id,owner,state)
                    """);
            assertThat(jdbc.queryForList("SELECT outcome_unknown FROM file_parse_resource_lease ORDER BY id", Boolean.class))
                    .containsExactly(true, true, false, false);
            assertThatThrownBy(() -> jdbc.update("UPDATE file_parse_resource_lease SET outcome_unknown=true WHERE id=4"))
                    .isInstanceOf(DataIntegrityViolationException.class);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM pg_constraint WHERE contype='f'", Integer.class)).isZero();
        }
    }
}
