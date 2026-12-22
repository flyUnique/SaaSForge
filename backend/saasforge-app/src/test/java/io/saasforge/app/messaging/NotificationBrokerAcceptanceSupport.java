package io.saasforge.app.messaging;

import io.saasforge.app.SaaSForgeApplication;
import io.saasforge.messaging.core.MessageBrokerType;
import io.saasforge.messaging.core.MessageEnvelope;
import io.saasforge.security.ExecutionScope;
import io.saasforge.testsupport.PlatformSchemaFixture;
import io.saasforge.app.credential.upgrade.FileParseDeliveryAdoptionFixture;
import org.flywaydb.core.Flyway;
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
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@Timeout(value = 8, unit = TimeUnit.MINUTES)
abstract class NotificationBrokerAcceptanceSupport {
    private static final ObjectMapper JSON = new ObjectMapper();
    private final String broker;
    private final String fixtureSecret = Base64.getUrlEncoder().withoutPadding()
            .encodeToString(new SecureRandom().generateSeed(32));
    private final List<Job> jobs = new ArrayList<>();
    private PostgreSQLContainer database;
    private RealBrokerFixture fixture;
    private JdbcTemplate jdbc;
    private AcceptanceJvm application;
    private Path evidence;
    private String topic;
    private boolean configured;

    NotificationBrokerAcceptanceSupport(String broker) {
        this.broker = broker;
    }

    @BeforeAll
    void startOwnedResources() throws Exception {
        evidence = Path.of("target", "notification-broker-acceptance", broker, UUID.randomUUID().toString()).toAbsolutePath();
        Files.createDirectories(evidence);
        database = new PostgreSQLContainer("postgres:18-alpine");
        database.start();
        var source = new DriverManagerDataSource(database.getJdbcUrl(), database.getUsername(), database.getPassword());
        FileParseDeliveryAdoptionFixture.migrateEmpty(Flyway.configure().dataSource(source)
                .locations("classpath:db/migration").load());
        for (long app : List.of(11L, 22L)) {
            for (long tenant : List.of(1L, 2L)) {
                PlatformSchemaFixture.seedScope(source, app, tenant);
            }
        }
        jdbc = new JdbcTemplate(source);
        // SaaSForge's persisted MQ admission validates the actual tenant/App registration on every node.
        for (long app : List.of(11L, 22L)) {
            for (long tenant : List.of(1L, 2L)) {
                jdbc.update("""
                        insert into sys_tenant_app(id,tenant_id,app_id,status,enabled_at,created_at,updated_at)
                        values (?,?,?,'ACTIVE',now(),now(),now())
                        """, 1_000_000L + app * 100 + tenant, tenant, app);
            }
        }
        jdbc.update("""
                insert into sys_user(id,user_type,username,display_name,status,created_at,updated_at,
                  created_by_type,created_by_id,created_execution_reference,updated_by_type,updated_by_id,updated_execution_reference)
                values (?,'INTERNAL','notification-acceptance','Registered acceptance operator','ACTIVE',now(),now(),
                  'SYSTEM',null,'acceptance:notification:bootstrap','SYSTEM',null,'acceptance:notification:bootstrap')
                """, NotificationBrokerAcceptanceProcess.ACTOR);
        // Technical fault controls and observations; execution references identify real processes, not actors.
        jdbc.execute("""
                create table notification_acceptance_control(tenant_id bigint not null,source_app_id bigint not null,
                  request_key text not null,failures_remaining int not null,block_provider boolean not null,
                  block_after_job boolean not null,primary key(tenant_id,source_app_id,request_key));
                create table notification_acceptance_attempt(id bigint primary key,tenant_id bigint not null,
                  source_app_id bigint not null,delivery_id bigint not null,execution_ref text not null,
                  thread_name text not null,outcome text not null);
                """);
        fixture = new RealBrokerFixture(broker);
    }

    @BeforeEach
    void isolateTopic() throws Exception {
        jobs.clear();
        topic = "notification_" + UUID.randomUUID().toString().replace('-', '_');
        fixture.createTopic(topic);
        fixture.createTopic(PersistentMessagingAcceptanceFixture.topic(topic,22L));
        configured=false;
    }

    @AfterEach
    void recordScenario(TestInfo test) throws Exception {
        kill();
        if (jdbc != null && !jobs.isEmpty()) {
            String jobIds = jobs.stream().map(job -> Long.toString(job.jobId())).collect(Collectors.joining(","));
            String deliveryIds = jobs.stream().map(job -> Long.toString(job.deliveryId())).collect(Collectors.joining(","));
            Files.writeString(evidence.resolve(test.getTestMethod().orElseThrow().getName() + ".json"), JSON.writeValueAsString(Map.of(
                    "broker", broker, "topic", topic, "references", jobs,
                    "jobs", jdbc.queryForList("select job_id,tenant_id,source_app_id,status,trigger_mode,attempts,"
                            + "retry_on_timeout,timeout_at::text,version_no from async_job where job_id in (" + jobIds + ")"),
                    "outbox", jdbc.queryForList("select message_id,tenant_id,source_app_id,status,attempts,version_no"
                            + " from messaging_outbox_message where payload->>'jobId' in (" + quotedJobIds() + ")"),
                    "consumption", jdbc.queryForList("select message_id,tenant_id,source_app_id,status,attempts,version_no"
                            + " from messaging_consume_log where message_id in (select message_id from messaging_outbox_message"
                            + " where payload->>'jobId' in (" + quotedJobIds() + "))"),
                    "deliveries", jdbc.queryForList("select id,tenant_id,request_id,status,attempts,version_no"
                            + " from message_delivery where id in (" + deliveryIds + ")"),
                    "inbox", jdbc.queryForList("select id,tenant_id,delivery_id,status from inbox_message"
                            + " where delivery_id in (" + deliveryIds + ")"),
                    "executions", jdbc.queryForList("select * from notification_acceptance_attempt"
                            + " where delivery_id in (" + deliveryIds + ") order by id"))));
            jdbc.update("update notification_acceptance_control set block_provider=false,block_after_job=false,failures_remaining=0");
        }
        if (fixture != null) {
            fixture.resume();
            Files.writeString(evidence.resolve("broker.log"), fixture.logs());
        }
    }

    private String quotedJobIds() {
        return jobs.stream().map(job -> "'" + job.jobId() + "'").collect(Collectors.joining(","));
    }

    @AfterAll
    void closeOwnedResources() throws Exception {
        try {
            kill();
        } finally {
            try {
                if (fixture != null) { fixture.close(); }
            } finally {
                if (database != null) { database.stop(); }
            }
        }
    }

    @Test
    void defaultThreadModeUsesDurableTasksWithoutBrokerDispatch() throws Exception {
        start(false, false, "5m");
        fixture.pause();
        Job job = create(1, 11, key(), false, 0, false, false);
        assertThat(job.admittedBeforeCommit()).isZero();
        await().atMost(Duration.ofSeconds(60)).untilAsserted(() -> assertThat(jobStatus(job)).isEqualTo("SUCCEEDED"));
        assertThat(jdbc.queryForObject("select trigger_mode from async_job where job_id=?", String.class, job.jobId())).isEqualTo("THREAD");
        assertThat(count("select count(*) from messaging_outbox_message where payload->>'jobId'=?", job.id())).isZero();
        assertOneInbox(job);
        assertThat(jdbc.queryForObject("select thread_name from notification_acceptance_attempt where delivery_id=?",
                String.class, job.deliveryId())).contains("saasforge-async-task-");
    }

    @Test
    void persistedTargetsControlNewAdmissionsWhileRetriesAndConsumerRestartKeepAcceptedTargets() throws Exception {
        start(true, false, "5m");
        Job older = create(1, 11, key(), false, 1, false, false);
        awaitOutbox(older, "SENT");
        var original = original(older);
        long originalConnection = jobConnection(older);
        String explicitTopic = topic + "_named";
        String explicitCode = explicitTopic;
        fixture.createTopic(explicitTopic);
        fixture.createTopic(PersistentMessagingAcceptanceFixture.topic(explicitTopic, 22L));
        application.command("configure", broker, fixture.address(), explicitTopic, explicitCode);
        application.command("default", topic);
        assertThat(application.command("binding", "disable", topic).path("defaultTarget").asBoolean()).isTrue();
        String blockedKey = key();
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> create(1, 11, blockedKey, false, 0, false, false))
                .hasMessageContaining("默认 MQ 目标");
        assertThat(count("select count(*) from message_request where source_app_id=11 and idempotency_key=?", blockedKey)).isZero();
        Job named = createNamed(explicitCode);
        awaitOutbox(named, "SENT");
        assertThat(jobConnection(named)).isNotEqualTo(originalConnection);
        application.command("binding", "clear", topic);
        Job threaded = create(1, 11, key(), false, 0, false, false);
        await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> assertThat(jobStatus(threaded)).isEqualTo("SUCCEEDED"));
        assertThat(jdbc.queryForObject("select trigger_mode from async_job where job_id=?", String.class, threaded.jobId())).isEqualTo("THREAD");
        assertThat(threaded.admittedBeforeCommit()).isZero();
        long producerPid = application.pid();
        kill();
        start(true, false, "5m");
        assertThat(application.pid()).isNotEqualTo(producerPid);
        assertThat(jobConnection(older)).isEqualTo(originalConnection);
        assertThat(jdbc.queryForObject("select trigger_mode from async_job where job_id=?", String.class, older.jobId())).isEqualTo("MQ");
        var replay = application.command("create", "1", "11", older.key(), "false", "0", "false", "false");
        assertThat(replay.path("requestId").asText()).isEqualTo(Long.toString(older.requestId()));
        application.command("binding", "activate", topic);
        long consumerPid;
        try (var receiver = new AcceptanceJvm(evidence, NotificationBrokerAcceptanceProcess.class,
                configuration(true, true, "5m", false, true), 1024)) {
            consumerPid = receiver.pid();
            delivered(older);
            delivered(named);
            assertThat(providerAttempts(older)).isEqualTo(2);
            assertThat(jobConnection(older)).isEqualTo(originalConnection);
            assertOneInbox(older); assertOneInbox(named); assertOneInbox(threaded);
        }
        try (var receiver = new AcceptanceJvm(evidence, NotificationBrokerAcceptanceProcess.class,
                configuration(true, true, "5m", false, true), 1024)) {
            assertThat(receiver.pid()).isNotEqualTo(consumerPid);
            long skipped = receiver.command("metrics").path("skipped").asLong();
            application.command("replay", JSON.writeValueAsString(original));
            await().atMost(Duration.ofSeconds(60)).untilAsserted(() -> assertThat(receiver.command("metrics").path("skipped").asLong()).isGreaterThan(skipped));
            assertThat(providerAttempts(older)).isEqualTo(2);
            for (Job job : List.of(older, named, threaded)) assertOneInbox(job);
            Files.writeString(evidence.resolve("target-driven-routing.json"), JSON.writeValueAsString(Map.of(
                    "broker", broker, "producerPidBefore", producerPid, "producerPidAfter", application.pid(),
                    "consumerPidBefore", consumerPid, "consumerPidAfter", receiver.pid(),
                    "oldMqJob", older, "explicitMqJob", named, "newThreadJob", threaded,
                    "oldConnection", Long.toString(originalConnection), "namedConnection", Long.toString(jobConnection(named)))));
        }
    }

    private Job createNamed(String code) throws Exception {
        String key = key();
        var result = application.command("create", "1", "11", key, "false", "0", "false", "false", code);
        Job job = new Job(Long.parseLong(result.path("requestId").asText()), Long.parseLong(result.path("deliveryId").asText()),
                Long.parseLong(result.path("jobId").asText()), 1L, 11L, key, result.path("admittedBeforeCommit").asInt());
        jobs.add(job);
        return job;
    }

    @Test
    void producerBacklogReachesTheFirstConsumerWithoutRestartingTheBroker() throws Exception {
        start(true, false, "5m");
        Job job = create(1, 11, key(), false, 0, false, false);
        awaitOutbox(job, "SENT");
        MessageEnvelope envelope = original(job);
        assertThat(jobStatus(job)).isEqualTo("PENDING");
        assertThat(providerAttempts(job)).isZero();
        assertThat(count("select count(*) from inbox_message where delivery_id=?", job.deliveryId())).isZero();
        long producerPid = application.pid();
        kill();
        start(true, true, "5m");
        assertThat(application.pid()).isNotEqualTo(producerPid);
        await().atMost(Duration.ofSeconds(120)).pollInterval(Duration.ofMillis(500)).untilAsserted(() -> {
            assertThat(jobStatus(job)).isEqualTo("SUCCEEDED");
            assertThat(jdbc.queryForObject("select status from message_delivery where id=?", String.class, job.deliveryId()))
                    .isEqualTo("SENT");
        });
        consumed(envelope);
        assertThat(providerAttempts(job)).isEqualTo(1);
        assertOneInbox(job);
        assertThat(count("select count(*) from messaging_outbox_message where payload->>'jobId'=?", job.id()))
                .isEqualTo(1);
    }

    @Test
    void transactionRollbackScopedDeliveryAndWireReplayHaveOneInboxEffect() throws Exception {
        start(true, false, "5m");
        Job rolledBack = create(1, 11, key(), true, 0, false, false);
        assertThat(rolledBack.admittedBeforeCommit()).isEqualTo(1);
        assertThat(count("select count(*) from message_request where id=?", rolledBack.requestId())).isZero();
        assertThat(count("select count(*) from message_delivery where id=?", rolledBack.deliveryId())).isZero();
        assertThat(count("select count(*) from async_job where job_id=?", rolledBack.jobId())).isZero();
        assertThat(count("select count(*) from messaging_outbox_message where payload->>'jobId'=?", rolledBack.id())).isZero();
        String sameKey = key();
        List<Job> scopes = List.of(create(1, 11, sameKey, false, 0, false, false),
                create(1, 22, sameKey, false, 0, false, false), create(2, 11, sameKey, false, 0, false, false));
        List<MessageEnvelope> originals = new ArrayList<>();
        for (Job job : scopes) {
            awaitOutbox(job, "SENT");
            assertThat(jobStatus(job)).isEqualTo("PENDING");
            assertThat(job.admittedBeforeCommit()).isEqualTo(1);
            originals.add(original(job));
        }
        kill();
        fixture.restart();
        start(true, true, "5m");
        for (int index = 0; index < scopes.size(); index++) {
            delivered(scopes.get(index));
            consumed(originals.get(index));
        }
        long skipped = application.command("metrics").path("skipped").asLong();
        for (int index = 0; index < 3; index++) {
            application.command("replay", JSON.writeValueAsString(originals.getFirst()));
        }
        await().atMost(Duration.ofSeconds(60)).untilAsserted(() ->
                assertThat(application.command("metrics").path("skipped").asLong()).isGreaterThanOrEqualTo(skipped + 3));
        for (Job job : scopes) {
            assertThat(providerAttempts(job)).isEqualTo(1);
            assertOneInbox(job);
        }
    }

    @Test
    void defaultSwitchKeepsAcceptedJobTargetsAcrossProducerRestart() throws Exception {
        start(true,false,"5m");
        String secondKind="kafka".equals(broker)?"rocketmq":"kafka";
        try (var second=new RealBrokerFixture(secondKind)) {
            String secondTopic=topic+"_switch";
            second.createTopic(secondTopic);second.createTopic(PersistentMessagingAcceptanceFixture.topic(secondTopic,22L));
            fixture.pause();
            Job older=create(1,11,key(),false,0,false,false);
            await().atMost(Duration.ofSeconds(45)).untilAsserted(()->assertThat(outboxStatus(older)).isEqualTo("RETRY"));
            var oldEnvelope=original(older);long oldConnection=jobConnection(older);
            application.command("configure",secondKind,second.address(),secondTopic,"replacement");
            Job newer=create(1,11,key(),false,0,false,false);awaitOutbox(newer,"SENT");
            var newEnvelope=original(newer);long newConnection=jobConnection(newer);
            assertThat(newConnection).isNotEqualTo(oldConnection);
            assertThat(oldEnvelope.target().connectionId()).isEqualTo(oldConnection);
            assertThat(newEnvelope.target().connectionId()).isEqualTo(newConnection);
            try (var receiver=new AcceptanceJvm(evidence,NotificationBrokerAcceptanceProcess.class,
                    configuration(true,true,"5m",false,true),1024)) {
                delivered(newer);assertThat(jobStatus(older)).isEqualTo("PENDING");
                assertThat(jdbc.queryForObject("select execution_ref from notification_acceptance_attempt where delivery_id=?",String.class,newer.deliveryId()))
                        .isEqualTo("acceptance-process:"+receiver.pid());
                long producerPid=application.pid();kill();start(true,false,"5m");
                assertThat(application.pid()).isNotEqualTo(producerPid);
                assertThat(jobConnection(older)).isEqualTo(oldConnection);
                assertThat(jobConnection(newer)).isEqualTo(newConnection);
                fixture.restart();delivered(older);consumed(oldEnvelope);consumed(newEnvelope);
                assertThat(jdbc.queryForObject("select connection_id from messaging_outbox_message where payload->>'jobId'=? order by outbox_id limit 1",Long.class,older.id())).isEqualTo(oldConnection);
                for (Job job:List.of(older,newer)) { assertOneInbox(job);assertThat(providerAttempts(job)).isEqualTo(1); }
                long skipped=receiver.command("metrics").path("skipped").asLong();
                // A just-restarted native Broker may reject the first direct controlled replay.
                // Retry only these explicitly duplicated fixture IDs; ordinary admission stays on Outbox.
                for (var replay:List.of(oldEnvelope,newEnvelope)) {
                    await().atMost(Duration.ofSeconds(60)).untilAsserted(()->
                            application.command("replay",JSON.writeValueAsString(replay)));
                }
                await().atMost(Duration.ofSeconds(60)).untilAsserted(()->assertThat(receiver.command("metrics").path("skipped").asLong()).isGreaterThanOrEqualTo(skipped+2));
                for (Job job:List.of(older,newer)) { assertOneInbox(job);assertThat(providerAttempts(job)).isEqualTo(1); }
                Files.writeString(evidence.resolve("default-switch-pins.json"),JSON.writeValueAsString(Map.of("initialBroker",broker,"replacementBroker",secondKind,"previousProducerPid",producerPid,"producerPid",application.pid(),"consumerPid",receiver.pid(),"olderJob",older.id(),"olderConnection",Long.toString(oldConnection),"newerJob",newer.id(),"newerConnection",Long.toString(newConnection))));
            }
        } finally { fixture.resume(); }
    }

    @Test
    void publishedRuleTargetsSurviveDraftsRetriesAndSeparateProcessRestarts() throws Exception {
        start(true, false, "60s");
        String selectedKind = "kafka".equals(broker) ? "rocketmq" : "kafka";
        try (var selected = new RealBrokerFixture(selectedKind)) {
            String selectedTopic = topic + "_rule";
            selected.createTopic(selectedTopic);
            selected.createTopic(PersistentMessagingAcceptanceFixture.topic(selectedTopic, 22L));
            String selectedCode = topic + "-selected";
            application.command("configure", selectedKind, selected.address(), selectedTopic, selectedCode);
            application.command("default", topic);
            String ruleCode = "rule-" + UUID.randomUUID();
            var published = application.command("rule", ruleCode, selectedCode, "true", "EVENT");
            var event = application.command("event", ruleCode, key(), "1");
            Job older = eventJob(event);
            awaitOutbox(older, "SENT");
            long pinned = jobConnection(older);
            MessageEnvelope original = original(older);
            assertThat(original.brokerType().name()).isEqualTo(selectedKind.toUpperCase(java.util.Locale.ROOT));
            assertThat(jdbc.queryForMap("select rule_revision_id,mq_binding_code,created_by_type,created_by_id,execution_reference from message_request where id=?", older.requestId()))
                    .containsEntry("rule_revision_id", Long.valueOf(published.path("revisionId").asText()))
                    .containsEntry("mq_binding_code", selectedCode).containsEntry("created_by_type", "SYSTEM")
                    .containsEntry("created_by_id", null).containsEntry("execution_reference", "event:" + event.path("event").path("eventId").asText());
            application.command("event-replay", JSON.writeValueAsString(event.path("event")));
            assertThat(count("select count(*) from message_request where tenant_id=1 and source_app_id=11 and idempotency_key=?", older.key())).isEqualTo(1);

            // Stop the first receiver while the deliberately retried delivery is the only one admitted.
            long firstConsumerPid;
            try (var receiver = new AcceptanceJvm(evidence, NotificationBrokerAcceptanceProcess.class,
                    configuration(true, true, "5m", false, true), 1024)) {
                firstConsumerPid = receiver.pid();
                await().atMost(Duration.ofSeconds(120)).untilAsserted(() -> assertThat(jobStatus(older)).isEqualTo("WAITING_RETRY"));
                assertThat(providerAttempts(older)).isEqualTo(1);
            }

            application.command("rule", ruleCode, topic, "false", "EVENT");
            Job duringDraft = eventJob(application.command("event", ruleCode, key(), "0"));
            assertThat(jobConnection(duringDraft)).isEqualTo(pinned);
            application.command("rule", ruleCode, topic, "true", "EVENT");
            application.command("default", selectedCode);
            Job afterPublish = eventJob(application.command("event", ruleCode, key(), "0"));
            assertThat(jobConnection(afterPublish)).isNotEqualTo(pinned);
            String actionCode = "action-" + UUID.randomUUID();
            application.command("rule", actionCode, topic, "true", "ACTION");
            Job action = eventJob(application.command("action", actionCode, key(), "0"));
            assertThat(jobConnection(action)).isEqualTo(jobConnection(afterPublish));
            assertThat(jdbc.queryForObject("select execution_reference from message_request where id=?", String.class, action.requestId())).startsWith("action:");
            long producerPid = application.pid();
            kill();
            start(true, false, "5m");
            assertThat(application.pid()).isNotEqualTo(producerPid);
            assertThat(jobConnection(older)).isEqualTo(pinned);
            try (var receiver = new AcceptanceJvm(evidence, NotificationBrokerAcceptanceProcess.class,
                    configuration(true, true, "5m", false, true), 1024)) {
                assertThat(receiver.pid()).isNotEqualTo(firstConsumerPid);
                delivered(older);
                for (Job job : List.of(duringDraft, afterPublish, action)) { delivered(job); assertOneInbox(job); }
                assertThat(providerAttempts(older)).isEqualTo(2);
                assertOneInbox(older);
                consumed(original);
                long skipped = receiver.command("metrics").path("skipped").asLong();
                application.command("event-replay", JSON.writeValueAsString(event.path("event")));
                for (Job job : List.of(older, duringDraft, afterPublish, action)) {
                    application.command("replay", JSON.writeValueAsString(original(job)));
                    assertOneInbox(job);
                }
                await().atMost(Duration.ofSeconds(60)).untilAsserted(() ->
                        assertThat(receiver.command("metrics").path("skipped").asLong()).isGreaterThanOrEqualTo(skipped + 4));
                assertThat(providerAttempts(older)).isEqualTo(2);
                for (Job job : List.of(duringDraft, afterPublish, action)) { assertThat(providerAttempts(job)).isEqualTo(1); assertOneInbox(job); }
                assertThat(jobConnection(older)).isEqualTo(pinned);
                Files.writeString(evidence.resolve("rule-admission-provenance.json"), JSON.writeValueAsString(jdbc.queryForList(
                        "select id,tenant_id,source_app_id,request_source,source_event_id,rule_id,rule_revision_id,mq_binding_code,created_by_type,created_by_id,execution_reference from message_request where id in (" + jobs.stream().map(job -> Long.toString(job.requestId())).collect(Collectors.joining(",")) + ") order by id")));
                assertThat(jdbc.queryForList("select distinct connection_id from messaging_outbox_message where payload->>'jobId'=?", Long.class, older.id())).containsExactly(pinned);
                assertThat(jdbc.queryForList("select distinct execution_ref from notification_acceptance_attempt where delivery_id=?", String.class, older.deliveryId()))
                        .containsExactlyInAnyOrder("acceptance-process:" + firstConsumerPid, "acceptance-process:" + receiver.pid());
                Files.writeString(evidence.resolve("published-rule-pins.json"), JSON.writeValueAsString(Map.of(
                        "defaultBroker", broker, "selectedBroker", selectedKind, "rule", published,
                        "producerPidBefore", producerPid, "producerPidAfter", application.pid(),
                        "consumerPidBefore", firstConsumerPid, "consumerPidAfter", receiver.pid(),
                        "pinnedConnection", Long.toString(pinned), "event", event.path("event"))));
            }
        }
    }

    private Job eventJob(tools.jackson.databind.JsonNode result) {
        Job job = new Job(Long.parseLong(result.path("requestId").asText()), Long.parseLong(result.path("deliveryId").asText()),
                Long.parseLong(result.path("jobId").asText()), 1L, 11L, result.path("key").asText(), 1);
        jobs.add(job);
        return job;
    }

    private long jobConnection(Job job) {
        return jdbc.queryForObject("select connection_id from messaging_async_job_target where execution_scope='APP' and tenant_id=? and source_app_id=? and job_id=?",Long.class,job.tenant(),job.app(),job.jobId());
    }

    @Test
    void brokerOutageRetriesPersistedNotificationIntent() throws Exception {
        start(true, true, "5m");
        fixture.pause();
        Job job = create(1, 11, key(), false, 0, false, false);
        awaitOutbox(job, "RETRY");
        assertThat(jobStatus(job)).isEqualTo("PENDING");
        assertThat(providerAttempts(job)).isZero();
        assertThat(count("select max(attempts) from messaging_outbox_message where payload->>'jobId'=?", job.id())).isPositive();
        MessageEnvelope envelope = original(job);
        fixture.restart();
        delivered(job);
        consumed(envelope);
        assertThat(providerAttempts(job)).isEqualTo(1);
        assertOneInbox(job);
    }

    @Test
    void channelFailureRetriesThroughMqWithoutScannerExecutingLocally() throws Exception {
        start(true, true, "5m");
        Job job = create(1, 11, key(), false, 1, false, false);
        await().atMost(Duration.ofSeconds(90)).untilAsserted(() -> assertThat(jobStatus(job)).isEqualTo("WAITING_RETRY"));
        consumed(original(job));
        assertThat(providerAttempts(job)).isEqualTo(1);
        kill();
        start(true, false, "5m");
        application.command("scan");
        await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> assertThat(count(
                "select count(*) from messaging_outbox_message where payload->>'jobId'=? and status='SENT'", job.id()))
                .isGreaterThanOrEqualTo(2));
        assertThat(jobStatus(job)).isEqualTo("WAITING_RETRY");
        assertThat(providerAttempts(job)).isEqualTo(1);
        kill();
        start(true, true, "5m");
        delivered(job);
        assertThat(providerAttempts(job)).isEqualTo(2);
        assertThat(count("select attempts from async_job where job_id=?", job.jobId())).isEqualTo(2);
        assertOneInbox(job);
    }

    @Test
    void producerSigkillRecoversSendingIntentInANewJvm() throws Exception {
        start(true, true, "5m");
        fixture.pause();
        Job job = create(1, 11, key(), false, 0, false, false);
        awaitOutbox(job, "SENDING");
        long oldPid = application.pid();
        kill();
        assertThat(outboxStatus(job)).isEqualTo("SENDING");
        fixture.restart();
        start(true, true, "5m");
        assertThat(application.pid()).isNotEqualTo(oldPid);
        delivered(job);
        consumed(original(job));
        assertThat(providerAttempts(job)).isEqualTo(1);
        assertOneInbox(job);
    }

    @Test
    void runningNotificationRecoversPersistedTimeoutWithOneInboxAndANewPid() throws Exception {
        start(true, true, "30s");
        Job job = create(1, 11, key(), false, 0, true, false);
        await().atMost(Duration.ofSeconds(90)).untilAsserted(() -> {
            assertThat(jobStatus(job)).isEqualTo("RUNNING");
            assertThat(providerAttempts(job)).isEqualTo(1);
        });
        awaitOutbox(job, "SENT");
        assertOneInbox(job);
        long oldPid = application.pid();
        kill();
        assertThat(jobStatus(job)).isEqualTo("RUNNING");
        jdbc.update("update notification_acceptance_control set block_provider=false where request_key=?", job.key());
        start(true, true, "5m");
        assertThat(application.pid()).isNotEqualTo(oldPid);
        delivered(job);
        assertThat(providerAttempts(job)).isEqualTo(2);
        assertThat(count("select count(distinct execution_ref) from notification_acceptance_attempt where delivery_id=?",
                job.deliveryId())).isEqualTo(2);
        assertThat(count("select attempts from async_job where job_id=?", job.jobId())).isEqualTo(2);
        assertThat(count("select extract(epoch from timeout_at-next_run_at)::int from async_job where job_id=?", job.jobId())).isEqualTo(30);
        assertOneInbox(job);
    }

    @Test
    void completedDeliveryIsNotResentAfterCrashBeforeMqAcknowledgement() throws Exception {
        start(true, true, "5m");
        Job job = create(1, 11, key(), false, 0, false, true);
        MessageEnvelope envelope = original(job);
        await().atMost(Duration.ofSeconds(90)).untilAsserted(() -> {
            assertThat(jobStatus(job)).isEqualTo("SUCCEEDED");
            assertThat(consumeStatus(envelope)).isEqualTo("PROCESSING");
        });
        awaitOutbox(job, "SENT");
        kill();
        assertThat(consumeStatus(envelope)).isEqualTo("PROCESSING");
        jdbc.update("update notification_acceptance_control set block_after_job=false where request_key=?", job.key());
        start(true, true, "5m");
        consumed(envelope);
        assertThat(providerAttempts(job)).isEqualTo(1);
        assertThat(count("select attempts from async_job where job_id=?", job.jobId())).isEqualTo(1);
        assertOneInbox(job);
    }

    @Test
    void exhaustedQueuedTimeoutBudgetClosesTheDeliveryWithoutSending() throws Exception {
        start(true, false, "2s");
        Job job = create(1, 11, key(), false, 0, false, false);
        awaitOutbox(job, "SENT");
        await().atMost(Duration.ofSeconds(45)).pollInterval(Duration.ofMillis(500)).untilAsserted(() -> {
            application.command("scan");
            assertThat(jobStatus(job)).isEqualTo("TIMEOUT");
        });
        application.command("scan");
        assertThat(jdbc.queryForObject("select status from message_delivery where id=?", String.class,
                job.deliveryId())).isEqualTo("FAILED");
        assertThat(providerAttempts(job)).isZero();
        assertThat(count("select count(*) from inbox_message where delivery_id=?", job.deliveryId())).isZero();
    }

    @Test
    void restartRepairsTheGapAfterTerminalTaskCommitBeforeDeliveryRecovery() throws Exception {
        start(true, false, "2s", true);
        Job job = create(1, 11, key(), false, 0, false, false);
        awaitOutbox(job, "SENT");
        AcceptanceJvm original = application;
        var scanner = java.util.concurrent.Executors.newSingleThreadExecutor();
        try {
            var command = scanner.submit(() -> {
                while (true) {
                    original.command("scan");
                    Thread.sleep(500);
                }
            });
            await().atMost(Duration.ofSeconds(60)).untilAsserted(() -> assertThat(jobStatus(job)).isEqualTo("TIMEOUT"));
            assertThat(jdbc.queryForObject("select status from message_delivery where id=?", String.class,
                    job.deliveryId())).isEqualTo("PENDING");
            long oldPid = application.pid();
            kill();
            org.assertj.core.api.Assertions.assertThatThrownBy(() -> command.get(10, TimeUnit.SECONDS))
                    .isInstanceOf(java.util.concurrent.ExecutionException.class);
            start(true, false, "5m");
            assertThat(application.pid()).isNotEqualTo(oldPid);
            application.command("scan");
            assertThat(jdbc.queryForObject("select status from message_delivery where id=?", String.class,
                    job.deliveryId())).isEqualTo("FAILED");
            assertThat(providerAttempts(job)).isZero();
            assertThat(count("select count(*) from inbox_message where delivery_id=?", job.deliveryId())).isZero();
        } finally {
            scanner.shutdownNow();
        }
    }

    private void start(boolean messagingRuntime, boolean consumer, String timeout) throws Exception {
        start(messagingRuntime, consumer, timeout, false);
    }

    private void start(boolean messagingRuntime, boolean consumer, String timeout, boolean blockTerminalRecovery) throws Exception {
        application = new AcceptanceJvm(evidence, NotificationBrokerAcceptanceProcess.class,
                configuration(messagingRuntime,consumer,timeout,blockTerminalRecovery,true),1024);
        if (messagingRuntime && !configured) {
            application.command("configure",broker,fixture.address(),topic);
            configured=true;
        }
        if (!messagingRuntime) application.command("clear-defaults");
    }

    private Properties configuration(boolean messagingRuntime, boolean consumer, String timeout, boolean blockTerminalRecovery, boolean outbox) throws Exception {
        Properties properties = new Properties();
        properties.setProperty("notification.acceptance.block-terminal-recovery", Boolean.toString(blockTerminalRecovery));
        Path configuration = Path.of(SaaSForgeApplication.class.getProtectionDomain().getCodeSource().getLocation().toURI())
                .resolve("application.yml");
        assertThat(Files.isRegularFile(configuration)).as("production application configuration").isTrue();
        properties.putAll(Map.ofEntries(Map.entry("spring.config.location", configuration.toUri().toString()),
                Map.entry("spring.main.banner-mode", "off"),
                Map.entry("spring.flyway.enabled", "false"), Map.entry("spring.datasource.url", database.getJdbcUrl()),
                Map.entry("spring.datasource.username", database.getUsername()), Map.entry("spring.datasource.password", database.getPassword()),
                Map.entry("spring.datasource.hikari.maximum-pool-size", "8"),
                Map.entry("saasforge.auth.token-secret", fixtureSecret),
                Map.entry("saasforge.verification.code-secret", fixtureSecret),
                Map.entry("saasforge.verification.grant.secret", fixtureSecret),
                Map.entry("saasforge.security.api-key.pepper", fixtureSecret),
                Map.entry("saasforge.redis.enabled", "false"),
                Map.entry("saasforge.external-automation.enabled", "false"),
                Map.entry("saasforge.sandbox.maintenance.enabled", "false"),
                Map.entry("saasforge.file.storage.s3.endpoint", "http://127.0.0.1:1"),
                Map.entry("saasforge.scheduled-task.bootstrap-enabled", "false"),
                Map.entry("saasforge.scheduled-task.registry-reconciler.enabled", "false"),
                Map.entry("saasforge.async-task.retry-delay", "1s"), Map.entry("saasforge.notification.delivery.execution-timeout", timeout),
                Map.entry("saasforge.messaging.enabled", Boolean.toString(messagingRuntime)),
                Map.entry("saasforge.messaging.consumer.enabled", Boolean.toString(consumer)),
                Map.entry("saasforge.messaging.consumer.processing-lease", "2s"), Map.entry("saasforge.messaging.outbox.enabled", Boolean.toString(outbox)),
                Map.entry("saasforge.messaging.outbox.scan-interval", "200ms"), Map.entry("saasforge.messaging.outbox.retry-delay", "1s"),
                Map.entry("saasforge.messaging.outbox.sending-lease", "2s"), Map.entry("saasforge.messaging.outbox.max-attempts", "100"),
                Map.entry("saasforge.messaging.consumer.worker-group", PersistentMessagingAcceptanceFixture.NOTIFICATION_WORKERS),
                Map.entry("saasforge.messaging.clients.reconcile-interval", "200ms"),
                Map.entry("saasforge.notification.email.enabled", "false")));
        return properties;
    }

    private Job create(long tenant, long app, String key, boolean rollback, int failures, boolean block, boolean afterJob) throws Exception {
        var result = application.command("create", Long.toString(tenant), Long.toString(app), key, Boolean.toString(rollback),
                Integer.toString(failures), Boolean.toString(block), Boolean.toString(afterJob));
        Job job = new Job(Long.parseLong(result.path("requestId").asText()), Long.parseLong(result.path("deliveryId").asText()),
                Long.parseLong(result.path("jobId").asText()), tenant, app, key, result.path("admittedBeforeCommit").asInt());
        jobs.add(job);
        return job;
    }

    private void delivered(Job job) {
        await().atMost(Duration.ofSeconds(120)).pollInterval(Duration.ofMillis(500)).untilAsserted(() -> {
            application.command("scan");
            assertThat(jobStatus(job)).isEqualTo("SUCCEEDED");
            assertThat(jdbc.queryForObject("select status from message_delivery where id=?", String.class, job.deliveryId())).isEqualTo("SENT");
        });
    }

    private void assertOneInbox(Job job) {
        assertThat(count("select count(*) from inbox_message where tenant_id=? and delivery_id=?", job.tenant(), job.deliveryId())).isEqualTo(1);
        assertThat(jdbc.queryForObject("select content from inbox_message where tenant_id=? and delivery_id=?", String.class,
                job.tenant(), job.deliveryId())).isEqualTo("Hello durable notice");
    }

    private void awaitOutbox(Job job, String status) {
        await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> assertThat(outboxStatus(job)).isEqualTo(status));
    }

    private String outboxStatus(Job job) {
        return jdbc.queryForObject("select status from messaging_outbox_message where payload->>'jobId'=? order by outbox_id limit 1", String.class, job.id());
    }

    private String jobStatus(Job job) {
        return jdbc.queryForObject("select status from async_job where job_id=?", String.class, job.jobId());
    }

    private int providerAttempts(Job job) {
        return count("select count(*) from notification_acceptance_attempt where delivery_id=?", job.deliveryId());
    }

    private MessageEnvelope original(Job job) {
        return jdbc.queryForObject("select * from messaging_outbox_message where payload->>'jobId'=? order by outbox_id limit 1",
                (row, index) -> new MessageEnvelope(ExecutionScope.valueOf(row.getString("execution_scope")), row.getString("message_id"),
                        row.getString("channel_code"), row.getString("message_key"), MessageBrokerType.valueOf(row.getString("broker_type")),
                        row.getLong("tenant_id"), row.getLong("source_app_id"), row.getString("trace_id"),
                        JSON.readValue(row.getString("headers_payload"), new TypeReference<Map<String, String>>() { }),
                        row.getString("payload"), row.getTimestamp("created_at").toInstant(),
                        new io.saasforge.messaging.core.MessageTargetReference(
                                new io.saasforge.metadata.MetadataOwner(io.saasforge.metadata.MetadataScope.valueOf(row.getString("binding_scope")),(Long)row.getObject("binding_app_id"),null),
                                row.getLong("binding_revision_id"),row.getLong("connection_id"),row.getLong("connection_revision_id"))), job.id());
    }

    private void consumed(MessageEnvelope envelope) {
        await().atMost(Duration.ofSeconds(120)).untilAsserted(() -> {
            var statuses = jdbc.queryForList(
                    "select status from messaging_consume_log where message_id=? and tenant_id=? and source_app_id=?",
                    String.class, envelope.messageId(), envelope.tenantId(), envelope.sourceAppId());
            assertThat(statuses).containsExactly("SUCCEEDED");
        });
    }

    private String consumeStatus(MessageEnvelope envelope) {
        return jdbc.queryForObject("select status from messaging_consume_log where message_id=? and tenant_id=? and source_app_id=?",
                String.class, envelope.messageId(), envelope.tenantId(), envelope.sourceAppId());
    }

    private int count(String sql, Object... parameters) {
        return jdbc.queryForObject(sql, Integer.class, parameters);
    }

    private void kill() throws Exception {
        if (application != null) { application.close(); }
    }

    private static String key() { return "notification-" + UUID.randomUUID(); }

    record Job(long requestId, long deliveryId, long jobId, long tenant, long app, String key, int admittedBeforeCommit) {
        String id() { return Long.toString(jobId); }
    }
}
