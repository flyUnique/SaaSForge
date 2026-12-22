package io.saasforge.app.credential.upgrade;

import io.saasforge.app.credential.broker.BrokerCredentialSlots;
import io.saasforge.app.credential.schema.CredentialAdoptionReadiness;
import io.saasforge.messaging.core.MessageBrokerType;
import io.saasforge.messaging.core.config.BrokerCredentials;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.security.crypto.AesGcmCredentialCipher;
import io.saasforge.testsupport.PlatformSchemaFixture;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.ServiceLoader;

import static io.saasforge.app.credential.upgrade.CredentialConsumerAdoptionCommand.Manifest;
import static io.saasforge.app.credential.upgrade.CredentialConsumerAdoptionCommand.Phase;
import static io.saasforge.app.credential.upgrade.FileParseDeliveryAdoptionFixture.command;
import static io.saasforge.app.credential.upgrade.FileParseDeliveryAdoptionFixture.proof;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Testcontainers
class NativeBrokerCredentialAdoptionPostgresTest {
    @Container static final PostgreSQLContainer DATABASE = new PostgreSQLContainer("postgres:16-alpine");

    @TempDir Path directory;

    @Test
    void importsExactOldEnvelopesIntoDistinctPurposeSlotsAndKeepsTerminalHistory() throws Exception {
        var database = new DriverManagerDataSource(DATABASE.getJdbcUrl(), DATABASE.getUsername(), DATABASE.getPassword());
        var flyway = Flyway.configure().dataSource(database).load();
        int pending = flyway.info().pending().length;
        assertThat(flyway.migrate().migrationsExecuted).isEqualTo(pending);
        PlatformSchemaFixture.seedScope(database, 11L, 71L);
        PlatformSchemaFixture.seedScope(database, 22L, 72L);
        var jdbc = new JdbcTemplate(database);
        var history = jdbc.queryForList("select to_jsonb(h)::text from flyway_schema_history h order by installed_rank", String.class);
        var key = new byte[32];
        var cipher = new AesGcmMessagingCredentialCipher(new AesGcmCredentialCipher(Map.of("legacy", key), "legacy", new SecureRandom()));
        seedLegacySources(jdbc, cipher);
        var pins = pinnedRows(jdbc);
        var revisions = jdbc.queryForList("select to_jsonb(r)::text from messaging_connection_revision r order by id", String.class);
        var keyFile = directory.resolve("legacy-keys.json");
        var wrongKey = key.clone();
        wrongKey[0] = 1;
        writeKey(keyFile, wrongKey);

        var adapter = ServiceLoader.load(CredentialAdoptionSource.Factory.class).stream().map(ServiceLoader.Provider::get)
                .filter(factory -> factory.batchCode().equals(BrokerCredentialSlots.NATIVE_BATCH)).findFirst().orElseThrow()
                .create(Map.of(KafkaCredentialAdoptionFactory.KEY_FILE, keyFile.toString())::get);
        var migration = command(database, adapter);
        var preflight = migration.run(Phase.PREFLIGHT, new Manifest(List.of()), null, null);
        assertThat(preflight.inventory()).extracting(item -> item.authorization().source().resourceId())
                .containsExactlyInAnyOrder(101L, 201L, 201L, 301L, 301L, 501L);
        var manifest = new Manifest(preflight.inventory().stream().map(CredentialAdoptionSource.InventoryItem::authorization).toList());
        jdbc.update("update async_job set status='RUNNING' where job_id=603");
        assertThat(adapter.quiescent(jdbc)).isFalse();
        jdbc.update("update async_job set status='WAITING_RETRY' where job_id=603");
        assertThat(adapter.quiescent(jdbc)).isTrue();
        var staged = FileParseDeliveryAdoptionFixture.restage(migration, manifest, proof());
        assertThat(staged.state()).as("stage code: %s", staged.code()).isEqualTo("STAGED");
        var readiness = new CredentialAdoptionReadiness(database);
        assertThatThrownBy(() -> readiness.requireReady(BrokerCredentialSlots.NATIVE_BATCH, BrokerCredentialSlots.NATIVE_STAGE, false))
                .hasMessage("CREDENTIAL_ADOPTION_UNVERIFIED");
        long attempt = Long.parseLong(staged.attemptId());
        assertThat(migration.run(Phase.IMPORT, manifest, proof(), attempt).code()).isEqualTo("NATIVE_BROKER_LEGACY_MATERIAL_UNAVAILABLE");
        assertThat(jdbc.queryForObject("select count(*) from messaging_broker_credential_revision", Long.class)).isZero();
        writeKey(keyFile, key);
        assertThat(migration.run(Phase.IMPORT, manifest, proof(), attempt).state()).isEqualTo("IMPORTED");
        assertThat(migration.run(Phase.VERIFY, manifest, proof(), attempt).state()).isEqualTo("VERIFIED");
        assertThat(migration.run(Phase.CUTOVER, manifest, proof(), attempt).state()).isEqualTo("CUTOVER");
        assertThat(migration.run(Phase.CUTOVER, manifest, proof(), attempt).reentry()).isTrue();
        readiness.requireReady(BrokerCredentialSlots.NATIVE_BATCH, BrokerCredentialSlots.NATIVE_STAGE, false);
        var slots = new BrokerCredentialSlots(jdbc);
        slots.requireCompleteNativeAdoption();

        assertThat(jdbc.queryForList("""
                select concat(b.consumer_id,':',b.use_purpose,':',b.authentication_scheme)
                from credential_binding b join messaging_broker_credential_revision r on r.binding_id=b.id
                where b.owner_scope=r.scope and b.app_id is not distinct from r.app_id and b.fixed_material_version=1
                """, String.class)).containsExactlyInAnyOrder("101:BROKER_CONNECTION:ROCKETMQ_ACL",
                "201:BROKER_CONNECTION:USERNAME_PASSWORD", "201:BROKER_TOPOLOGY_READ:BASIC",
                "301:BROKER_CONNECTION:USERNAME_PASSWORD", "301:BROKER_TOPOLOGY_READ:BASIC", "501:BROKER_CONNECTION:ROCKETMQ_ACL");
        assertThat(pinnedRows(jdbc)).isEqualTo(pins);
        assertThat(jdbc.queryForList("select to_jsonb(r)::text from messaging_connection_revision r order by id", String.class)).isEqualTo(revisions);
        assertThat(jdbc.queryForList("select to_jsonb(h)::text from flyway_schema_history h order by installed_rank limit 86", String.class))
                .isEqualTo(history);

        var transactions = new TransactionTemplate(new DataSourceTransactionManager(database));
        var link = jdbc.queryForObject("""
                select binding_id from messaging_broker_credential_revision where connection_revision_id=201 and binding_purpose='BROKER_TOPOLOGY_READ'
                """, Long.class);
        for (var mutation : List.of(
                "delete from messaging_broker_credential_revision where binding_id=" + link,
                "update messaging_broker_credential_revision set app_id=11 where binding_id=" + link,
                "update credential_binding set target_identity=repeat('a',64) where id=" + link,
                "update credential_binding set consumer_id=202 where id=" + link)) {
            transactions.executeWithoutResult(status -> {
                jdbc.update(mutation);
                assertThatThrownBy(slots::requireCompleteNativeAdoption).hasMessage("MESSAGING_ROCKET_RABBIT_ADOPTION_INCOMPLETE");
                status.setRollbackOnly();
            });
        }
        transactions.executeWithoutResult(status -> {
            jdbc.update("""
                    update credential_binding set status='UNBOUND',unbound_at=now(),unbound_by_type='SYSTEM',
                        unbound_execution_reference='credential-adoption:native-fixture-retired' where id=?
                    """, link);
            jdbc.update("update credential set status='REVOKED' where id=(select credential_id from credential_binding where id=?)", link);
            jdbc.update("delete from credential_secret where credential_id=(select credential_id from credential_binding where id=?)", link);
            slots.requireCompleteNativeAdoption();
            status.setRollbackOnly();
        });
        assertThat(jdbc.queryForObject("""
                select count(*) from pg_constraint c join pg_namespace n on n.oid=c.connamespace
                where c.contype='f' and n.nspname=current_schema()
                """, Long.class)).isZero();
    }

    static void seedLegacySources(JdbcTemplate jdbc, AesGcmMessagingCredentialCipher cipher) {
        String rocket = """
                {"brokerType":"ROCKETMQ","endpoints":["rocket.invalid:9876"],"producerGroup":"saasforge-publisher",
                    "tls":false,"credentialKind":"ACCESS_KEY","timeout":"PT5S"}
                """;
        String rabbit = """
                {"brokerType":"RABBITMQ","endpoints":["rabbit.invalid:5672"],"virtualHost":"/isolated",
                    "tls":false,"timeout":"PT5S","managementEndpoint":"http://mgmt.invalid:15672"}
                """;
        seed(jdbc, cipher, MetadataOwner.app(11L), 100L, MessageBrokerType.ROCKETMQ, rocket, "ACTIVE");
        seed(jdbc, cipher, MetadataOwner.app(22L), 200L, MessageBrokerType.RABBITMQ, rabbit, "ACTIVE");
        seed(jdbc, cipher, MetadataOwner.global(), 300L, MessageBrokerType.RABBITMQ, rabbit, "DISABLED");
        seed(jdbc, cipher, MetadataOwner.app(11L), 400L, MessageBrokerType.RABBITMQ, rabbit, "ARCHIVED");
        seed(jdbc, cipher, MetadataOwner.app(11L), 500L, MessageBrokerType.ROCKETMQ, rocket, "ARCHIVED");
        seedPins(jdbc);
    }

    private static void seedPins(JdbcTemplate jdbc) {
        jdbc.update("""
                insert into messaging_binding(id,scope,app_id,channel_code,default_target,code,name,status,
                    active_revision_id,latest_revision_no,version_no,created_by,created_at,updated_by,updated_at)
                values (601,'APP',22,'async-job',false,'old-binding','Old binding','ACTIVE',602,1,1,71,now(),71,now())
                """);
        jdbc.update("""
                insert into messaging_binding_revision(id,scope,app_id,revision_no,changed_by,created_at,binding_id,
                    connection_scope,connection_app_id,connection_id,connection_revision_id,broker_type,destination_payload,publish_mode)
                values (602,'APP',22,1,71,now(),601,'APP',22,200,201,'RABBITMQ',
                    '{"exchange":"fixture","routingKey":"old"}','RELIABLE_OUTBOX')
                """);
        jdbc.update("""
                insert into messaging_subscription(id,scope,app_id,worker_group,code,name,status,
                    active_revision_id,latest_revision_no,version_no,created_by,created_at,updated_by,updated_at)
                values (604,'APP',22,'old-worker','old-sub','Old subscription','ACTIVE',605,1,1,71,now(),71,now())
                """);
        jdbc.update("""
                insert into messaging_subscription_revision(id,scope,app_id,revision_no,changed_by,created_at,subscription_id,
                    binding_revision_id,connection_id,worker_group,settings_payload,physical_queue)
                values (605,'APP',22,1,71,now(),604,602,200,'old-worker',
                    '{"consumerCode":"async-job","queueName":"old-q","bindingKey":"old","initialPosition":"NONE","concurrency":1}', 'old-q')
                """);
        jdbc.update("""
                insert into async_job(job_id,tenant_id,source_app_id,execution_scope,job_type,biz_type,biz_id,trigger_mode,status,payload,
                    max_attempts,next_run_at,created_at,updated_at,requested_by_type,requested_by_id)
                values (603,71,11,'APP','native-fixture','connection','500','MQ','WAITING_RETRY','{}',1,now(),now(),now(),'SYSTEM',null),
                       (607,71,11,'APP','native-fixture','connection','400','MQ','SUCCEEDED','{}',1,now(),now(),now(),'SYSTEM',null)
                """);
        jdbc.update("""
                insert into messaging_async_job_target(id,job_id,execution_scope,tenant_id,source_app_id,binding_scope,binding_app_id,
                    binding_revision_id,connection_id,connection_revision_id,trace_id,accepted_at)
                values (606,603,'APP',71,11,'APP',11,609,500,501,'old-job-active',now()),
                       (608,607,'APP',71,11,'APP',11,610,400,401,'old-job-terminal',now())
                """);
        jdbc.update("""
                insert into messaging_outbox_message(outbox_id,tenant_id,source_app_id,message_id,message_key,channel_code,broker_type,
                    status,max_attempts,next_run_at,created_at,updated_at,execution_scope,connection_id,connection_revision_id,
                    binding_revision_id,binding_scope,binding_app_id)
                values (611,71,11,'pending-old-message','pending-key','async-job','ROCKETMQ','PENDING',3,now(),now(),now(),
                    'APP',500,501,609,'APP',11),
                       (612,71,11,'terminal-old-message','terminal-key','async-job','RABBITMQ','SENT',3,now(),now(),now(),
                    'APP',400,401,610,'APP',11)
                """);
    }

    static List<String> pinnedRows(JdbcTemplate jdbc) {
        return jdbc.queryForList("""
                select to_jsonb(o)::text from messaging_outbox_message o union all
                select to_jsonb(j)::text from messaging_async_job_target j union all
                select to_jsonb(s)::text from messaging_subscription_revision s order by 1
                """, String.class);
    }

    private static void seed(JdbcTemplate jdbc, AesGcmMessagingCredentialCipher cipher, MetadataOwner owner, Long connectionId,
            MessageBrokerType broker, String settings, String status) {
        long revisionId = connectionId + 1;
        String code = "connection-" + connectionId;
        jdbc.update("""
                insert into messaging_connection(id,scope,app_id,broker_type,code,name,status,
                    active_revision_id,latest_revision_no,version_no,created_by,created_at,updated_by,updated_at)
                values (?,?,?,?,?,?,?, ?,1,1,71,now(),71,now())
                """, connectionId, owner.scope().name(), owner.appId(), broker.name(), code, code, status, revisionId);
        var encrypted = cipher.encrypt(owner, connectionId, revisionId, broker,
                new BrokerCredentials(broker == MessageBrokerType.RABBITMQ ? "USERNAME_PASSWORD" : "ACCESS_KEY",
                        code, "synthetic-password-" + code));
        jdbc.update("""
                insert into messaging_connection_revision(id,scope,app_id,connection_id,revision_no,settings_payload,changed_by,created_at,
                    credential_ciphertext,credential_nonce,credential_key_version)
                values (?,?,?,?,1,cast(? as jsonb),71,now(),?,?,?)
                """, revisionId, owner.scope().name(), owner.appId(), connectionId, settings,
                encrypted.ciphertext(), encrypted.nonce(), encrypted.keyVersion());
    }

    static void writeKey(Path file, byte[] key) throws java.io.IOException {
        Files.writeString(file, """
                {"activeKeyVersion":"legacy","keys":{"legacy":"%s"}}
                """.formatted(Base64.getEncoder().encodeToString(key)));
    }
}
