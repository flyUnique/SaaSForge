package io.saasforge.app.messaging;

import io.saasforge.messaging.core.MessageEnvelope;
import io.saasforge.testsupport.PlatformSchemaFixture;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInfo;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.Timeout;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;
import java.util.Properties;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@Timeout(value = 4, unit = TimeUnit.MINUTES)
abstract class RealBrokerAcceptanceSupport {
    private static final ObjectMapper JSON = new ObjectMapper();
    private final String broker;
    private PostgreSQLContainer database;
    private RealBrokerFixture fixture;
    private JdbcTemplate jdbc;
    private Path evidence;
    private AcceptanceJvm application;
    private String topic;
    private boolean configured;

    RealBrokerAcceptanceSupport(String broker) {
        this.broker = broker;
    }

    @BeforeAll
    void startOwnedInfrastructure() throws Exception {
        evidence = Path.of("target", "mq-broker-acceptance", broker, UUID.randomUUID().toString()).toAbsolutePath();
        Files.createDirectories(evidence);
        database = new PostgreSQLContainer("postgres:18-alpine");
        database.start();
        var source = new DriverManagerDataSource(database.getJdbcUrl(), database.getUsername(), database.getPassword());
        PlatformSchemaFixture.initialize(source);
        for (long app : new long[]{11, 22}) {
            for (long tenant : new long[]{1, 2}) {
                PlatformSchemaFixture.seedScope(source, app, tenant);
            }
        }
        jdbc = new JdbcTemplate(source);
        // Technical fault/observation facts owned only by these tests; no production tables or actors invented.
        PersistentMessagingAcceptanceFixture.createEffectTables(jdbc);
        fixture = new RealBrokerFixture(broker);
    }

    @BeforeEach
    void isolateScenarioTopic() throws Exception {
        topic = "acceptance_" + UUID.randomUUID().toString().replace('-', '_');
        fixture.createTopic(topic);
        fixture.createTopic(PersistentMessagingAcceptanceFixture.topic(topic,22L));
        configured=false;
    }

    @AfterEach
    void stopApplication(TestInfo test) throws Exception {
        killApplication();
        if (jdbc != null) {
            if (topic != null) {
                Files.writeString(evidence.resolve(test.getTestMethod().orElseThrow().getName() + ".json"),
                        JSON.writeValueAsString(Map.of("broker", broker, "topic", topic,
                                "outbox", jdbc.queryForList("""
                                        select message_id,tenant_id,source_app_id,status,attempts,version_no
                                        from messaging_outbox_message where destination_payload->>'topic'=? order by created_at
                                        """, topic),
                                "consumption", jdbc.queryForList("""
                                        select message_id,tenant_id,source_app_id,status,attempts,version_no
                                        from messaging_consume_log where message_id in
                                        (select message_id from messaging_outbox_message where destination_payload->>'topic'=?)
                                        order by tenant_id,source_app_id,message_id
                                        """, topic),
                                "effects", jdbc.queryForList("""
                                        select tenant_id,source_app_id,message_id,request_key,marker
                                        from mq_acceptance_effect where message_id in
                                        (select message_id from messaging_outbox_message where destination_payload->>'topic'=?)
                                        order by tenant_id,source_app_id,message_id
                                        """, topic),
                                "executions", jdbc.queryForList("""
                                        select tenant_id,source_app_id,message_id,execution_ref
                                        from mq_acceptance_attempt where message_id in
                                        (select message_id from messaging_outbox_message where destination_payload->>'topic'=?)
                                        order by id
                                        """, topic))));
            }
            jdbc.update("update mq_acceptance_request set fail_consumer=false,block_consumer=false");
        }
        if (fixture != null) {
            fixture.resume();
            Files.writeString(evidence.resolve("broker.log"), fixture.logs());
        }
    }

    @AfterAll
    void stopOwnedInfrastructure() {
        if (fixture != null) {
            fixture.close();
        }
        if (database != null) {
            database.close();
        }
    }

    @Test
    void reliableTransactionRollbackAndWireDeduplicationRespectAppAndTenantScopes() throws Exception {
        startApplication(false);
        String key = key();
        MessageEnvelope rolledBack = publish(1, 11, key + "-rollback", true, false, false);
        assertThat(count("select count(*) from mq_acceptance_request where request_key=?", key + "-rollback")).isZero();
        assertThat(count("select count(*) from messaging_outbox_message where message_id=?", rolledBack.messageId())).isZero();

        MessageEnvelope original = publish(1, 11, key, false, false, false);
        await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> assertThat(outboxStatus(original)).isEqualTo("SENT"));
        assertThat(count("select count(*) from mq_acceptance_effect where message_id=?", original.messageId())).isZero();
        fixture.restart();
        killApplication();
        startApplication(true);
        consumed(original, 1, 11);
        var effect = jdbc.queryForMap("select payload,trace_id,marker from mq_acceptance_effect where message_id=?", original.messageId());
        assertThat(effect).containsEntry("trace_id", "trace-" + key).containsEntry("marker", "wire-value");
        assertThat(JSON.readTree(effect.get("payload").toString())).isEqualTo(JSON.readTree("{\"value\":\"durable-effect\"}"));

        // Replay the persisted wire representation, including its database-normalized timestamp and JSON body.
        var wire = originalWire(original);
        // Same exact transport message ID in three independent scopes, followed by a fresh barrier message.
        for (long[] scope : new long[][]{{1, 22}, {2, 11}}) {
            jdbc.update("insert into mq_acceptance_request values (?,?,?,false,false)", scope[0], scope[1], key);
            command("replay", JSON.writeValueAsString(wire), Long.toString(scope[0]), Long.toString(scope[1]));
            consumed(original, scope[0], scope[1]);
        }
        int skippedBefore = command("metrics").path("skipped").asInt();
        for (int delivery = 0; delivery < 3; delivery++) {
            command("replay", JSON.writeValueAsString(wire));
        }
        await().atMost(Duration.ofSeconds(45)).untilAsserted(() ->
                assertThat(command("metrics").path("skipped").asInt()).isEqualTo(skippedBefore + 3));
        MessageEnvelope barrier = publish(1, 11, key + "-barrier", false, false, false);
        consumed(barrier, 1, 11);
        assertThat(count("select count(*) from mq_acceptance_effect where message_id=?", original.messageId())).isEqualTo(3);
        assertThat(count("select count(*) from mq_acceptance_attempt where message_id=?", original.messageId())).isEqualTo(3);
        assertThat(count("select count(*) from mq_acceptance_effect where message_id=?", rolledBack.messageId())).isZero();
    }

    @Test
    void brokerOutageRetriesPersistedOutboxAndRecoversAfterBrokerRestart() throws Exception {
        startApplication(true);
        fixture.pause();
        MessageEnvelope message = publish(1, 11, key(), false, false, false);
        await().atMost(Duration.ofSeconds(45)).untilAsserted(() -> {
            var row = jdbc.queryForMap("select status,attempts,last_error from messaging_outbox_message where message_id=?", message.messageId());
            assertThat(row.get("status")).isEqualTo("RETRY");
            assertThat(((Number) row.get("attempts")).intValue()).isPositive();
            assertThat(row.get("last_error")).isNotNull();
        });
        assertThat(count("select count(*) from mq_acceptance_effect where message_id=?", message.messageId())).isZero();
        fixture.restart();
        consumed(message, 1, 11);
        assertThat(count("select attempts from messaging_outbox_message where message_id=?", message.messageId())).isPositive();
        assertThat(count("select count(*) from mq_acceptance_attempt where message_id=?", message.messageId())).isEqualTo(1);
    }

    @Test
    void consumerFailureRemainsEligibleUntilItSucceedsInsteadOfBeingSilentlyAcknowledged() throws Exception {
        startApplication(true);
        MessageEnvelope message = publish(1, 11, key(), false, true, false);
        int requiredFailures = "kafka".equals(broker) ? 12 : 1;
        await().atMost(Duration.ofSeconds(45)).untilAsserted(() ->
                assertThat(count("select count(*) from mq_acceptance_attempt where message_id=?", message.messageId()))
                        .as("failed transport delivery must remain eligible beyond the default Kafka recovery limit")
                        .isGreaterThanOrEqualTo(requiredFailures));
        assertThat(count("select count(*) from mq_acceptance_effect where message_id=?", message.messageId())).isZero();
        jdbc.update("update mq_acceptance_request set fail_consumer=false where request_key=?", message.messageKey());
        consumed(message, 1, 11);
        assertThat(count("select attempts from messaging_consume_log where message_id=?", message.messageId()))
                .isGreaterThanOrEqualTo(requiredFailures + 1);
    }

    @Test
    void applicationSigkillRecoversSendingAndProcessingWithoutEditingMessagingStates() throws Exception {
        startApplication(true);
        long originalPid = application.pid();
        fixture.pause();
        MessageEnvelope sending = publish(1, 11, key(), false, false, false);
        await().pollInterval(Duration.ofMillis(20)).atMost(Duration.ofSeconds(10)).untilAsserted(() ->
                assertThat(outboxStatus(sending)).isEqualTo("SENDING"));
        killApplication();
        assertThat(outboxStatus(sending)).isEqualTo("SENDING");
        fixture.resume();
        startApplication(true);
        assertThat(application.pid()).isNotEqualTo(originalPid);
        consumed(sending, 1, 11);

        MessageEnvelope processing = publish(1, 11, key(), false, false, true);
        await().atMost(Duration.ofSeconds(45)).untilAsserted(() ->
                assertThat(count("select count(*) from mq_acceptance_attempt where message_id=?", processing.messageId())).isEqualTo(1));
        // Exclude Outbox re-publication as an alternative source of the post-crash delivery.
        await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> assertThat(outboxStatus(processing)).isEqualTo("SENT"));
        assertThat(consumeStatus(processing)).isEqualTo("PROCESSING");
        originalPid = application.pid();
        killApplication();
        // Change only the test business fault switch; leave actual Outbox/consumer status, version and times untouched.
        jdbc.update("update mq_acceptance_request set block_consumer=false where request_key=?", processing.messageKey());
        assertThat(consumeStatus(processing)).isEqualTo("PROCESSING");
        startApplication(true);
        assertThat(application.pid()).isNotEqualTo(originalPid);
        consumed(processing, 1, 11);
        assertThat(count("select attempts from messaging_consume_log where message_id=?", processing.messageId())).isEqualTo(2);
        assertThat(count("select count(distinct execution_ref) from mq_acceptance_attempt where message_id=?", processing.messageId())).isEqualTo(2);
        int skippedBefore = command("metrics").path("skipped").asInt();
        command("replay", JSON.writeValueAsString(originalWire(processing)));
        await().atMost(Duration.ofSeconds(45)).untilAsserted(() ->
                assertThat(command("metrics").path("skipped").asInt()).isEqualTo(skippedBefore + 1));
        MessageEnvelope barrier = publish(1, 11, key(), false, false, false);
        consumed(barrier, 1, 11);
        assertThat(count("select count(*) from mq_acceptance_attempt where message_id=?", processing.messageId())).isEqualTo(2);
    }

    private void startApplication(boolean consumerEnabled) throws Exception {
        Properties properties = new Properties();
        properties.putAll(Map.ofEntries(
                Map.entry("spring.config.name", "mq-acceptance-only"),
                Map.entry("spring.main.banner-mode", "off"),
                Map.entry("spring.datasource.url", database.getJdbcUrl()),
                Map.entry("spring.datasource.username", database.getUsername()),
                Map.entry("spring.datasource.password", database.getPassword()),
                Map.entry("spring.datasource.hikari.maximum-pool-size", "4"),
                Map.entry("saasforge.messaging.enabled", "true"),
                Map.entry("saasforge.messaging.consumer.enabled", Boolean.toString(consumerEnabled)),
                Map.entry("saasforge.messaging.consumer.processing-lease", "2s"),
                Map.entry("saasforge.messaging.outbox.enabled", "true"),
                Map.entry("saasforge.messaging.outbox.scan-interval", "200ms"),
                Map.entry("saasforge.messaging.outbox.retry-delay", "1s"),
                Map.entry("saasforge.messaging.outbox.sending-lease", "2s"),
                Map.entry("saasforge.messaging.outbox.max-attempts", "100"),
                Map.entry("saasforge.messaging.consumer.worker-group", PersistentMessagingAcceptanceFixture.WORKERS),
                Map.entry("saasforge.messaging.clients.reconcile-interval", "200ms")));
        application = new AcceptanceJvm(evidence, BrokerAcceptanceProcess.class, properties, 384);
        if(!configured) {
            application.command("configure",broker,fixture.address(),topic);
            configured=true;
        }
    }

    private void killApplication() throws Exception {
        if (application != null) {
            application.close();
        }
    }

    private MessageEnvelope publish(long tenant, long app, String key, boolean rollback, boolean fail, boolean block) throws Exception {
        JsonNode response = command("publish", Long.toString(tenant), Long.toString(app), key,
                Boolean.toString(rollback), Boolean.toString(fail), Boolean.toString(block));
        return JSON.treeToValue(response, MessageEnvelope.class);
    }

    private MessageEnvelope originalWire(MessageEnvelope accepted) {
        return jdbc.queryForObject("""
                select payload,created_at from messaging_outbox_message where execution_scope=? and tenant_id=?
                    and source_app_id=? and connection_id=? and message_id=?
                """,(row,index) -> new MessageEnvelope(accepted.executionScope(),accepted.messageId(),accepted.channelCode(),
                accepted.messageKey(),accepted.brokerType(),accepted.tenantId(),accepted.sourceAppId(),accepted.traceId(),
                accepted.headers(),row.getString("payload"),row.getTimestamp("created_at").toInstant(),accepted.target()),
                accepted.executionScope().name(),accepted.tenantId(),accepted.sourceAppId(),accepted.target().connectionId(),accepted.messageId());
    }

    private JsonNode command(String... parts) throws Exception {
        return application.command(parts);
    }

    private void consumed(MessageEnvelope message, long tenant, long app) {
        await().atMost(Duration.ofSeconds(90)).untilAsserted(() -> {
            assertThat(count("""
                    select count(*) from mq_acceptance_effect where tenant_id=? and source_app_id=? and message_id=?
                    """, tenant, app, message.messageId())).isEqualTo(1);
            assertThat(jdbc.queryForObject("""
                    select status from messaging_consume_log where tenant_id=? and source_app_id=? and message_id=?
                    """, String.class, tenant, app, message.messageId())).isEqualTo("SUCCEEDED");
            assertThat(outboxStatus(message)).isEqualTo("SENT");
        });
    }

    private String outboxStatus(MessageEnvelope message) {
        return jdbc.queryForObject("select status from messaging_outbox_message where message_id=?", String.class, message.messageId());
    }

    private String consumeStatus(MessageEnvelope message) {
        return jdbc.queryForObject("select status from messaging_consume_log where message_id=?", String.class, message.messageId());
    }

    private int count(String sql, Object... parameters) {
        return jdbc.queryForObject(sql, Integer.class, parameters);
    }

    private static String key() {
        return UUID.randomUUID().toString();
    }
}
