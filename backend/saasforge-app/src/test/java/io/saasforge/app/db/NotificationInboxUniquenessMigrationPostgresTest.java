package io.saasforge.app.db;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Testcontainers
class NotificationInboxUniquenessMigrationPostgresTest {
    @Container
    private static final PostgreSQLContainer DATABASE = new PostgreSQLContainer("postgres:18-alpine");
    private DriverManagerDataSource source;
    private JdbcTemplate jdbc;

    @BeforeEach
    void initializeCurrentSchema() {
        source = new DriverManagerDataSource(DATABASE.getJdbcUrl(), DATABASE.getUsername(), DATABASE.getPassword());
        jdbc = new JdbcTemplate(source);
        jdbc.execute("drop schema public cascade");
        jdbc.execute("create schema public");
        Flyway.configure().dataSource(source).locations("classpath:db/migration").load().migrate();
    }

    @Test
    void rejectsDuplicateDeliveryAndPreservesReadAndArchivedState() {
        insertInbox(501, 201, "READ");
        insertInbox(502, 202, "ARCHIVED");
        var before = jdbc.queryForList("select * from inbox_message order by id");
        assertThatThrownBy(() -> insertInbox(503, 201, "UNREAD"))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("uk_inbox_message_delivery");
        assertThat(jdbc.queryForList("select * from inbox_message order by id")).isEqualTo(before);
        assertThat(jdbc.queryForObject("select count(*) from pg_constraint where contype='f'", Integer.class)).isZero();
    }

    private void insertInbox(long id, long delivery, String status) {
        jdbc.update("""
                insert into inbox_message(id,tenant_id,delivery_id,recipient_type,recipient_id,title,content,
                    content_format,biz_type,biz_id,status,created_at,updated_at)
                values (?,7,?,'CUSTOMER','customer-fixture','Inbox','Message content',
                    'PLAIN_TEXT','technical','notification-test',?,now(),now())
                """, id, delivery, status);
    }
}
