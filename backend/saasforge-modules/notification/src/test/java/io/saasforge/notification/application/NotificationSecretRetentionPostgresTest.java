package io.saasforge.notification.application;

import io.saasforge.notification.adapter.persistence.mybatis.MessageRequestMapper;
import io.saasforge.notification.adapter.persistence.mybatis.MessageDeliveryMapper;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;
import org.junit.jupiter.api.Test;
import org.postgresql.ds.PGSimpleDataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import java.time.Instant;
import java.util.List;
import static org.assertj.core.api.Assertions.assertThat;

@Testcontainers(disabledWithoutDocker = true)
class NotificationSecretRetentionPostgresTest {
    @Container private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");
    @Test void expiresSecretCopiesAtDeadlineIncludingRetryWithoutChangingOtherScopes() {
        var ds = new PGSimpleDataSource(); ds.setURL(POSTGRES.getJdbcUrl()); ds.setUser(POSTGRES.getUsername()); ds.setPassword(POSTGRES.getPassword());
        var jdbc = new JdbcTemplate(ds);
        jdbc.execute("create table message_request(id bigint primary key, tenant_id bigint, source_app_id bigint, message_type text default 'VERIFICATION', source_event_type text, variable_snapshot jsonb, content_redacted_at timestamptz, version_no bigint default 0)");
        jdbc.execute("create table message_delivery(id bigint primary key, channel text default 'EMAIL', tenant_id bigint, request_id bigint, status text, subject_snapshot text, body_snapshot text, channel_payload_snapshot jsonb, provider_error_message text, provider_error_code text, next_retry_at timestamptz, version_no bigint default 0, "
                + "smtp_data_version bigint, wrapped_sms_effect_version bigint, dingtalk_effect_version bigint)");
        Instant now = Instant.parse("2026-10-16T08:00:00Z");
        for (long id = 1; id <= 4; id++) {
            String deadline = id == 4 ? now.plusSeconds(1).toString() : now.toString();
            jdbc.update("insert into message_request(id,tenant_id,source_app_id,variable_snapshot) values (?,?,?,?::jsonb)", id, id == 3 ? 8L : 7L, id == 2 ? 12L : 11L, "{\"notificationSecret\":{\"expiresAt\":\"" + deadline + "\",\"ciphertext\":\"ciphertext\"}}");
            jdbc.update("insert into message_delivery(id,tenant_id,request_id,status,body_snapshot,channel_payload_snapshot) values (?,?,?,'RETRYING','[REDACTED]','{}')", id, id == 3 ? 8L : 7L, id);
        }
        var config = new Configuration(new Environment("test", new JdbcTransactionFactory(), ds));
        config.addMapper(MessageRequestMapper.class); config.addMapper(MessageDeliveryMapper.class);
        try (var session = new SqlSessionFactoryBuilder().build(config).openSession(true)) {
            var requests = session.getMapper(MessageRequestMapper.class); var deliveries = session.getMapper(MessageDeliveryMapper.class);
            assertThat(requests.findPlatformDueSecrets(now, 10))
                    .extracting(row -> org.assertj.core.api.Assertions.tuple(row.resourceId(), row.tenantId(), row.sourceAppId()))
                    .containsExactly(org.assertj.core.api.Assertions.tuple(1L, 7L, 11L),
                            org.assertj.core.api.Assertions.tuple(2L, 7L, 12L),
                            org.assertj.core.api.Assertions.tuple(3L, 8L, 11L));
            var ids = requests.lockDueSecretRequests(7L,11L,now,List.of(1L,2L,3L,4L)); assertThat(ids).containsExactly(1L);
            assertThat(deliveries.expireSecretDeliveries(7L,11L,ids)).isEqualTo(1);
            assertThat(requests.clearExpiredSecrets(7L,11L,now,ids)).isEqualTo(1);
            assertThat(jdbc.queryForObject("select status from message_delivery where id=1", String.class)).isEqualTo("FAILED");
            assertThat(jdbc.queryForObject("select variable_snapshot::text from message_request where id=1", String.class)).contains("notificationSecretErased").doesNotContain("ciphertext");
            assertThat(jdbc.queryForObject("select count(*) from message_delivery where status='RETRYING'", Integer.class)).isEqualTo(3);
            assertThat(requests.findPlatformDueSecrets(now, 10)).extracting(row -> row.resourceId()).containsExactly(2L, 3L);
            for (long id=5; id<=6; id++) {
                jdbc.update("insert into message_request(id,tenant_id,source_app_id,variable_snapshot) values (?,?,?,?::jsonb)",id,id==5?7L:8L,id==5?11L:12L,
                        "{\"code\":\"986125\",\"__notificationSecretExpiresAt\":\""+now.plusSeconds(60)+"\"}");
                jdbc.update("insert into message_delivery(id,tenant_id,request_id,status,body_snapshot,channel_payload_snapshot) values (?,?,?,'RETRYING','code 986125','{}')", id,id==5?7L:8L,id);
            }
            var noCodec=new NotificationSecretStartupNormalizer(requests,deliveries,
                    org.mockito.Mockito.mock(io.saasforge.notification.adapter.persistence.mybatis.InboxMessageMapper.class),
                    () -> null,new org.springframework.transaction.support.TransactionTemplate(),java.time.Clock.fixed(now,java.time.ZoneOffset.UTC));
            org.assertj.core.api.Assertions.assertThatThrownBy(noCodec::normalizeBatch)
                    .isInstanceOf(IllegalStateException.class).hasMessageContaining("configured verification code secret");
            var codec=new NotificationSecretCodec(new io.saasforge.security.crypto.AesGcmCredentialCipher(
                    java.util.Map.of("test",new byte[32]),"test",new java.security.SecureRandom()));
            var normalizer=new NotificationSecretStartupNormalizer(requests,deliveries,
                    org.mockito.Mockito.mock(io.saasforge.notification.adapter.persistence.mybatis.InboxMessageMapper.class),
                    () -> codec,new org.springframework.transaction.support.TransactionTemplate(),java.time.Clock.fixed(now,java.time.ZoneOffset.UTC));
            assertThat(normalizer.normalizeBatch()).isFalse();
            assertThat(jdbc.queryForObject("select count(*) from message_request where id in (5,6) and variable_snapshot::text like '%986125%'",Integer.class)).isZero();
            assertThat(jdbc.queryForObject("select count(*) from message_delivery where id in (5,6) and body_snapshot='[REDACTED]' and status='RETRYING'",Integer.class)).isEqualTo(2);
            String protectedVariables=jdbc.queryForObject("select variable_snapshot::text from message_request where id=5",String.class);
            assertThat(codec.open(7L,11L,5L,protectedVariables,now)).contains("986125").doesNotContain("__notificationSecretExpiresAt");
            assertThat(requests.lockLegacySecretRequests(100)).isEmpty();
            assertThat(noCodec.normalizeBatch()).isFalse();
        }
    }
}
