package io.saasforge.app.credential.upgrade;

import io.saasforge.app.credential.broker.BrokerCredentialPolicy;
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
class KafkaCredentialAdoptionPostgresTest {
    @Container static final PostgreSQLContainer DATABASE = new PostgreSQLContainer("postgres:18-alpine");

    @TempDir Path directory;

    @Test
    void historicalCiphertextKeepsExactOwnerAndRevisionAcrossRollbackAndCutover() throws Exception {
        var source = new DriverManagerDataSource(DATABASE.getJdbcUrl(), DATABASE.getUsername(), DATABASE.getPassword());
        var flyway = Flyway.configure().dataSource(source).load();
        int pending = flyway.info().pending().length;
        assertThat(flyway.migrate().migrationsExecuted).isEqualTo(pending);
        PlatformSchemaFixture.seedScope(source, 11L, 71L);
        PlatformSchemaFixture.seedScope(source, 22L, 72L);
        var jdbc = new JdbcTemplate(source);
        var priorHistory = jdbc.queryForList("select to_jsonb(h)::text from flyway_schema_history h order by installed_rank", String.class);
        var key = new byte[32];
        var cipher = new AesGcmMessagingCredentialCipher(new AesGcmCredentialCipher(Map.of("legacy", key), "legacy", new SecureRandom()));
        legacy(jdbc, cipher, MetadataOwner.app(11L), 100L, 101L, "first-app");
        legacy(jdbc, cipher, MetadataOwner.app(22L), 200L, 201L, "second-app");
        legacy(jdbc, cipher, MetadataOwner.global(), 300L, 301L, "platform");
        var priorRevisions = jdbc.queryForList("select to_jsonb(r)::text from messaging_connection_revision r order by id", String.class);
        var keyFile = directory.resolve("legacy-keys.json");
        var wrongKey = new byte[32];
        wrongKey[0] = 1;
        writeKey(keyFile, wrongKey);

        var sourceAdapter = ServiceLoader.load(CredentialAdoptionSource.Factory.class).stream().map(ServiceLoader.Provider::get)
                .filter(factory -> factory.batchCode().equals(BrokerCredentialPolicy.TYPE)).findFirst().orElseThrow()
                .create(Map.of(KafkaCredentialAdoptionFactory.KEY_FILE, keyFile.toString())::get);
        var migration = command(source, sourceAdapter);
        var preflight = migration.run(Phase.PREFLIGHT, new Manifest(List.of()), null, null);
        assertThat(preflight.inventory()).extracting(item -> item.authorization().source().resourceId()).containsExactly(101L, 201L, 301L);
        var manifest = new Manifest(preflight.inventory().stream().map(CredentialAdoptionSource.InventoryItem::authorization).toList());
        assertThat(sourceAdapter.quiescent(jdbc)).isTrue();
        var staged = FileParseDeliveryAdoptionFixture.restage(migration, manifest, proof());
        assertThat(staged.state()).as("stage code: %s", staged.code()).isEqualTo("STAGED");
        var readiness = new CredentialAdoptionReadiness(source);
        assertThatThrownBy(() -> readiness.requireReady(BrokerCredentialPolicy.TYPE, BrokerCredentialSlots.STAGE, false))
                .hasMessage("CREDENTIAL_ADOPTION_UNVERIFIED");
        long attempt = Long.parseLong(staged.attemptId());
        assertThat(migration.run(Phase.IMPORT, manifest, proof(), attempt).code()).isEqualTo("KAFKA_LEGACY_MATERIAL_UNAVAILABLE");
        assertThat(jdbc.queryForObject("select count(*) from messaging_broker_credential_revision", Long.class)).isZero();
        writeKey(keyFile, key);

        assertThat(migration.run(Phase.IMPORT, manifest, proof(), attempt).state()).isEqualTo("IMPORTED");
        assertThat(migration.run(Phase.VERIFY, manifest, proof(), attempt).state()).isEqualTo("VERIFIED");
        assertThat(migration.run(Phase.CUTOVER, manifest, proof(), attempt).state()).isEqualTo("CUTOVER");
        assertThat(migration.run(Phase.CUTOVER, manifest, proof(), attempt).reentry()).isTrue();
        readiness.requireReady(BrokerCredentialPolicy.TYPE, BrokerCredentialSlots.STAGE, false);
        var slots = new BrokerCredentialSlots(jdbc);
        slots.requireCompleteAdoption();
        assertStartupIntegrity(source, jdbc, slots);

        assertThat(jdbc.queryForList("""
                select b.consumer_id from credential_binding b join messaging_broker_credential_revision r on r.binding_id=b.id
                where b.consumer_type='MESSAGING_KAFKA' and b.owner_scope=r.scope and b.app_id is not distinct from r.app_id
                    and b.fixed_material_version=1 order by b.consumer_id
                """, Long.class)).containsExactly(101L, 201L, 301L);
        assertThat(jdbc.queryForList("select to_jsonb(r)::text from messaging_connection_revision r order by id", String.class)).isEqualTo(priorRevisions);
        assertThat(jdbc.queryForList("select to_jsonb(h)::text from flyway_schema_history h order by installed_rank limit 84", String.class))
                .isEqualTo(priorHistory);
        assertThat(jdbc.queryForObject("""
                select count(*) from pg_constraint c join pg_namespace n on n.oid=c.connamespace
                where c.contype='f' and n.nspname=current_schema()
                """, Long.class)).isZero();
    }

    private static void assertStartupIntegrity(DriverManagerDataSource source, JdbcTemplate jdbc, BrokerCredentialSlots slots) {
        var transactions = new TransactionTemplate(new DataSourceTransactionManager(source));
        Long link = jdbc.queryForObject("select binding_id from messaging_broker_credential_revision where connection_revision_id=101", Long.class);
        Long root = jdbc.queryForObject("select credential_id from credential_binding where id=?", Long.class, link);
        for (var mutation : List.of(
                "update messaging_broker_credential_revision set binding_id=999999999 where connection_revision_id=101",
                "update credential_binding set app_id=22,consumer_app_id=22 where id=" + link,
                "update credential_binding set consumer_id=102 where id=" + link,
                "update credential_binding set security_configuration_digest=repeat('a',64) where id=" + link,
                "update credential_binding set target_identity=repeat('a',64) where id=" + link,
                "update credential_binding set fixed_material_version=99 where id=" + link,
                "delete from credential where id=" + root)) {
            transactions.executeWithoutResult(status -> {
                jdbc.update(mutation);
                assertThatThrownBy(slots::requireCompleteAdoption).hasMessage("MESSAGING_KAFKA_ADOPTION_INCOMPLETE");
                status.setRollbackOnly();
            });
        }
        transactions.executeWithoutResult(status -> {
            jdbc.update("""
                    update credential_binding set status='UNBOUND',unbound_at=now(),unbound_by_type='SYSTEM',
                        unbound_execution_reference='credential-adoption:kafka-fixture-retired' where id=?
                    """, link);
            jdbc.update("update credential set status='REVOKED' where id=?", root);
            jdbc.update("delete from credential_secret where credential_id=?", root);
            slots.requireCompleteAdoption();
            status.setRollbackOnly();
        });
    }

    static void legacy(JdbcTemplate jdbc, AesGcmMessagingCredentialCipher cipher, MetadataOwner owner,
            Long connectionId, Long revisionId, String code) {
        jdbc.update("""
                insert into messaging_connection(id,scope,app_id,broker_type,code,name,status,
                    active_revision_id,latest_revision_no,version_no,created_by,created_at,updated_by,updated_at)
                values (?,?,?,'KAFKA',?,?,'ACTIVE',?,1,1,71,now(),71,now())
                """, connectionId, owner.scope().name(), owner.appId(), code, code, revisionId);
        var encrypted = cipher.encrypt(owner, connectionId, revisionId, MessageBrokerType.KAFKA,
                new BrokerCredentials("USERNAME_PASSWORD", code, "synthetic-password-" + code));
        jdbc.update("""
                insert into messaging_connection_revision(id,scope,app_id,connection_id,revision_no,settings_payload,changed_by,created_at,
                    credential_ciphertext,credential_nonce,credential_key_version)
                values (?,?,?,?,1,cast(? as jsonb),71,now(),?,?,?)
                """, revisionId, owner.scope().name(), owner.appId(), connectionId, """
                {"brokerType":"KAFKA","endpoints":["broker.invalid:9094"],"securityProtocol":"SASL_SSL","authentication":"SCRAM-SHA-512","timeout":"PT5S"}
                """, encrypted.ciphertext(), encrypted.nonce(), encrypted.keyVersion());
    }

    private static void writeKey(Path file, byte[] key) throws java.io.IOException {
        Files.writeString(file, """
                {"activeKeyVersion":"legacy","keys":{"legacy":"%s"}}
                """.formatted(Base64.getEncoder().encodeToString(key)));
    }
}
