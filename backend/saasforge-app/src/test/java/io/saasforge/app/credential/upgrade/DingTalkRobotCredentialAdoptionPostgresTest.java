package io.saasforge.app.credential.upgrade;

import io.saasforge.app.credential.dingtalk.DingTalkRobotCredentialCutover;
import io.saasforge.app.credential.schema.CredentialAdoptionReadiness;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.net.InetAddress;
import java.net.URI;
import java.nio.file.Files;
import java.util.List;
import java.util.Map;
import java.util.ServiceLoader;
import java.util.concurrent.atomic.AtomicBoolean;

import static io.saasforge.app.credential.upgrade.CredentialConsumerAdoptionCommand.Manifest;
import static io.saasforge.app.credential.upgrade.CredentialConsumerAdoptionCommand.Phase;
import static io.saasforge.app.credential.upgrade.DingTalkRobotAdoptionFixture.ACCOUNT_ID;
import static io.saasforge.app.credential.upgrade.FileParseDeliveryAdoptionFixture.proof;
import static org.assertj.core.api.Assertions.assertThat;

@Testcontainers
class DingTalkRobotCredentialAdoptionPostgresTest {
    @Container static final PostgreSQLContainer DATABASE = new PostgreSQLContainer("postgres:16-alpine");

    @Test
    void independentlyGrantedPrivateTargetBlocksCutoverAndKeepsOriginalCiphertext() throws Exception {
        var root = new DriverManagerDataSource(DATABASE.getJdbcUrl(), DATABASE.getUsername(), DATABASE.getPassword());
        new org.springframework.jdbc.core.JdbcTemplate(root).execute("create database private_robot");
        var database = new DriverManagerDataSource(DATABASE.getJdbcUrl().replace("/test", "/private_robot"),
                DATABASE.getUsername(), DATABASE.getPassword());
        var flyway = Flyway.configure().dataSource(database).locations("classpath:db/migration").load();
        var privateResolution = new AtomicBoolean(true);
        try (var fixture = new DingTalkRobotAdoptionFixture(flyway, URI.create("https://split-dns-robot.example:8443/robot"),
                (host, timeout) -> {
                    assertThat(org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
                    return List.of(InetAddress.getByAddress(privateResolution.get()
                            ? new byte[]{127, 0, 0, 1} : new byte[]{8, 8, 8, 8}));
                })) {
            var manifest = fixture.manifest();
            assertThat(fixture.command.run(Phase.PREFLIGHT, manifest, null, null).code()).isEqualTo("DINGTALK_LEGACY_TARGET_UNAVAILABLE");
            Long seededAttempt = fixture.jdbc.queryForObject(
                    "select id from credential_adoption_batch where batch_code=? and superseded_by_attempt_id is null",
                    Long.class, DingTalkRobotCredentialCutover.BATCH);
            assertThat(fixture.command.run(Phase.RESTAGE, manifest, proof(), seededAttempt).code())
                    .isEqualTo("DINGTALK_LEGACY_TARGET_UNAVAILABLE");

            privateResolution.set(false);
            var stage = FileParseDeliveryAdoptionFixture.restage(fixture.command, manifest, proof());
            assertThat(stage.state()).isEqualTo("STAGED");
            Long attempt = Long.valueOf(stage.attemptId());
            assertThat(fixture.command.run(Phase.IMPORT, manifest, proof(), attempt).state()).isEqualTo("IMPORTED");
            assertThat(fixture.command.run(Phase.VERIFY, manifest, proof(), attempt).state()).isEqualTo("VERIFIED");
            privateResolution.set(true);
            assertThat(fixture.command.run(Phase.CUTOVER, manifest, proof(), attempt).code()).isEqualTo("DINGTALK_LEGACY_TARGET_UNAVAILABLE");
            assertThat(fixture.jdbc.queryForObject("select credential_ciphertext is not null from message_channel_account where id=?",
                    Boolean.class, ACCOUNT_ID)).isTrue();
            assertThat(new CredentialAdoptionReadiness(database).status(DingTalkRobotCredentialCutover.BATCH,
                    DingTalkRobotCredentialCutover.STAGE, false)).isEqualTo(CredentialAdoptionReadiness.Status.UNVERIFIED);
        }
    }

    @Test
    void importsOnlyExactAuthorizedCiphertextAndLeavesQueuedAndHistoricalDeliveryRowsUnchanged() throws Exception {
        var database = new DriverManagerDataSource(DATABASE.getJdbcUrl(), DATABASE.getUsername(), DATABASE.getPassword());
        var flyway = Flyway.configure().dataSource(database).locations("classpath:db/migration").load();
        var endpoint = URI.create("https://robot-relay.example:8443/original/destination?site=two");
        try (var fixture = new DingTalkRobotAdoptionFixture(flyway, endpoint)) {
            var jdbc = fixture.jdbc;
            var readiness = new CredentialAdoptionReadiness(database);
            assertThat(ServiceLoader.load(CredentialAdoptionSource.Factory.class).stream().map(ServiceLoader.Provider::get)
                    .map(CredentialAdoptionSource.Factory::batchCode)).contains(DingTalkRobotCredentialCutover.BATCH);
            assertThat(readiness.status(DingTalkRobotCredentialCutover.BATCH, DingTalkRobotCredentialCutover.STAGE, false))
                    .isEqualTo(CredentialAdoptionReadiness.Status.VERIFIED_EMPTY);
            jdbc.update("""
                    insert into message_request(id,tenant_id,source_app_id,request_source,message_type,biz_type,biz_id,idempotency_key,
                        status,created_by_type,execution_reference,created_at,updated_at)
                    values(881,1,1,'SYSTEM','OPERATIONS','fixture','1','fixture','CREATED','SYSTEM','robot-fixture',now(),now())
                    """);
            jdbc.update("""
                    insert into message_delivery(id,tenant_id,request_id,channel,template_id,template_code,template_version,
                        recipient_type,recipient_id,body_snapshot,status,provider_code,provider_status,created_at,updated_at,channel_account_id)
                    values(882,1,881,'DINGTALK',884,'legacy-robot',1,'DINGTALK_GROUP','legacy-incident-room',
                        'queued','SENDING',null,null,now(),now(),?),
                        (883,1,881,'DINGTALK',884,'legacy-robot',1,'DINGTALK_GROUP','legacy-incident-room',
                        'sent','SENT','dingtalk-robot','0',now(),now(),?)
                    """, ACCOUNT_ID, ACCOUNT_ID);
            var command = fixture.command;
            var manifest = fixture.manifest();
            assertThat(manifest.authorizations()).hasSize(2)
                    .extracting(item -> item.binding().policy().target().identity()).containsOnly("https://robot-relay.example:8443");
            assertThat(command.run(Phase.PREFLIGHT, new Manifest(List.of()), null, null).code()).isEqualTo("MANIFEST_MISMATCH");
            assertThat(FileParseDeliveryAdoptionFixture.restage(command, manifest, proof()).code()).isEqualTo("SOURCE_NOT_QUIESCENT");
            jdbc.update("update message_delivery set status='PENDING' where id=882");
            List<Map<String, Object>> original = jdbc.queryForList("select * from message_delivery order by id");
            var stage = FileParseDeliveryAdoptionFixture.restage(command, manifest, proof());
            assertThat(stage.state()).isEqualTo("STAGED");
            Long attempt = Long.valueOf(stage.attemptId());
            String keys = Files.readString(fixture.oldKeyring);
            Files.writeString(fixture.oldKeyring, "{}");
            assertThat(command.run(Phase.IMPORT, manifest, proof(), attempt).code()).isEqualTo("DINGTALK_LEGACY_KEY_UNAVAILABLE");
            Files.writeString(fixture.oldKeyring, keys);
            jdbc.update("update message_channel_account set version_no=8 where id=?", ACCOUNT_ID);
            assertThat(command.run(Phase.IMPORT, manifest, proof(), attempt).code()).isEqualTo("MANIFEST_MISMATCH");
            jdbc.update("update message_channel_account set version_no=7 where id=?", ACCOUNT_ID);
            assertThat(command.run(Phase.IMPORT, manifest, proof(), attempt).state()).isEqualTo("IMPORTED");
            assertThat(command.run(Phase.IMPORT, manifest, proof(), attempt).reentry()).isTrue();
            assertThat(command.run(Phase.VERIFY, manifest, proof(), attempt).state()).isEqualTo("VERIFIED");
            assertThat(command.run(Phase.CUTOVER, manifest, proof(), attempt).state()).isEqualTo("CUTOVER");
            Files.delete(fixture.oldKeyring);
            assertThat(command.run(Phase.CUTOVER, manifest, proof(), attempt).reentry()).isTrue();
            assertThat(jdbc.queryForList("select * from message_delivery order by id")).isEqualTo(original);
            assertThat(jdbc.queryForMap("""
                    select public_endpoint,policy_revision,t.authentication_scheme token_scheme,
                        s.authentication_scheme signing_scheme,t.consumer_owner_scope,s.owner_scope
                    from notification_dingtalk_robot_credential r
                    join credential_binding t on t.id=r.token_binding_id join credential_binding s on s.id=r.signing_binding_id
                    where r.app_id=1 and r.tenant_id=1 and r.account_id=?
                    """, ACCOUNT_ID)).containsEntry("public_endpoint", endpoint.toString())
                    .containsEntry("token_scheme", "API_KEY").containsEntry("signing_scheme", "NATIVE_HMAC_SHA256");
            assertThat(jdbc.queryForObject("select credential_ciphertext from message_channel_account where id=?",
                    String.class, ACCOUNT_ID)).isNull();
            assertThat(readiness.status(DingTalkRobotCredentialCutover.BATCH, DingTalkRobotCredentialCutover.STAGE, false))
                    .isEqualTo(CredentialAdoptionReadiness.Status.CUTOVER);
            assertThat(jdbc.queryForObject("select count(*) from pg_constraint where contype='f'", Long.class)).isZero();
        }
    }
}
