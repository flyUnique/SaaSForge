package io.saasforge.app.credential.upgrade;

import io.saasforge.app.credential.dingtalk.DingTalkRobotCredentialSlots;
import io.saasforge.notification.adapter.channel.dingtalk.DingTalkRobotTarget;
import io.saasforge.notification.adapter.crypto.AesGcmMessageChannelCredentialCipher;
import io.saasforge.notification.port.DingTalkRobotCredential;
import io.saasforge.notification.port.DingTalkRobotCredentialCodec;
import org.flywaydb.core.Flyway;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.json.JsonMapper;

import java.net.InetAddress;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static io.saasforge.app.credential.upgrade.CredentialConsumerAdoptionCommand.Manifest;
import static io.saasforge.app.credential.upgrade.CredentialConsumerAdoptionCommand.Phase;
import static io.saasforge.app.credential.upgrade.FileParseDeliveryAdoptionFixture.proof;

public final class DingTalkRobotAdoptionFixture implements AutoCloseable {
    public static final Long ACCOUNT_ID = 82001L;
    public static final String GROUP = "legacy-incident-room";
    public static final String TOKEN = "synthetic+robot/token";
    public static final String SIGNING = "SEC-synthetic-签名";
    private static final String OLD_KEY_ID = "old-robot-v7";
    private static final String OLD_KEY = "AQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQE=";

    final JdbcTemplate jdbc;
    final Path grantFile;
    final Path oldKeyring;
    final DingTalkRobotCredentialAdoptionFactory.Grant grant;
    final CredentialAdoptionSource adapter;
    final CredentialConsumerAdoptionCommand command;

    DingTalkRobotAdoptionFixture(Flyway flyway, URI endpoint) throws Exception {
        this(flyway, endpoint, (host, timeout) -> List.of(InetAddress.getByAddress(new byte[]{8, 8, 8, 8})));
    }

    DingTalkRobotAdoptionFixture(Flyway flyway, URI endpoint, DingTalkRobotTarget.DnsLookup dns) throws Exception {
        flyway.migrate();
        var database = flyway.getConfiguration().getDataSource();
        jdbc = new JdbcTemplate(database);
        var ciphertext = new AesGcmMessageChannelCredentialCipher(OLD_KEY_ID, OLD_KEY, Map.of())
                .encrypt(DingTalkRobotCredentialCodec.serialize(new DingTalkRobotCredential(URI.create(endpoint
                        + (endpoint.getRawQuery() == null ? "?" : "&") + "access_token=synthetic%2Brobot%2Ftoken"), SIGNING)));
        jdbc.update("""
                insert into message_channel_account(id,app_id,tenant_id,channel,provider_code,account_name,
                    priority,status,config_payload,credential_ciphertext,credential_key_version,created_at,updated_at,version_no)
                values(?,1,1,'DINGTALK',?,'Legacy incident room',0,'ENABLED',
                    '{"atAll":true}'::jsonb,?,?,now(),now(),7)
                """, ACCOUNT_ID, GROUP, ciphertext.ciphertext(), ciphertext.keyVersion());
        grant = new DingTalkRobotCredentialAdoptionFactory.Grant(1L, 1L, ACCOUNT_ID, 7, OLD_KEY_ID,
                DingTalkRobotCredentialSlots.digest(ciphertext.ciphertext()), endpoint.toString(), true);
        grantFile = Files.createTempFile("dingtalk-legacy-grant-", ".json");
        oldKeyring = Files.createTempFile("dingtalk-old-keyring-", ".json");
        writeGrant(grant);
        Files.writeString(oldKeyring, new JsonMapper().writeValueAsString(Map.of(OLD_KEY_ID, OLD_KEY)));
        adapter = new DingTalkRobotCredentialAdoptionFactory(dns).create(Map.of(
                DingTalkRobotCredentialAdoptionFactory.GRANTS, grantFile.toString(),
                DingTalkRobotCredentialAdoptionFactory.KEYRING, oldKeyring.toString())::get);
        command = FileParseDeliveryAdoptionFixture.command(database, adapter);
    }

    void writeGrant(DingTalkRobotCredentialAdoptionFactory.Grant next) throws Exception {
        Files.writeString(grantFile, new JsonMapper().writeValueAsString(List.of(next)));
    }

    Manifest manifest() {
        return new Manifest(adapter.inventory(jdbc).stream().map(CredentialAdoptionSource.InventoryItem::authorization).toList());
    }

    public static void migrateLegacy(Flyway flyway, URI endpoint, java.util.function.Consumer<JdbcTemplate> beforeStage) {
        try (var fixture = new DingTalkRobotAdoptionFixture(flyway, endpoint)) {
            beforeStage.accept(fixture.jdbc);
            var manifest = fixture.manifest();
            var stage = FileParseDeliveryAdoptionFixture.restage(fixture.command, manifest, proof());
            require(stage, "STAGED");
            var attempt = Long.valueOf(stage.attemptId());
            require(fixture.command.run(Phase.IMPORT, manifest, proof(), attempt), "IMPORTED");
            require(fixture.command.run(Phase.VERIFY, manifest, proof(), attempt), "VERIFIED");
            require(fixture.command.run(Phase.CUTOVER, manifest, proof(), attempt), "CUTOVER");
        } catch (Exception failure) {
            throw new IllegalStateException("DINGTALK_TEST_MIGRATION_FAILED", failure);
        }
    }

    private static void require(CredentialConsumerAdoptionCommand.Report report, String state) {
        if (!state.equals(report.state())) throw new IllegalStateException("DINGTALK_TEST_MIGRATION_" + report.code());
    }

    @Override
    public void close() throws Exception {
        Files.deleteIfExists(oldKeyring);
        Files.deleteIfExists(grantFile);
    }
}
