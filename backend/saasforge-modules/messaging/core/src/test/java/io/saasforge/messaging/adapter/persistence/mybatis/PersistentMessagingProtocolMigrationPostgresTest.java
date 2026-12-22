package io.saasforge.messaging.adapter.persistence.mybatis;

import io.saasforge.testsupport.PlatformSchemaFixture;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Testcontainers
class PersistentMessagingProtocolMigrationPostgresTest {
    @Container
    static final PostgreSQLContainer DATABASE = new PostgreSQLContainer("postgres:18-alpine");
    private JdbcTemplate jdbc;

    @BeforeEach
    void initializeSchema() throws Exception {
        var source = new DriverManagerDataSource(DATABASE.getJdbcUrl(), DATABASE.getUsername(), DATABASE.getPassword());
        jdbc = new JdbcTemplate(source);
        jdbc.execute("drop schema public cascade");
        jdbc.execute("create schema public");
        PlatformSchemaFixture.initialize(source);
        PlatformSchemaFixture.seedScope(source, 11L, 1L);
    }

    @Test
    void newOutboxAndConsumptionRequireProtocolTwoAndExactAcceptedIdentity() {
        assertThatThrownBy(() -> insertOutbox(null)).hasMessageContaining("MESSAGING_PROTOCOL_2_REQUIRED");
        assertThatThrownBy(() -> insertConsumption(null)).hasMessageContaining("MESSAGING_PROTOCOL_2_REQUIRED");

        insertOutbox(2);
        insertConsumption(2);
        assertThatThrownBy(() -> jdbc.update("update messaging_outbox_message set connection_id=9 where outbox_id=101"))
                .isInstanceOf(DataAccessException.class).hasMessageContaining("MESSAGING_ACCEPTED_IDENTITY_IMMUTABLE");
        assertThatThrownBy(() -> jdbc.update("update messaging_consume_log set connection_id=9 where consume_log_id=201"))
                .isInstanceOf(DataAccessException.class).hasMessageContaining("MESSAGING_ACCEPTED_IDENTITY_IMMUTABLE");
        assertThat(jdbc.queryForObject("select connection_id from messaging_outbox_message where outbox_id=101", Long.class))
                .isEqualTo(1L);
        assertThat(jdbc.queryForObject("select connection_id from messaging_consume_log where consume_log_id=201", Long.class))
                .isEqualTo(1L);
    }

    private void insertOutbox(Integer protocol) {
        jdbc.update("""
                insert into messaging_outbox_message(outbox_id,protocol_version,tenant_id,source_app_id,execution_scope,
                    message_id,message_key,channel_code,broker_type,status,max_attempts,next_run_at,created_at,updated_at,
                    connection_id,connection_revision_id,binding_revision_id,binding_scope,binding_app_id)
                values(101,?,1,11,'APP','outbox-fixture','key','async-job','KAFKA','SENT',3,now(),now(),now(),
                    1,2,3,'APP',11)
                """, protocol);
    }

    private void insertConsumption(Integer protocol) {
        jdbc.update("""
                insert into messaging_consume_log(consume_log_id,protocol_version,tenant_id,source_app_id,execution_scope,
                    message_id,message_key,channel_code,consumer_code,broker_type,status,attempts,first_consumed_at,
                    last_consumed_at,created_at,updated_at,connection_id,connection_revision_id,subscription_id,
                    subscription_revision_id,binding_revision_id,published_connection_revision_id,frame_digest)
                values(201,?,1,11,'APP','consume-fixture','key','async-job','worker','KAFKA','SUCCEEDED',1,
                    now(),now(),now(),now(),1,2,4,5,3,2,repeat('a',64))
                """, protocol);
    }
}
