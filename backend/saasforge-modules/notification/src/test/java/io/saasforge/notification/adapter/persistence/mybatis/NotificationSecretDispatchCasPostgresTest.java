package io.saasforge.notification.adapter.persistence.mybatis;

import io.saasforge.notification.application.NotificationSecretCodec;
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
import java.sql.Timestamp;
import java.util.List;
import static org.assertj.core.api.Assertions.assertThat;

@Testcontainers(disabledWithoutDocker = true)
class NotificationSecretDispatchCasPostgresTest {
    @Container private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");

    @Test void expiredRowsWinAgainstBothLateRetryAndSuccessAndCasPreservesScope() {
        var ds=new PGSimpleDataSource(); ds.setURL(POSTGRES.getJdbcUrl()); ds.setUser(POSTGRES.getUsername()); ds.setPassword(POSTGRES.getPassword());
        var jdbc=new JdbcTemplate(ds);
        jdbc.execute("create table message_request(id bigint primary key,tenant_id bigint,source_app_id bigint,variable_snapshot jsonb,content_redacted_at timestamptz,version_no bigint default 0)");
        jdbc.execute("""
                create table message_delivery(id bigint primary key,channel text default 'EMAIL',tenant_id bigint,request_id bigint,status text,
                subject_snapshot text,body_snapshot text,channel_payload_snapshot jsonb,next_retry_at timestamptz,attempts int,
                provider_code text,channel_account_id bigint,provider_message_id text,provider_status text,provider_error_code text,
                provider_error_message text,sent_at timestamptz,delivered_at timestamptz,failed_at timestamptz,updated_at timestamptz,version_no bigint,
                smtp_data_version bigint,wrapped_sms_effect_version bigint,dingtalk_effect_version bigint)
                """);
        Instant now=Instant.parse("2026-10-16T08:00:00Z");
        String payload="{\"notificationSecret\":{\"expiresAt\":\"2026-10-16T08:00:00Z\",\"ciphertext\":\"secret\"}}";
        String livePayload=payload.replace("2026-10-16T08:00:00Z","2026-10-16T08:01:00Z");
        for (long id=1;id<=3;id++) {
            String persistedPayload=id==3?livePayload:payload;
            jdbc.update("insert into message_request(id,tenant_id,source_app_id,variable_snapshot) values (?,7,11,?::jsonb)",id,persistedPayload);
            jdbc.update("insert into message_delivery(id,tenant_id,request_id,status,body_snapshot,channel_payload_snapshot,version_no,updated_at) values (?,7,?,'SENDING','[REDACTED]',?::jsonb,2,?)",id,id,persistedPayload,Timestamp.from(now.minusSeconds(1)));
        }
        var config=new Configuration(new Environment("test",new JdbcTransactionFactory(),ds));
        config.addMapper(MessageDeliveryMapper.class); config.addMapper(MessageRequestMapper.class);
        try(var session=new SqlSessionFactoryBuilder().build(config).openSession(true)) {
            var deliveries=session.getMapper(MessageDeliveryMapper.class); var requests=session.getMapper(MessageRequestMapper.class);
            var retry=result(1L,"RETRYING",payload,now); var success=result(2L,"SENT",NotificationSecretCodec.ERASED,now);
            assertThat(deliveries.compareAndSetSecretDelivery(12L,2L,retry)).isZero();
            var wrongTenant=result(1L,"RETRYING",payload,now); wrongTenant.tenantId=8L;
            assertThat(deliveries.compareAndSetSecretDelivery(11L,2L,wrongTenant)).isZero();
            assertThat(deliveries.expireSecretDeliveries(7L,11L,List.of(1L,2L))).isEqualTo(2);
            assertThat(requests.clearExpiredSecrets(7L,11L,now,List.of(1L,2L))).isEqualTo(2);
            assertThat(deliveries.compareAndSetSecretDelivery(11L,2L,retry)).isZero();
            assertThat(deliveries.compareAndSetSecretDelivery(11L,2L,success)).isZero();
            assertThat(jdbc.queryForObject("select count(*) from message_delivery where id in (1,2) and status='FAILED' and channel_payload_snapshot->>'notificationSecretErased'='true' and version_no=3",Integer.class)).isEqualTo(2);
            jdbc.update("insert into message_request(id,tenant_id,source_app_id,variable_snapshot) values (4,7,11,?::jsonb)",payload);
            jdbc.update("insert into message_delivery(id,channel,tenant_id,request_id,status,body_snapshot,channel_payload_snapshot,version_no,updated_at) values (4,'HTTP_CALLBACK',7,4,'SENDING','[REDACTED]',?::jsonb,2,?)",payload,Timestamp.from(now));
            assertThat(deliveries.expireSecretDeliveries(7L,11L,List.of(4L))).isEqualTo(1);
            assertThat(jdbc.queryForObject("select status from message_delivery where id=4",String.class)).isEqualTo("SENDING");
            assertThat(jdbc.queryForObject("select channel_payload_snapshot->>'notificationSecretErased' from message_delivery where id=4",String.class)).isEqualTo("true");
            // A still-current dispatch can retry once, and the same result cannot overwrite it twice.
            assertThat(deliveries.compareAndSetSecretDelivery(11L,2L,result(3L,"RETRYING",livePayload,now))).isEqualTo(1);
            assertThat(deliveries.compareAndSetSecretDelivery(11L,2L,result(3L,"SENT",NotificationSecretCodec.ERASED,now))).isZero();
        }
    }

    private static MessageDeliveryEntity result(Long id,String status,String payload,Instant now) {
        var entity=new MessageDeliveryEntity(); entity.id=id;entity.tenantId=7L;entity.requestId=id;entity.status=status;
        entity.bodySnapshot="[REDACTED]";entity.channelPayloadSnapshot=payload;entity.attempts=1;entity.updatedAt=now;entity.versionNo=3L;
        return entity;
    }
}
