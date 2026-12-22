package io.saasforge.messaging.adapter.persistence.mybatis;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.spring.MybatisSqlSessionFactoryBean;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.messaging.adapter.persistence.mybatis.consume.MessageConsumeLogMapper;
import io.saasforge.messaging.adapter.persistence.mybatis.consume.MybatisPlusMessageConsumeLogRepository;
import io.saasforge.messaging.core.MessageBrokerType;
import io.saasforge.messaging.core.MessageChannel;
import io.saasforge.messaging.core.MessageConsumeStartResult;
import io.saasforge.messaging.core.MessageDestination;
import io.saasforge.messaging.core.MessageEnvelope;
import io.saasforge.messaging.core.MessagePublishMode;
import io.saasforge.messaging.core.MessageReceiveContext;
import io.saasforge.messaging.core.MessageTargetReference;
import io.saasforge.security.ExecutionScope;
import io.saasforge.testsupport.PlatformSchemaFixture;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Testcontainers
class MessagingConnectionConsumeIdentityPostgresTest {
    @Container static final PostgreSQLContainer DATABASE=new PostgreSQLContainer("postgres:18-alpine");
    static MybatisPlusMessageConsumeLogRepository repository;
    static JdbcTemplate jdbc;
    @BeforeAll static void initialize() throws Exception {
        var source=new DriverManagerDataSource(DATABASE.getJdbcUrl(),DATABASE.getUsername(),DATABASE.getPassword());
        Flyway.configure().dataSource(source).locations("classpath:saasforge-test-schema").load().migrate();
        PlatformSchemaFixture.seedScope(source,11L,1L);PlatformSchemaFixture.seedScope(source,11L,2L);PlatformSchemaFixture.seedScope(source,22L,2L);
        jdbc=new JdbcTemplate(source);
        seedLegacyReceipts();
        var config=new MybatisConfiguration();config.addMapper(MessageConsumeLogMapper.class);
        var factory=new MybatisSqlSessionFactoryBean();factory.setDataSource(source);factory.setConfiguration(config);
        repository=new MybatisPlusMessageConsumeLogRepository(new SqlSessionTemplate(factory.getObject()).getMapper(MessageConsumeLogMapper.class),Clock.systemUTC());
    }
    private static void seedLegacyReceipts() {
        jdbc.update("""
                insert into messaging_consume_log(consume_log_id,protocol_version,execution_scope,tenant_id,source_app_id,
                    message_id,message_key,channel_code,consumer_code,broker_type,status,attempts,first_consumed_at,last_consumed_at,trace_id,
                    created_at,updated_at,connection_id,connection_revision_id,subscription_id,subscription_revision_id,
                    binding_revision_id,published_connection_revision_id)
                values (701,2,'APP',1,11,'legacy-with-outbox','key','async-job','worker','KAFKA','SUCCEEDED',1,now(),now(),'trace',
                            '1970-01-01T00:00:00Z',now(),206,1008,501,502,301,1008),
                       (702,2,'APP',1,11,'legacy-without-outbox','key','async-job','worker','KAFKA','SUCCEEDED',1,now(),now(),'trace',
                            '1970-01-01T00:00:00.123457Z',now(),206,1008,501,502,301,1008)
                """);
        jdbc.update("""
                insert into messaging_outbox_message(outbox_id,protocol_version,execution_scope,tenant_id,source_app_id,
                    message_id,message_key,channel_code,broker_type,status,max_attempts,next_run_at,created_at,updated_at,trace_id,
                    connection_id,connection_revision_id,binding_revision_id,binding_scope,binding_app_id,payload,headers_payload)
                values (703,2,'APP',1,11,'legacy-with-outbox','key','async-job','KAFKA','SENT',3,now(),
                    '1970-01-01T00:00:00Z',now(),'trace',206,1008,301,'APP',11,'{"jobId":"9"}','{"messageType":"async-job"}')
                """);
    }
    @Test void twoClustersHandleTheSameMessageIndependentlyAndCredentialRevisionsDoNotResetDeduplication() {
        var one=source(201L,1001L,11L);var two=source(202L,1002L,11L);
        var first=envelope("shared-id",1L,11L,one);
        assertThat(repository.tryStart(first,one).status()).isEqualTo(MessageConsumeStartResult.Status.STARTED);
        assertThat(repository.markSucceeded(ExecutionScope.APP,1L,11L,one.connectionId(),one.consumerCode(),first.messageId(),0L,Instant.now())).isTrue();
        var second=envelope("shared-id",1L,11L,two);
        assertThat(repository.tryStart(second,two).status()).isEqualTo(MessageConsumeStartResult.Status.STARTED);
        assertThat(repository.markSucceeded(ExecutionScope.APP,1L,11L,two.connectionId(),two.consumerCode(),second.messageId(),0L,Instant.now())).isTrue();
        var renewed=source(201L,1003L,11L);
        assertThat(repository.tryStart(first,renewed).status()).isEqualTo(MessageConsumeStartResult.Status.ALREADY_SUCCEEDED);
        assertThat(jdbc.queryForObject("select count(*) from messaging_consume_log where message_id='shared-id'",Long.class)).isEqualTo(2L);
        assertThat(jdbc.queryForObject("select connection_revision_id from messaging_consume_log where connection_id=201 and message_id='shared-id'",Long.class)).isEqualTo(1001L);
    }
    @Test void appAndTenantRemainPartOfTheIdentityAndFinishingAnotherSourcesClaimIsImpossible() {
        for (var pair:List.of(List.of(11L,1L),List.of(11L,2L),List.of(22L,2L))) {
            var source=source(203L,1004L,pair.getFirst());
            var envelope=envelope("scope-id",pair.getLast(),pair.getFirst(),source);
            assertThat(repository.tryStart(envelope,source).status()).isEqualTo(MessageConsumeStartResult.Status.STARTED);
            assertThat(repository.markSucceeded(ExecutionScope.APP,pair.getLast(),pair.getFirst(),999L,source.consumerCode(),envelope.messageId(),0L,Instant.now())).isFalse();
            assertThat(repository.markSucceeded(ExecutionScope.APP,pair.getLast(),pair.getFirst(),203L,source.consumerCode(),envelope.messageId(),0L,Instant.now())).isTrue();
        }
        assertThat(jdbc.queryForObject("select count(*) from messaging_consume_log where message_id='scope-id'",Long.class)).isEqualTo(3L);
    }
    @Test void settledReadRequiresTheExactPublishedIdentityEvenAcrossReceivingRevisions() {
        var first=source(204L,1005L,11L);
        var original=envelope("exact-settlement",1L,11L,first);
        assertThat(repository.hasSucceeded(original,first)).isFalse();
        assertThat(repository.tryStart(original,first).status()).isEqualTo(MessageConsumeStartResult.Status.STARTED);
        assertThat(repository.hasSucceeded(original,first)).isFalse();
        assertThat(repository.markSucceeded(ExecutionScope.APP,1L,11L,first.connectionId(),first.consumerCode(),
                original.messageId(),0L,Instant.now())).isTrue();
        var renewed=source(204L,1006L,11L);
        assertThat(repository.hasSucceeded(original,renewed)).isTrue();
        assertThat(repository.hasSucceeded(envelope(original.messageId(),2L,11L,first),renewed)).isFalse();
        var changed=envelope(original.messageId(),1L,11L,renewed);
        assertThatThrownBy(() -> repository.hasSucceeded(changed,renewed)).hasMessage("MESSAGE_CONSUME_RECEIPT_MISMATCH");
        assertThatThrownBy(() -> repository.tryStart(changed,renewed)).hasMessage("MESSAGE_CONSUME_RECEIPT_MISMATCH");
    }
    @Test void settledReceiptRejectsChangesToTheOriginalWireContents() {
        var source=source(205L,1007L,11L);
        var original=new MessageEnvelope(ExecutionScope.APP,"wire-settlement","async-job","async-job:9",MessageBrokerType.KAFKA,
                1L,11L,"trace",Map.of("alpha","first","beta","last"),"{\"jobId\":\"9\"}",Instant.EPOCH,
                new MessageTargetReference(MetadataOwner.app(11L),301L,source.connectionId(),source.connectionRevisionId()));
        assertThat(repository.tryStart(original,source).status()).isEqualTo(MessageConsumeStartResult.Status.STARTED);
        assertThat(repository.markSucceeded(ExecutionScope.APP,1L,11L,source.connectionId(),source.consumerCode(),
                original.messageId(),0L,Instant.now())).isTrue();
        assertThat(repository.hasSucceeded(original,source)).isTrue();
        var reordered = new java.util.LinkedHashMap<String,String>();
        reordered.put("beta","last");reordered.put("alpha","first");
        assertThat(repository.hasSucceeded(contents(original,reordered,original.payload(),original.createdAt()),source)).isTrue();
        var altered=List.of(contents(original,original.headers(),"{\"jobId\":\"8\"}",original.createdAt()),
                contents(original,original.headers(),original.payload(),original.createdAt().plusNanos(1)),
                contents(original,Map.of("alpha","other","beta","last"),original.payload(),original.createdAt()));
        for (var frame:altered) {
            assertThatThrownBy(() -> repository.hasSucceeded(frame,source)).hasMessage("MESSAGE_CONSUME_RECEIPT_MISMATCH");
            assertThatThrownBy(() -> repository.tryStart(frame,source)).hasMessage("MESSAGE_CONSUME_RECEIPT_MISMATCH");
        }
    }
    @Test void legacyReceiptKeepsAvailableOriginalOutboxProofAndNeverStampsAReplay() {
        var source=source(206L,1008L,11L);
        var reliable=contents(envelope("legacy-with-outbox",1L,11L,source),Map.of("messageType","async-job"),
                "{\"jobId\": \"9\"}",Instant.EPOCH);
        assertThat(repository.hasSucceeded(reliable,source)).isTrue();
        for (var altered:List.of(contents(reliable,reliable.headers(),"{\"jobId\": \"8\"}",reliable.createdAt()),
                contents(reliable,Map.of("messageType","altered"),reliable.payload(),reliable.createdAt()),
                contents(reliable,reliable.headers(),reliable.payload(),reliable.createdAt().plusMillis(1)))) {
            assertThatThrownBy(() -> repository.hasSucceeded(altered,source)).hasMessage("MESSAGE_CONSUME_RECEIPT_MISMATCH");
        }
        var noOriginal=contents(envelope("legacy-without-outbox",1L,11L,source),Map.of(),"direct body",
                Instant.EPOCH.plusNanos(123456900));
        assertThat(repository.hasSucceeded(noOriginal,source)).isTrue();
        assertThat(repository.tryStart(noOriginal,source).status()).isEqualTo(MessageConsumeStartResult.Status.ALREADY_SUCCEEDED);
        assertThatThrownBy(() -> repository.hasSucceeded(contents(noOriginal,noOriginal.headers(),noOriginal.payload(),
                noOriginal.createdAt().plusMillis(1)),source)).hasMessage("MESSAGE_CONSUME_RECEIPT_MISMATCH");
        assertThat(jdbc.queryForObject("select count(*) from messaging_consume_log where consume_log_id in (701,702) and frame_digest is null",Long.class))
                .isEqualTo(2L);
        assertThatThrownBy(() -> jdbc.update("update messaging_consume_log set frame_digest=repeat('a',64) where consume_log_id=701"))
                .hasMessageContaining("MESSAGING_ACCEPTED_IDENTITY_IMMUTABLE");
    }
    private static MessageEnvelope contents(MessageEnvelope original,Map<String,String> headers,String payload,Instant timestamp) {
        return new MessageEnvelope(original.executionScope(),original.messageId(),original.channelCode(),original.messageKey(),
                original.brokerType(),original.tenantId(),original.sourceAppId(),original.traceId(),headers,payload,timestamp,original.target());
    }
    private static MessageReceiveContext source(Long connection,Long revision,Long app) {
        return new MessageReceiveContext(connection,revision,501L,502L,MetadataOwner.app(app),"worker",
                new MessageChannel("async-job",MessageBrokerType.KAFKA,MessagePublishMode.RELIABLE_OUTBOX,new MessageDestination(Map.of("topic","jobs"))));
    }
    private static MessageEnvelope envelope(String id,Long tenant,Long app,MessageReceiveContext source) {
        return new MessageEnvelope(ExecutionScope.APP,id,"async-job","key",MessageBrokerType.KAFKA,tenant,app,"trace",Map.of(),"{}",Instant.EPOCH,
                new MessageTargetReference(MetadataOwner.app(app),301L,source.connectionId(),source.connectionRevisionId()));
    }
}
