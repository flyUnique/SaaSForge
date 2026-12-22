package io.saasforge.notification.application;

import io.saasforge.notification.adapter.persistence.mybatis.InboxMessageMapper;
import io.saasforge.notification.adapter.persistence.mybatis.MessageDeliveryMapper;
import io.saasforge.notification.adapter.persistence.mybatis.MessageRequestMapper;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.mybatis.spring.transaction.SpringManagedTransactionFactory;
import org.postgresql.ds.PGSimpleDataSource;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Testcontainers(disabledWithoutDocker = true)
class NotificationSecretMaintenancePostgresTest {
    @Container
    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");

    @Test
    void restoresPersistedScopesErasesAllCopiesAndRollsBackTheWholeOwnerBatchOnFailure() {
        var ds = new PGSimpleDataSource();
        ds.setURL(POSTGRES.getJdbcUrl()); ds.setUser(POSTGRES.getUsername()); ds.setPassword(POSTGRES.getPassword());
        var jdbc = new JdbcTemplate(ds);
        jdbc.execute("create table message_request(id bigint primary key, tenant_id bigint, source_app_id bigint, variable_snapshot jsonb, content_redacted_at timestamptz, version_no bigint default 0)");
        jdbc.execute("create table message_delivery(id bigint primary key, channel text default 'EMAIL', tenant_id bigint, request_id bigint, status text, subject_snapshot text, body_snapshot text, channel_payload_snapshot jsonb, provider_error_message text, provider_error_code text, next_retry_at timestamptz, version_no bigint default 0, "
                + "smtp_data_version bigint, wrapped_sms_effect_version bigint, dingtalk_effect_version bigint)");
        jdbc.execute("create table inbox_message(id bigint primary key, tenant_id bigint, delivery_id bigint, title text, content text, action_payload jsonb, constraint force_rollback check(content <> '[REDACTED]'))");
        Instant now = Instant.parse("2026-10-16T08:00:00Z");
        for (long id = 1; id <= 5; id++) {
            long tenantId = id <= 2 || id == 5 ? 7L : 8L;
            String deadline = (id == 5 ? now.plusSeconds(1) : now).toString();
            jdbc.update("insert into message_request(id,tenant_id,source_app_id,variable_snapshot) values (?,?,?,?::jsonb)", id, tenantId, id % 2 == 0 ? 12L : 11L,
                    "{\"notificationSecret\":{\"expiresAt\":\"" + deadline + "\",\"ciphertext\":\"secret\"}}");
            jdbc.update("insert into message_delivery(id,tenant_id,request_id,status,body_snapshot,channel_payload_snapshot) values (?,?,?,'RETRYING','secret','{\"notificationSecret\":{\"ciphertext\":\"secret\"}}')", id, tenantId, id);
            jdbc.update("insert into inbox_message(id,tenant_id,delivery_id,title,content,action_payload) values (?,?,?,'secret','secret','{}')", id, tenantId, id);
        }
        var configuration = new Configuration(new Environment("test", new SpringManagedTransactionFactory(), ds));
        configuration.addMapper(MessageRequestMapper.class); configuration.addMapper(MessageDeliveryMapper.class); configuration.addMapper(InboxMessageMapper.class);
        var session = new SqlSessionTemplate(new SqlSessionFactoryBuilder().build(configuration));
        try (var context = new AnnotationConfigApplicationContext()) {
            context.register(TransactionConfiguration.class);
            context.registerBean(PlatformTransactionManager.class, () -> new DataSourceTransactionManager(ds));
            context.registerBean(NotificationSecretCleanupService.class, () -> new NotificationSecretCleanupService(
                    session.getMapper(MessageRequestMapper.class), session.getMapper(MessageDeliveryMapper.class), session.getMapper(InboxMessageMapper.class)));
            context.refresh();
            var service = context.getBean(NotificationSecretCleanupService.class);
            assertThatThrownBy(() -> service.expireAndClearBatch(now, 2)).isInstanceOf(RuntimeException.class);
            assertThat(jdbc.queryForObject("select count(*) from message_delivery where status='RETRYING' and version_no=0", Integer.class)).isEqualTo(5);
            jdbc.execute("alter table inbox_message drop constraint force_rollback");
            assertThat(service.expireAndClearBatch(now, 2)).isEqualTo(2);
            assertThat(jdbc.queryForObject("select count(*) from message_request where variable_snapshot ? 'notificationSecretErased'", Integer.class)).isEqualTo(2);
            assertThat(service.expireAndClearBatch(now, 2)).isEqualTo(2);
            assertThat(service.expireAndClearBatch(now, 2)).isZero();
            assertThat(jdbc.queryForObject("select count(*) from message_request", Integer.class)).isEqualTo(5);
            assertThat(jdbc.queryForObject("select count(*) from message_delivery where status='FAILED' and body_snapshot='[REDACTED]' and version_no=1", Integer.class)).isEqualTo(4);
            assertThat(jdbc.queryForObject("select count(*) from inbox_message where content='[REDACTED]'", Integer.class)).isEqualTo(4);
            assertThat(jdbc.queryForObject("select status from message_delivery where id=5", String.class)).isEqualTo("RETRYING");
            jdbc.update("insert into message_request(id,tenant_id,source_app_id,variable_snapshot) values (6,null,11,?::jsonb)",
                    "{\"notificationSecret\":{\"expiresAt\":\"" + now + "\",\"ciphertext\":\"secret\"}}");
            assertThatThrownBy(() -> service.expireAndClearBatch(now, 2))
                    .isInstanceOf(RuntimeException.class).hasStackTraceContaining("requires explicit resource, tenant and App IDs");
            assertThat(jdbc.queryForObject("select tenant_id is null and variable_snapshot ? 'notificationSecret' from message_request where id=6", Boolean.class)).isTrue();
        }
    }

    @org.springframework.context.annotation.Configuration(proxyBeanMethods = false)
    @EnableTransactionManagement
    static class TransactionConfiguration { }
}
