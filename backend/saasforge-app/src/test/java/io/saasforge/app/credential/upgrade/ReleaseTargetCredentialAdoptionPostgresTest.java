package io.saasforge.app.credential.upgrade;

import io.saasforge.app.credential.releasetarget.ReleaseTargetCredentialSlots;
import io.saasforge.metadatarelease.port.ReleasePromotionRepository.TargetRecord;
import io.saasforge.app.credential.schema.CredentialAdoptionReadiness;
import io.saasforge.security.crypto.AesGcmCredentialCipher;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.security.SecureRandom;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.ServiceLoader;
import java.util.concurrent.atomic.AtomicReference;

import static io.saasforge.app.credential.upgrade.CredentialConsumerAdoptionCommand.Manifest;
import static io.saasforge.app.credential.upgrade.CredentialConsumerAdoptionCommand.Phase;
import static io.saasforge.app.credential.upgrade.FileParseDeliveryAdoptionFixture.proof;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Testcontainers
class ReleaseTargetCredentialAdoptionPostgresTest {
    @Container static final PostgreSQLContainer DATABASE = new PostgreSQLContainer("postgres:16-alpine");
    private static final String BATCH = ReleaseTargetCredentialSlots.TYPE;
    private static final String STAGE = ReleaseTargetCredentialSlots.STAGE;
    private static final Long TARGET_ID = 81001L;
    private static final String SECRET = "synthetic-receiver-material-for-release-adoption";

    @Test
    void importsTheExactOldKeyAndPreservesOriginalKnownAndUnknownPromotions() {
        var database = new DriverManagerDataSource(DATABASE.getJdbcUrl(), DATABASE.getUsername(), DATABASE.getPassword());
        var flyway = Flyway.configure().dataSource(database).locations("classpath:db/migration").load();
        int pending = flyway.info().pending().length;
        assertThat(flyway.migrate().migrationsExecuted).isEqualTo(pending);
        var jdbc = new JdbcTemplate(database);
        var beforeHistory = jdbc.queryForList("select to_jsonb(h)::text from flyway_schema_history h order by installed_rank", String.class);
        String appCode = jdbc.queryForObject("select app_code from sys_app where id=1", String.class);
        byte[] key = new byte[32];
        java.util.Arrays.fill(key, (byte) 8);
        var encrypted = new AesGcmCredentialCipher(Map.of("historical-v3", key), "historical-v3", new SecureRandom())
                .encrypt("metadata-release-target:1:remote".getBytes(StandardCharsets.UTF_8), SECRET.getBytes(StandardCharsets.UTF_8));
        jdbc.update("""
                insert into metadata_release_target(id,app_id,target_code,target_environment_id,target_app_code,service_base_url,
                    status,created_by_type,created_by_id,created_at,updated_by_type,updated_by_id,updated_at,version_no,
                    credential_ciphertext,credential_nonce,credential_key_version)
                values (?,1,'remote','receiver-blue',?,'https://127.0.0.1:8443','ACTIVE',
                    'SYS_USER',1,now(),'SYS_USER',1,now(),7,?,?,?)
                """, TARGET_ID, appCode, encrypted.ciphertext(), encrypted.nonce(), encrypted.keyVersion());
        jdbc.update("""
                insert into metadata_release_promotion(id,app_id,target_id,bundle_id,idempotency_key,target_environment_id,
                    target_installation_id,state,requested_by_type,requested_by_id,created_at,updated_at,version_no)
                values (81002,1,?,81004,'original-known','receiver-blue',991,'RECEIVED','SYS_USER',1,now(),now(),1),
                       (81003,1,?,81004,'original-unknown','receiver-blue',null,'SENDING','SYS_USER',1,now(),now(),0)
                """, TARGET_ID, TARGET_ID);
        var beforePromotions = jdbc.queryForList("select (to_jsonb(p)-'credential_slot_id'-'legacy_receipt_only')::text from metadata_release_promotion p order by id", String.class);
        var factory = ServiceLoader.load(CredentialAdoptionSource.Factory.class).stream().map(ServiceLoader.Provider::get)
                .filter(candidate -> BATCH.equals(candidate.batchCode())).findFirst().orElseThrow();
        var keys = new AtomicReference<String>();
        var allowedLoopback = new java.util.concurrent.atomic.AtomicBoolean(true);
        var adapter = factory.create(name -> {
            if (name.equals(ReleaseTargetCredentialAdoptionFactory.KEYRING)) return keys.get();
            return name.equals("SAASFORGE_METADATA_RELEASE_LEGACY_ALLOW_LOOPBACK") ? Boolean.toString(allowedLoopback.get()) : null;
        });
        var command = FileParseDeliveryAdoptionFixture.command(database, adapter);
        var readiness = new CredentialAdoptionReadiness(database);
        assertThat(readiness.status(BATCH, STAGE, false)).isEqualTo(CredentialAdoptionReadiness.Status.VERIFIED_EMPTY);

        var preflight = command.run(Phase.PREFLIGHT, new Manifest(List.of()), null, null);
        assertThat(preflight.code()).isEqualTo("MANIFEST_MISMATCH");
        var manifest = new Manifest(preflight.inventory().stream().map(CredentialAdoptionSource.InventoryItem::authorization).toList());
        assertThat(manifest.authorizations()).hasSize(1).allSatisfy(item -> {
            assertThat(item.source().owner().appId()).isEqualTo(1);
            assertThat(item.source().resourceId()).isEqualTo(TARGET_ID);
            assertThat(item.binding().policy().target().identity()).isEqualTo("https://127.0.0.1:8443");
            assertThat(item.binding().policy().revision()).isEqualTo(7);
            assertThat(item.binding().pinVersion()).isTrue();
        });
        assertThat(CredentialConsumerAdoptionCommand.JSON.writeValueAsString(preflight))
                .doesNotContain(encrypted.ciphertext(), encrypted.nonce(), SECRET);

        allowedLoopback.set(false);
        assertThat(command.run(Phase.PREFLIGHT, manifest, null, null).code()).isEqualTo("RELEASE_LEGACY_TARGET_UNAVAILABLE");
        assertThat(command.run(Phase.RESTAGE, manifest, proof(), Long.valueOf(preflight.attemptId())).code()).isEqualTo("RELEASE_LEGACY_TARGET_UNAVAILABLE");
        assertThat(jdbc.queryForObject("select credential_ciphertext from metadata_release_target where id=?",
                String.class, TARGET_ID)).isEqualTo(encrypted.ciphertext());
        allowedLoopback.set(true);
        var staged = command.run(Phase.RESTAGE, manifest, proof(), Long.valueOf(preflight.attemptId()));
        assertThat(staged.state()).isEqualTo("STAGED");
        assertThatThrownBy(() -> readiness.requireReady(BATCH, STAGE, false)).hasMessage("CREDENTIAL_ADOPTION_UNVERIFIED");
        Long attempt = Long.valueOf(staged.attemptId());
        assertThat(command.run(Phase.IMPORT, manifest, proof(), attempt).code()).isEqualTo("RELEASE_LEGACY_KEY_UNAVAILABLE");
        keys.set("{\"historical-v3\":\"" + Base64.getEncoder().encodeToString(key) + "\"}");
        jdbc.update("update metadata_release_target set target_code='other-aad' where id=?", TARGET_ID);
        assertThat(command.run(Phase.IMPORT, manifest, proof(), attempt).code()).isEqualTo("MANIFEST_MISMATCH");
        jdbc.update("update metadata_release_target set target_code='remote',version_no=8 where id=?", TARGET_ID);
        assertThat(command.run(Phase.IMPORT, manifest, proof(), attempt).code()).isEqualTo("MANIFEST_MISMATCH");
        jdbc.update("update metadata_release_target set version_no=7 where id=?", TARGET_ID);
        assertThat(command.run(Phase.IMPORT, manifest, proof(), attempt).state()).isEqualTo("IMPORTED");
        assertThat(command.run(Phase.IMPORT, manifest, proof(), attempt).reentry()).isTrue();
        assertThat(command.run(Phase.VERIFY, manifest, proof(), attempt).state()).isEqualTo("VERIFIED");
        assertThat(command.run(Phase.CUTOVER, manifest, proof(), attempt).state()).isEqualTo("CUTOVER");
        keys.set(null);
        assertThat(command.run(Phase.CUTOVER, manifest, proof(), attempt).reentry()).isTrue();
        readiness.requireReady(BATCH, STAGE, false);

        assertThat(jdbc.queryForMap("""
                select credential_slot_id,credential_ciphertext,credential_nonce,credential_key_version,version_no
                from metadata_release_target where id=?
                """, TARGET_ID)).containsEntry("credential_slot_id", TARGET_ID).containsEntry("version_no", 7L)
                .containsEntry("credential_ciphertext", null).containsEntry("credential_nonce", null).containsEntry("credential_key_version", null);
        assertThat(jdbc.queryForMap("""
                select s.state,b.authentication_scheme,b.owner_scope,b.consumer_owner_scope,b.fixed_material_version,
                    b.consumer_policy_revision,b.consumer_id
                from metadata_release_target_credential s join credential_binding b on b.id=s.binding_id
                where s.app_id=1 and s.target_id=?
                """, TARGET_ID)).containsEntry("state", "ACTIVE").containsEntry("authentication_scheme", "API_KEY")
                .containsEntry("owner_scope", "APP").containsEntry("consumer_owner_scope", "APP")
                .containsEntry("fixed_material_version", 1L).containsEntry("consumer_policy_revision", 7L)
                .containsEntry("consumer_id", TARGET_ID);
        assertThat(jdbc.queryForList("""
                select (to_jsonb(p)-'credential_slot_id'-'legacy_receipt_only')::text from metadata_release_promotion p
                where credential_slot_id=? and legacy_receipt_only order by id
                """, String.class, TARGET_ID)).isEqualTo(beforePromotions);
        assertThat(jdbc.queryForList("select to_jsonb(h)::text from flyway_schema_history h order by installed_rank",
                String.class)).isEqualTo(beforeHistory);
        assertThat(jdbc.queryForObject("select count(*) from pg_constraint where contype='f' and connamespace=current_schema()::regnamespace",
                Long.class)).isZero();
        Long root = jdbc.queryForObject("select selected_credential_id from metadata_release_target_credential where app_id=1 and id=?",
                Long.class, TARGET_ID);
        jdbc.update("""
                insert into metadata_release_target_credential
                    (id,app_id,target_id,target_code,target_environment_id,target_app_code,service_base_url,security_revision,
                     selected_credential_id,selected_material_version,state,actor_id,operation_tenant_id,session_id,created_at,expires_at)
                select 81005,app_id,81005,'failed-before-wire','discarded',target_app_code,'https://127.0.0.1:9443',
                    0,selected_credential_id,1,'FAILED',1,1,1,created_at-interval '3 minutes',created_at-interval '1 minute'
                from metadata_release_target_credential where app_id=1 and id=?
                """, TARGET_ID);
        assertThat(flyway.migrate().migrationsExecuted).isZero();
        flyway.validate();
        assertThat(command.run(Phase.CUTOVER, manifest, proof(), attempt).reentry()).isTrue();

        var slots = new ReleaseTargetCredentialSlots(jdbc);
        var transaction = new org.springframework.transaction.support.TransactionTemplate(
                new org.springframework.jdbc.datasource.DataSourceTransactionManager(database));
        transaction.executeWithoutResult(status -> {
            jdbc.queryForObject("select id from credential where app_id=1 and id=? for update", Long.class, root);
            slots.requireCredentialDestination(new TargetRecord(TARGET_ID, 1L, "remote", "receiver-blue", appCode,
                    URI.create("https://127.0.0.1:8443"), "ACTIVE", 7L), root);
            assertThatThrownBy(() -> slots.requireCredentialDestination(
                    new TargetRecord(81005L, 1L, "failed-before-wire", "discarded", appCode,
                            URI.create("https://127.0.0.1:9443"), "ACTIVE", 0L), root))
                    .hasMessage("METADATA_RELEASE_CREDENTIAL_DESTINATION_MISMATCH");
        });

        readiness.requireReady(BATCH, STAGE, false);
        assertThat(command.run(Phase.CUTOVER, manifest, proof(), attempt + 1).code())
                .isEqualTo("ADOPTION_ATTEMPT_MISMATCH");
        assertThat(command.run(Phase.CUTOVER, new Manifest(List.of()), proof(), attempt).code())
                .isEqualTo("MANIFEST_MISMATCH");
        assertThat(command.run(Phase.VERIFY, manifest, proof(), attempt).code()).isEqualTo("PHASE_INVALID");
    }
}
