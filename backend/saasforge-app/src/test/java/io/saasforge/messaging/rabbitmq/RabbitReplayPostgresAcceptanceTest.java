package io.saasforge.messaging.rabbitmq;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.spring.MybatisSqlSessionFactoryBean;
import com.rabbitmq.client.AMQP;
import com.rabbitmq.client.Channel;
import com.rabbitmq.client.ConnectionFactory;
import com.rabbitmq.client.GetResponse;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.messaging.adapter.persistence.mybatis.consume.MessageConsumeLogMapper;
import io.saasforge.messaging.adapter.persistence.mybatis.consume.MybatisPlusMessageConsumeLogRepository;
import io.saasforge.messaging.asynctask.adapter.persistence.mybatis.AsyncJobMessageTargetMapper;
import io.saasforge.messaging.asynctask.adapter.persistence.mybatis.MybatisPlusAsyncJobMessageTargetRepository;
import io.saasforge.messaging.core.MessageBrokerType;
import io.saasforge.messaging.core.MessageChannel;
import io.saasforge.messaging.core.MessageConsumeStartResult;
import io.saasforge.messaging.core.MessageConsumerDispatcher;
import io.saasforge.messaging.core.MessageDestination;
import io.saasforge.messaging.core.MessageEnvelope;
import io.saasforge.messaging.core.MessagePublishMode;
import io.saasforge.messaging.core.MessageTargetReference;
import io.saasforge.messaging.core.MessageTransportHeaders;
import io.saasforge.messaging.core.MessagingTargetResolver;
import io.saasforge.messaging.core.ResolvedMessageTarget;
import io.saasforge.messaging.core.ResolvedSubscription;
import io.saasforge.messaging.core.config.BindingRevisionReference;
import io.saasforge.messaging.core.config.MessagingConfigurationStatus;
import io.saasforge.messaging.core.config.MessagingInitialPosition;
import io.saasforge.messaging.core.config.MessagingSubscription;
import io.saasforge.messaging.core.config.MessagingSubscriptionRevision;
import io.saasforge.messaging.core.config.RabbitConnectionSettings;
import io.saasforge.messaging.core.config.SubscriptionSettings;
import io.saasforge.messaging.port.MessageHandler;
import io.saasforge.security.ExecutionScope;
import io.saasforge.testsupport.PlatformSchemaFixture;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.support.DefaultMessagePropertiesConverter;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Real quorum redeliveries and PostgreSQL receipts through the production AMQP converter, endpoint and dispatcher.
 * The fixed target resolver supplies the registered fixture route; this does not exercise credential admission. */
@Testcontainers
class RabbitReplayPostgresAcceptanceTest {
    private static final String PASSWORD = UUID.randomUUID().toString();
    @Container static final PostgreSQLContainer DATABASE = new PostgreSQLContainer("postgres:18-alpine");
    @Container static final GenericContainer<?> RABBIT = new GenericContainer<>("rabbitmq:3.13-management-alpine")
            .withExposedPorts(5672).withEnv("RABBITMQ_DEFAULT_USER", "fixture")
            .withEnv("RABBITMQ_DEFAULT_PASS", PASSWORD).withEnv("RABBITMQ_SERVER_ADDITIONAL_ERL_ARGS", "+S 2:2")
            .withCreateContainerCmdModifier(command -> command.getHostConfig().withPortBindings(
                    new com.github.dockerjava.api.model.PortBinding(
                            com.github.dockerjava.api.model.Ports.Binding.bindIpAndPort("127.0.0.1", 0),
                            new com.github.dockerjava.api.model.ExposedPort(5672))));
    static JdbcTemplate jdbc;
    static MybatisPlusMessageConsumeLogRepository receipts;
    static MybatisPlusAsyncJobMessageTargetRepository jobTargets;

    @BeforeAll static void initialize() throws Exception {
        var dataSource = new DriverManagerDataSource(DATABASE.getJdbcUrl(), DATABASE.getUsername(), DATABASE.getPassword());
        Flyway.configure().dataSource(dataSource).locations("classpath:db/migration").load().migrate();
        PlatformSchemaFixture.seedScope(dataSource, 11L, 1L);
        jdbc = new JdbcTemplate(dataSource);
        for (String id : List.of("legacy-outbox", "legacy-no-outbox", "legacy-retry")) {
            jdbc.update("""
                    insert into messaging_consume_log(consume_log_id,protocol_version,execution_scope,tenant_id,source_app_id,
                        message_id,message_key,channel_code,consumer_code,broker_type,status,attempts,first_consumed_at,last_consumed_at,
                        trace_id,created_at,updated_at,connection_id,connection_revision_id,subscription_id,subscription_revision_id,
                        binding_revision_id,published_connection_revision_id)
                    values (?,2,'APP',1,11,?,'async-job:9','async-job','worker','RABBITMQ','SUCCEEDED',1,now(),now(),
                        'trace','1970-01-01T00:00:00Z',now(),101,102,401,402,301,102)
                    """, id.equals("legacy-outbox") ? 701L : id.equals("legacy-no-outbox") ? 702L : 705L, id);
        }
        seedOutbox("legacy-outbox", 703L);
        seedOutbox("job-provenance", 704L);
        seedOutbox("legacy-retry", 706L);
        jdbc.update("update messaging_consume_log set status='FAILED' where message_id='legacy-retry'");
        var config = new MybatisConfiguration();
        config.addMapper(MessageConsumeLogMapper.class);
        config.addMapper(AsyncJobMessageTargetMapper.class);
        var factory = new MybatisSqlSessionFactoryBean();
        factory.setDataSource(dataSource);
        factory.setConfiguration(config);
        var session = new SqlSessionTemplate(factory.getObject());
        receipts = new MybatisPlusMessageConsumeLogRepository(session.getMapper(MessageConsumeLogMapper.class), Clock.systemUTC());
        jobTargets = new MybatisPlusAsyncJobMessageTargetRepository(session.getMapper(AsyncJobMessageTargetMapper.class));
    }

    private static void seedOutbox(String messageId, Long id) {
        jdbc.update("""
                insert into messaging_outbox_message(outbox_id,protocol_version,execution_scope,tenant_id,source_app_id,
                    message_id,message_key,channel_code,broker_type,status,max_attempts,next_run_at,created_at,updated_at,trace_id,
                    connection_id,connection_revision_id,binding_revision_id,binding_scope,binding_app_id,payload,headers_payload)
                values (?,2,'APP',1,11,?,'async-job:9','async-job','RABBITMQ','SENT',3,now(),
                    '1970-01-01T00:00:00Z',now(),'trace',101,102,301,'APP',11,'{"jobId":"9"}',
                    '{"messageType":"async-job","x-publisher":"stable","x-death":"publisher-supplied","x-acquired-count":"7"}')
                """, id, messageId);
    }

    @Test void quorumFailedRetrySucceededDuplicateAndDeadLetterReturnRetainOnePublication() throws Exception {
        var calls = new AtomicInteger();
        var slot = subscription("failed");
        var endpoint = endpoint(slot, envelope -> {
            assertThat(envelope.headers()).containsEntry("x-acquired-count", "7");
            if (calls.get() > 0) assertThat(envelope.headers()).containsKey("x-delivery-count");
            if (calls.incrementAndGet() == 1) throw new IllegalStateException("fixture first delivery fails");
        });
        try (var connection = connection(); var channel = connection.createChannel()) {
            topology(channel, slot);
            publish(channel, slot, frame("failed", slot));
            var first = delivery(channel, slot.revision().physicalQueue());
            assertThatThrownBy(() -> endpoint.receive(convert(first, slot))).hasMessage("fixture first delivery fails");
            assertThat(status("failed")).isEqualTo("FAILED");
            channel.basicReject(first.getEnvelope().getDeliveryTag(), true);
            var retry = delivery(channel, slot.revision().physicalQueue());
            assertThat(((Number) retry.getProps().getHeaders().get("x-delivery-count")).longValue()).isGreaterThan(0);
            endpoint.receive(convert(retry, slot));
            assertThat(status("failed")).isEqualTo("SUCCEEDED");
            channel.basicReject(retry.getEnvelope().getDeliveryTag(), true);
            var duplicate = delivery(channel, slot.revision().physicalQueue());
            endpoint.receive(convert(duplicate, slot));
            assertThat(calls).hasValue(2);
            // Two real dead-letter hops return to the original registered physical destination.
            channel.basicReject(duplicate.getEnvelope().getDeliveryTag(), false);
            var dead = delivery(channel, slot.revision().physicalQueue() + "-retry");
            channel.basicReject(dead.getEnvelope().getDeliveryTag(), false);
            var returned = delivery(channel, slot.revision().physicalQueue());
            assertThat(returned.getProps().getHeaders()).containsKey("x-death").containsKey("x-first-death-queue");
            endpoint.receive(convert(returned, slot));
            assertThat(calls).hasValue(2);
            channel.basicAck(returned.getEnvelope().getDeliveryTag(), false);
            assertThat(jdbc.queryForObject("select attempts from messaging_consume_log where message_id='failed'", Integer.class)).isEqualTo(2);
        }
    }

    @Test void staleProcessingQuorumRedeliveryCanResume() throws Exception {
        var slot = subscription("stale");
        var calls = new AtomicInteger();
        try (var connection = connection(); var channel = connection.createChannel()) {
            topology(channel, slot);
            publish(channel, slot, frame("stale", slot));
            var first = delivery(channel, slot.revision().physicalQueue());
            new RabbitMessageListenerEndpoint(slot, (envelope, source) ->
                    assertThat(receipts.tryStart(envelope, source).status()).isEqualTo(MessageConsumeStartResult.Status.STARTED))
                    .receive(convert(first, slot));
            jdbc.update("update messaging_consume_log set last_consumed_at=now()-interval '10 minutes' where message_id='stale'");
            channel.basicReject(first.getEnvelope().getDeliveryTag(), true);
            var retry = delivery(channel, slot.revision().physicalQueue());
            endpoint(slot, envelope -> calls.incrementAndGet()).receive(convert(retry, slot));
            channel.basicAck(retry.getEnvelope().getDeliveryTag(), false);
            assertThat(calls).hasValue(1);
            assertThat(status("stale")).isEqualTo("SUCCEEDED");
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"legacy-outbox", "legacy-no-outbox", "job-provenance", "legacy-retry"})
    void legacyOutboxAndJobProvenanceIgnoreBrokerMetadataButBindPublisherHeaders(String id) throws Exception {
        var slot = subscription(id);
        var calls = new AtomicInteger();
        var endpoint = endpoint(slot, envelope -> {
            assertThat(envelope.headers()).containsEntry("x-acquired-count", "7");
            assertThat(envelope.headers().get("x-death")).contains("rejected");
            calls.incrementAndGet();
        });
        try (var connection = connection(); var channel = connection.createChannel()) {
            topology(channel, slot);
            publish(channel, slot, frame(id, slot));
            var first = delivery(channel, slot.revision().physicalQueue());
            channel.basicReject(first.getEnvelope().getDeliveryTag(), false);
            var dead = delivery(channel, slot.revision().physicalQueue() + "-retry");
            channel.basicReject(dead.getEnvelope().getDeliveryTag(), false);
            var returned = delivery(channel, slot.revision().physicalQueue());
            assertThat(returned.getProps().getHeaders()).containsKey("x-death");
            var message = convert(returned, slot);
            if (id.equals("job-provenance")) {
                var parsed = new AtomicReference<MessageEnvelope>();
                new RabbitMessageListenerEndpoint(slot, (envelope, source) -> parsed.set(envelope)).receive(message);
                assertThat(jobTargets.hasDispatchedFrame(parsed.get())).isTrue();
                message.getMessageProperties().setHeader("x-publisher", "changed");
                new RabbitMessageListenerEndpoint(slot, (envelope, source) -> parsed.set(envelope)).receive(message);
                assertThat(jobTargets.hasDispatchedFrame(parsed.get())).isFalse();
            } else {
                endpoint.receive(message);
                assertThat(calls).hasValue(id.equals("legacy-retry") ? 1 : 0);
                if (!id.equals("legacy-no-outbox")) {
                    message.getMessageProperties().setHeader("x-publisher", "changed");
                    assertThatThrownBy(() -> endpoint.receive(message)).hasMessage("MESSAGE_CONSUME_RECEIPT_MISMATCH");
                }
            }
            channel.basicAck(returned.getEnvelope().getDeliveryTag(), false);
            if (!id.equals("legacy-no-outbox")) {
                assertThat(jdbc.queryForObject("select headers_payload->>'x-death' from messaging_outbox_message where message_id=?",
                        String.class, id)).isEqualTo("publisher-supplied");
                assertThat(jdbc.queryForObject("select headers_payload->>'x-acquired-count' from messaging_outbox_message where message_id=?",
                        String.class, id)).isEqualTo("7");
            }
            assertThat(jdbc.queryForObject("select count(*) from messaging_consume_log where consume_log_id in (701,702) and frame_digest is null", Long.class)).isEqualTo(2L);
        }
    }

    @Test void canonicalReplayAcceptsEquivalentIdsAndInstantButDeniesChangedPublisherFacts() throws Exception {
        var slot = subscription("canonical");
        var calls = new AtomicInteger();
        var endpoint = endpoint(slot, envelope -> calls.incrementAndGet());
        var original = frame("canonical", slot);
        try (var connection = connection(); var channel = connection.createChannel()) {
            topology(channel, slot);
            publish(channel, slot, original);
            var first = delivery(channel, slot.revision().physicalQueue());
            endpoint.receive(convert(first, slot));
            channel.basicAck(first.getEnvelope().getDeliveryTag(), false);
            var headers = new LinkedHashMap<String, Object>(MessageTransportHeaders.transportHeaders(original));
            for (String name : List.of("tenantId", "sourceAppId", "bindingAppId", "bindingRevisionId", "connectionId", "connectionRevisionId")) {
                headers.put(name, "00" + headers.get(name));
            }
            headers.put("createdAt", "1970-01-01T01:00:00.000000000+01:00");
            channel.basicPublish("jobs-canonical", "work", new AMQP.BasicProperties.Builder().headers(headers).build(), original.payload().getBytes(StandardCharsets.UTF_8));
            var equivalent = delivery(channel, slot.revision().physicalQueue());
            endpoint.receive(convert(equivalent, slot));
            channel.basicAck(equivalent.getEnvelope().getDeliveryTag(), false);
            assertThat(calls).hasValue(1);
            for (String mutation : List.of("body", "instant", "custom", "target", "custom-prefix")) {
                var changed = new LinkedHashMap<>(headers);
                String body = original.payload();
                if (mutation.equals("body")) body = "{\"jobId\": \"8\"}";
                if (mutation.equals("instant")) changed.put("createdAt", "1970-01-01T00:00:00.000000001Z");
                if (mutation.equals("custom")) changed.put("x-publisher", "changed");
                if (mutation.equals("target")) changed.put("bindingRevisionId", "999");
                if (mutation.equals("custom-prefix")) changed.put("x-death-custom", "publisher-owned");
                channel.basicPublish("jobs-canonical", "work", new AMQP.BasicProperties.Builder().headers(changed).build(), body.getBytes(StandardCharsets.UTF_8));
                var altered = delivery(channel, slot.revision().physicalQueue());
                assertThatThrownBy(() -> endpoint.receive(convert(altered, slot))).hasMessage("MESSAGE_CONSUME_RECEIPT_MISMATCH");
                channel.basicAck(altered.getEnvelope().getDeliveryTag(), false);
            }
            assertThat(calls).hasValue(1);
        }
    }

    private static RabbitMessageListenerEndpoint endpoint(ResolvedSubscription slot, java.util.function.Consumer<MessageEnvelope> action) {
        var resolver = mock(MessagingTargetResolver.class);
        when(resolver.restore(any(), any(), any(), any())).thenReturn(slot.target());
        MessageHandler handler = new MessageHandler() {
            @Override public String consumerCode() { return "worker"; }
            @Override public String channelCode() { return "async-job"; }
            @Override public void handle(MessageEnvelope envelope) { action.accept(envelope); }
        };
        return new RabbitMessageListenerEndpoint(slot,
                new MessageConsumerDispatcher(receipts, resolver, () -> List.of(handler), Clock.systemUTC(), ignored -> true));
    }

    private static ResolvedSubscription subscription(String suffix) {
        var owner = MetadataOwner.app(11L);
        var ref = new MessageTargetReference(owner, 301L, 101L, 102L);
        var target = new ResolvedMessageTarget(ref, new MessageChannel("async-job", MessageBrokerType.RABBITMQ,
                MessagePublishMode.RELIABLE_OUTBOX, new MessageDestination(Map.of("exchange", "jobs-" + suffix, "routing-key", "work"))), owner,
                new RabbitConnectionSettings(List.of("127.0.0.1:" + RABBIT.getMappedPort(5672)), "/", false, Duration.ofSeconds(5)));
        var settings = new SubscriptionSettings("worker", null, suffix, "work", MessagingInitialPosition.NONE, 1);
        var root = new MessagingSubscription(401L, owner, "jobs", "Jobs", "workers", MessagingConfigurationStatus.ACTIVE,
                402L, 1L, 1L, 9001L, Instant.EPOCH, 9001L, Instant.EPOCH);
        return new ResolvedSubscription(root, new MessagingSubscriptionRevision(402L, owner, 401L, 1L,
                new BindingRevisionReference(owner, 301L), 101L, "workers", settings, null, "app-11-sub-401-" + suffix, 9001L, Instant.EPOCH), target);
    }

    private static MessageEnvelope frame(String id, ResolvedSubscription slot) {
        return new MessageEnvelope(ExecutionScope.APP, id, "async-job", "async-job:9", MessageBrokerType.RABBITMQ,
                1L, 11L, "trace", Map.of("messageType", "async-job", "x-publisher", "stable",
                        "x-death", "publisher-supplied", "x-acquired-count", "7"),
                "{\"jobId\": \"9\"}", Instant.EPOCH, slot.target().reference());
    }

    private static com.rabbitmq.client.Connection connection() throws Exception {
        var factory = new ConnectionFactory();
        factory.setHost("127.0.0.1"); factory.setPort(RABBIT.getMappedPort(5672));
        factory.setUsername("fixture"); factory.setPassword(PASSWORD); factory.setAutomaticRecoveryEnabled(false);
        return factory.newConnection();
    }

    private static void topology(Channel channel, ResolvedSubscription slot) throws Exception {
        String exchange = slot.target().channel().destination().require("exchange");
        String queue = slot.revision().physicalQueue();
        channel.exchangeDeclare(exchange, "direct", true);
        channel.exchangeDeclare(exchange + "-retry", "direct", true);
        channel.queueDeclare(queue, true, false, false, Map.of("x-queue-type", "quorum", "x-dead-letter-exchange", exchange + "-retry"));
        channel.queueDeclare(queue + "-retry", true, false, false, Map.of("x-queue-type", "quorum", "x-dead-letter-exchange", exchange));
        channel.queueBind(queue, exchange, "work");
        channel.queueBind(queue + "-retry", exchange + "-retry", "work");
    }

    private static void publish(Channel channel, ResolvedSubscription slot, MessageEnvelope frame) throws Exception {
        channel.basicPublish(slot.target().channel().destination().require("exchange"), "work",
                new AMQP.BasicProperties.Builder().headers(new LinkedHashMap<>(MessageTransportHeaders.transportHeaders(frame))).build(),
                frame.payload().getBytes(StandardCharsets.UTF_8));
    }

    private static GetResponse delivery(Channel channel, String queue) {
        var result = new AtomicReference<GetResponse>();
        await().atMost(Duration.ofSeconds(10)).until(() -> {
            result.set(channel.basicGet(queue, false));
            return result.get() != null;
        });
        return result.get();
    }

    private static Message convert(GetResponse response, ResolvedSubscription slot) {
        var properties = new DefaultMessagePropertiesConverter().toMessageProperties(response.getProps(), response.getEnvelope(), "UTF-8");
        properties.setConsumerQueue(slot.revision().physicalQueue());
        return new Message(response.getBody(), properties);
    }

    private static String status(String id) {
        return jdbc.queryForObject("select status from messaging_consume_log where message_id=?", String.class, id);
    }
}
