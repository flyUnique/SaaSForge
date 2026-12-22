package io.saasforge.app.messaging;

import io.saasforge.messaging.core.MessageEnvelope;
import io.saasforge.testsupport.PlatformSchemaFixture;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/** Real independent Brokers and killable processes; every source is admitted through persistent management. */
@org.junit.jupiter.api.TestInstance(org.junit.jupiter.api.TestInstance.Lifecycle.PER_CLASS)
class PersistentMessagingMultiClusterAcceptanceTest {
    private static final JsonMapper JSON=new JsonMapper();
    private final List<Source> sources=new ArrayList<>();
    private PostgreSQLContainer database;
    private JdbcTemplate jdbc;
    private AcceptanceJvm producer;
    private AcceptanceJvm consumer;
    private Path evidence;
    private record Source(String kind,RealBrokerFixture fixture,String code) { }

    @Test @Timeout(value=12,unit=TimeUnit.MINUTES)
    void fourLiveClustersIsolateIdentifiersAndRecoverWithoutRoutingProperties() throws Exception {
        evidence=Path.of("target","persistent-multi-cluster",UUID.randomUUID().toString()).toAbsolutePath();Files.createDirectories(evidence);
        database=new PostgreSQLContainer("postgres:18-alpine");database.start();
        var dataSource=new DriverManagerDataSource(database.getJdbcUrl(),database.getUsername(),database.getPassword());
        PlatformSchemaFixture.initialize(dataSource);
        for(long app:List.of(11L,22L)) for(long tenant:List.of(1L,2L)) PlatformSchemaFixture.seedScope(dataSource,app,tenant);
        jdbc=new JdbcTemplate(dataSource);
        PersistentMessagingAcceptanceFixture.createEffectTables(jdbc);
        String topic="matrix_"+UUID.randomUUID().toString().replace('-','_');
        for(int index=0;index<4;index++) {
            String kind=index<2?"kafka":"rocketmq";var fixture=RealBrokerFixture.concurrentCluster(kind);
            sources.add(new Source(kind,fixture,"source-"+index));
            fixture.createTopic(topic);fixture.createTopic(PersistentMessagingAcceptanceFixture.topic(topic,22L));
        }
        producer=new AcceptanceJvm(evidence,BrokerAcceptanceProcess.class,properties(false,true),512);
        var connectionIds=new HashSet<String>();
        var groups=new java.util.LinkedHashMap<String,String>();
        for(var source:sources) {
            var configured=producer.command("configure",source.kind(),source.fixture().address(),topic,source.code());
            connectionIds.add(configured.path("11").path("connectionId").asText());
            groups.put(source.code(),configured.path("11").path("physicalGroup").asText());
        }
        consumer=new AcceptanceJvm(evidence,BrokerAcceptanceProcess.class,properties(true,false),768);
        var initial=publish(null);effect(initial);
        assertThat(connectionIds).as("same Topic must have four independent persistent connection identities").hasSize(4);
        assertThat(jdbc.queryForObject("select count(*) from messaging_connection where app_id=11",Long.class)).isEqualTo(4L);

        // Prove every cluster is ready through reliable dispatch before direct duplicate injection.
        // A topic-management acknowledgement may precede RocketMQ NameServer route visibility.
        for(var source:sources) effect(publish(source.code()));

        // Same exact wire identifier across all four actual SDK sources, twice on each source.
        String wireId="wire-"+UUID.randomUUID();
        for(var source:sources) for(int copy=0;copy<2;copy++) producer.command("wire",JSON.writeValueAsString(initial),source.code(),wireId);
        await().atMost(Duration.ofSeconds(90)).untilAsserted(()->{
            assertThat(jdbc.queryForObject("select count(*) from messaging_consume_log where message_id=? and status='SUCCEEDED'",Long.class,wireId)).isEqualTo(4L);
            assertThat(jdbc.queryForObject("select count(*) from mq_acceptance_effect where message_id=?",Long.class,wireId)).isEqualTo(4L);
            assertThat(jdbc.queryForObject("select count(*) from mq_acceptance_attempt where message_id=?",Long.class,wireId)).isEqualTo(4L);
        });
        await().atMost(Duration.ofSeconds(45)).untilAsserted(()->assertThat(consumer.command("metrics").path("skipped").asInt()).isGreaterThanOrEqualTo(4));

        // One unavailable Kafka source leaves a RocketMQ source progressing; accepted old targets stay pinned.
        var old=sources.getFirst();var replacement=sources.get(2);
        producer.command("default",old.code());old.fixture().pause();
        var pending=publish(null);
        await().atMost(Duration.ofSeconds(45)).untilAsserted(()->assertThat(status(pending)).isEqualTo("RETRY"));
        producer.command("default",replacement.code());
        var newer=publish(null);effect(newer);
        assertThat(newer.target().connectionId()).isNotEqualTo(pending.target().connectionId());
        assertThat(jdbc.queryForObject("select connection_id from messaging_outbox_message where message_id=?",Long.class,pending.messageId())).isEqualTo(pending.target().connectionId());
        long oldProducer=producer.pid();producer.close();
        producer=new AcceptanceJvm(evidence,BrokerAcceptanceProcess.class,properties(false,true),512);
        assertThat(producer.pid()).isNotEqualTo(oldProducer);
        old.fixture().restart();effect(pending);

        // Drain continues consumption; explicit disable stops this subscription, then the same group resumes backlog.
        producer.command("subscription","drain",old.code());
        nodeState(old.code(),consumer.pid(),"DRAINING");effect(publish(old.code()));
        producer.command("subscription","disable",old.code());nodeState(old.code(),consumer.pid(),"STOPPED");
        var backlog=publish(old.code());
        await().atMost(Duration.ofSeconds(30)).untilAsserted(()->assertThat(status(backlog)).isEqualTo("SENT"));
        assertThat(jdbc.queryForObject("select count(*) from mq_acceptance_effect where message_id=?",Long.class,backlog.messageId())).isZero();
        effect(publish(replacement.code()));
        producer.command("subscription","activate",old.code());effect(backlog);

        // A new subscription is picked up without restarting this consumer; the next JVM reloads only the DB.
        var dynamic=producer.command("add-subscription",replacement.code());
        assertThat(dynamic.path("physicalGroup").asText()).isNotBlank();
        nodeState(dynamic.path("code").asText(),consumer.pid(),"RUNNING");
        producer.command("subscription","disable",replacement.code());nodeState(replacement.code(),consumer.pid(),"STOPPED");
        long before=consumer.pid();effect(publish(replacement.code()));
        producer.command("subscription","activate",replacement.code());
        assertThat(consumer.pid()).isEqualTo(before);
        var offsetsBefore=new java.util.LinkedHashMap<String,Long>();
        for(var source:sources) {
            effect(publish(source.code()));
            await().atMost(Duration.ofSeconds(45)).untilAsserted(()->assertThat(source.fixture().committedOffset(groups.get(source.code()),topic)).isPositive());
            offsetsBefore.put(source.code(),source.fixture().committedOffset(groups.get(source.code()),topic));
        }
        consumer.close();consumer=new AcceptanceJvm(evidence,BrokerAcceptanceProcess.class,properties(true,false),768);
        assertThat(consumer.pid()).isNotEqualTo(before);
        for(var source:sources) { effect(publish(source.code()));nodeState(source.code(),consumer.pid(),"RUNNING"); }
        var offsetsAfter=new java.util.LinkedHashMap<String,Long>();
        for(var source:sources) {
            await().atMost(Duration.ofSeconds(45)).untilAsserted(()->assertThat(source.fixture().committedOffset(groups.get(source.code()),topic)).isGreaterThan(offsetsBefore.get(source.code())));
            offsetsAfter.put(source.code(),source.fixture().committedOffset(groups.get(source.code()),topic));
        }
        Files.writeString(evidence.resolve("offsets.json"),JSON.writeValueAsString(Map.of("before",offsetsBefore,"after",offsetsAfter,"previousConsumerPid",before,"consumerPid",consumer.pid())));
        for(var source:sources) producer.command("wire",JSON.writeValueAsString(initial),source.code(),wireId);
        for(var source:sources) effect(publish(source.code()));
        assertThat(jdbc.queryForObject("select count(*) from mq_acceptance_effect where message_id=?",Long.class,wireId)).isEqualTo(4L);
        Files.writeString(evidence.resolve("matrix.json"),JSON.writeValueAsString(Map.of("producerPid",producer.pid(),"consumerPid",consumer.pid(),"previousProducerPid",oldProducer,"previousConsumerPid",before,"connections",connectionIds,"wireId",wireId,"wireEffects",4,"topic",topic,
                "outbox",jdbc.queryForList("select message_id,connection_id,status,attempts from messaging_outbox_message order by created_at"))));
    }
    private MessageEnvelope publish(String code) throws Exception {
        String key=UUID.randomUUID().toString();var parts=new ArrayList<>(List.of("publish","1","11",key,"false","false","false"));
        if(code!=null) parts.add(code);
        return JSON.treeToValue(producer.command(parts.toArray(String[]::new)),MessageEnvelope.class);
    }
    private String status(MessageEnvelope envelope) { return jdbc.queryForObject("select status from messaging_outbox_message where message_id=?",String.class,envelope.messageId()); }
    private void effect(MessageEnvelope envelope) {
        await().atMost(Duration.ofSeconds(90)).untilAsserted(()->{
            assertThat(status(envelope)).isEqualTo("SENT");
            assertThat(jdbc.queryForObject("select count(*) from mq_acceptance_effect where tenant_id=1 and source_app_id=11 and message_id=?",Long.class,envelope.messageId())).isEqualTo(1L);
        });
    }
    private void nodeState(String code,long pid,String expected) {
        await().atMost(Duration.ofSeconds(45)).untilAsserted(()->{
            var page=producer.command("observations",code).path("items");boolean found=false;
            for(var item:page) if(item.path("observation").path("node").path("bootRef").asText().startsWith("pid-"+pid+"-") && expected.equals(item.path("effectiveStatus").asText())) found=true;
            assertThat(found).as("actual node %s state %s",pid,expected).isTrue();
        });
    }
    private Properties properties(boolean consuming,boolean outbox) {
        var p=new Properties();p.putAll(Map.ofEntries(Map.entry("spring.config.name","mq-matrix-only"),Map.entry("spring.main.banner-mode","off"),
                Map.entry("spring.datasource.url",database.getJdbcUrl()),Map.entry("spring.datasource.username",database.getUsername()),Map.entry("spring.datasource.password",database.getPassword()),Map.entry("spring.datasource.hikari.maximum-pool-size","8"),
                Map.entry("saasforge.messaging.enabled","true"),Map.entry("saasforge.messaging.consumer.enabled",Boolean.toString(consuming)),Map.entry("saasforge.messaging.consumer.worker-group",PersistentMessagingAcceptanceFixture.WORKERS),
                Map.entry("saasforge.messaging.consumer.processing-lease","2s"),Map.entry("saasforge.messaging.outbox.enabled",Boolean.toString(outbox)),Map.entry("saasforge.messaging.outbox.scan-interval","200ms"),Map.entry("saasforge.messaging.outbox.retry-delay","1s"),Map.entry("saasforge.messaging.outbox.sending-lease","2s"),Map.entry("saasforge.messaging.outbox.max-attempts","100"),Map.entry("saasforge.messaging.clients.reconcile-interval","200ms")));
        return p;
    }
    @AfterAll void close() throws Exception {
        try { if(producer!=null) producer.close();if(consumer!=null) consumer.close(); }
        finally {
            for(var source:sources) {
                try {
                    Files.writeString(evidence.resolve(source.code()+"-state.txt"),source.fixture().containerState());
                    Files.writeString(evidence.resolve(source.code()+"-broker.log"),source.fixture().logs());
                    if ("rocketmq".equals(source.kind())) {
                        Files.writeString(evidence.resolve(source.code()+"-broker-native.log"),source.fixture().nativeLogs());
                    }
                }
                finally { source.fixture().close(); }
            }
            if(database!=null) database.close();
        }
    }
}
