package io.saasforge.app.retention;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import static org.assertj.core.api.Assertions.assertThat;

@Testcontainers
class ResourceRetentionMigrationPostgresTest {
    @Container static final PostgreSQLContainer PG = new PostgreSQLContainer("postgres:16-alpine");

    @Test
    void currentBaselineAllowsIndependentResourceHoldsAndDoesNotRewriteSchedules() {
        var source = new DriverManagerDataSource(PG.getJdbcUrl(), PG.getUsername(), PG.getPassword());
        var jdbc = new JdbcTemplate(source);
        var latest = Flyway.configure().dataSource(source).locations("classpath:db/migration").load();
        int pending = latest.info().pending().length;
        assertThat(latest.migrate().migrationsExecuted).isEqualTo(pending);
        assertThat(latest.info().pending()).isEmpty();
        for (var entry : List.of(new Object[]{901L,"async-job"},new Object[]{902L,"async-job"})) {
            jdbc.update("""
                    insert into data_retention_hold(id,app_id,tenant_id,target_code,resource_id,reason,status,created_by,created_at,version_no)
                    values(?,1,1,?,99,?,'ACTIVE',1,'2020-01-01Z',0)
                    """, entry[0], entry[1], "reason-"+entry[0]);
        }
        jdbc.update("""
                insert into scheduled_task_definition(id,task_code,task_name,task_source,handler_key,default_execution_mode,
                    default_schedule_type,default_cron_expression,default_timezone,allow_tenant_schedule,status,
                    created_at,updated_at,metadata_scope,created_by_type,created_by_reference,updated_by_type,updated_by_reference)
                values(800,'data-retention-cleanup','Retention','CODE_REGISTERED','data_retention_cleanup','ASYNC_JOB',
                    'CRON','0 40 3 * * *','Asia/Shanghai',false,'ACTIVE',now(),now(),'GLOBAL','SYSTEM','test:registration','SYSTEM','test:registration')
                """);
        schedule(jdbc,801,"data-retention-cleanup","{}","0 40 3 * * *");
        schedule(jdbc,802,"custom-retention","{\"dryRun\":true}","0 40 3 * * *");
        var holdFacts = jdbc.queryForList("select to_jsonb(h)::text from data_retention_hold h order by id", String.class);
        assertThat(latest.migrate().migrationsExecuted).isZero();
        latest.validate();
        assertThat(jdbc.queryForList("select to_jsonb(h)::text from data_retention_hold h order by id", String.class))
                .isEqualTo(holdFacts);
        assertThat(jdbc.queryForList("select indexname from pg_indexes where tablename='data_retention_hold'", String.class))
                .contains("idx_data_retention_hold_active_resource")
                .doesNotContain("uk_data_retention_hold_resource_active", "uk_data_retention_hold_target_active");

        assertThat(jdbc.queryForList("select target_code from data_retention_hold order by id",String.class))
                .containsExactly("async-job","async-job");
        assertThat(jdbc.queryForList("select reason from data_retention_hold order by id",String.class))
                .containsExactly("reason-901","reason-902");
        assertThat(jdbc.queryForObject("select count(*) from data_retention_hold where status='ACTIVE' and created_by=1 and created_at='2020-01-01Z' and released_by is null and released_at is null",Integer.class)).isEqualTo(2);
        assertThat(jdbc.queryForObject("select cron_expression from scheduled_task_schedule where id=801",String.class))
                .isEqualTo("0 40 3 * * *");
        assertThat(jdbc.queryForObject("select cron_expression from scheduled_task_schedule where id=802",String.class))
                .isEqualTo("0 40 3 * * *");
        assertThat(jdbc.queryForObject("select payload->>'dryRun' from scheduled_task_schedule where id=802",String.class)).isEqualTo("true");
        assertThat(jdbc.queryForObject("select created_by_reference from scheduled_task_definition where id=800",String.class)).isEqualTo("test:registration");
        assertThat(latest.migrate().migrationsExecuted).isZero();
    }

    private static void schedule(JdbcTemplate jdbc,long id,String code,String payload,String cron) {
        jdbc.update("""
                insert into scheduled_task_schedule(id,tenant_id,definition_id,schedule_code,schedule_name,scheduler_type,
                    execution_mode,schedule_type,cron_expression,timezone,payload,concurrency_policy,misfire_policy,
                    max_attempts,timeout_seconds,status,next_trigger_at,created_at,updated_at,execution_scope)
                values(?,1,800,?,'Retention','SPRING','ASYNC_JOB','CRON',?,'Asia/Shanghai',?::jsonb,
                    'SKIP_IF_RUNNING','SKIP',3,1800,'ENABLED',?,now(),now(),'PLATFORM')
                """,id,code,cron,payload,Timestamp.from(Instant.now().plusSeconds(86400)));
    }
}
