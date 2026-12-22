package io.saasforge.app.messaging;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.postgresql.PostgreSQLContainer;

import static org.assertj.core.api.Assertions.assertThat;

class NotificationRoutingUpgradePostgresTest {
    @Test
    void systemRequestsKeepTheirExecutionSourceWithoutAnImplicitRoutingRevision() {
        try (var database = new PostgreSQLContainer("postgres:18-alpine")) {
            database.start();
            var source = new DriverManagerDataSource(database.getJdbcUrl(), database.getUsername(), database.getPassword());
            Flyway.configure().dataSource(source).locations("classpath:db/migration").load().migrate();
            var jdbc = new JdbcTemplate(source);
            jdbc.update("""
                    insert into message_request(id,tenant_id,source_app_id,request_source,message_type,biz_type,biz_id,
                        idempotency_key,status,retention_class,variable_snapshot,recipient_snapshot,created_by_type,
                        execution_reference,created_at,updated_at,version_no)
                    values (991,1,1,'SYSTEM','OPERATIONS','fixture','1','system-request','COMPLETED','OPERATIONAL',
                        '{}','{"recipients":[],"strategies":[]}','SYSTEM','fixture:system-request',now(),now(),0)
                    """);
            var request = jdbc.queryForMap("select rule_revision_id,mq_binding_code,created_by_id,execution_reference from message_request where id=991");
            assertThat(request.get("rule_revision_id")).isNull();
            assertThat(request.get("mq_binding_code")).isNull();
            assertThat(request.get("created_by_id")).isNull();
            assertThat(request.get("execution_reference")).isEqualTo("fixture:system-request");
        }
    }
}
