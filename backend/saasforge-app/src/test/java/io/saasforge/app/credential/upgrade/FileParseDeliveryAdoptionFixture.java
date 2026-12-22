package io.saasforge.app.credential.upgrade;

import io.saasforge.common.id.MybatisPlusIdGenerator;
import org.flywaydb.core.Flyway;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.json.JsonMapper;

import javax.sql.DataSource;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Map;

import static io.saasforge.app.credential.upgrade.CredentialConsumerAdoptionCommand.Manifest;
import static io.saasforge.app.credential.upgrade.CredentialConsumerAdoptionCommand.MaintenanceProof;
import static io.saasforge.app.credential.upgrade.CredentialConsumerAdoptionCommand.Phase;

/** Test setup runs the real owner adoption against an isolated database and independent deployment inventory. */
public final class FileParseDeliveryAdoptionFixture {
    public static final String KEYRING_VERSION = "file-parse-fixture-v1";
    public static final String KEYRING_KEY = "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=";
    private static final String MATERIAL_VARIABLE = "FILE_PARSE_TEST_HMAC_BASE64";
    private static final JsonMapper JSON = new JsonMapper();

    private FileParseDeliveryAdoptionFixture() { }

    public static void migrateEmpty(Flyway flyway) {
        flyway.migrate();
    }

    public static void migrateLegacy(Flyway flyway, FileParseDeliveryAdoptionFactory.LegacySubscription subscription,
            byte[] signingKey) {
        migrateLegacy(flyway, subscription, signingKey, Map.of());
    }

    public static void migrateLegacy(Flyway flyway, FileParseDeliveryAdoptionFactory.LegacySubscription subscription,
            byte[] signingKey, Map<String, String> httpProviderEnvironment) {
        flyway.migrate();
        adopt(flyway.getConfiguration().getDataSource(), subscription, signingKey);
        HttpProviderAdoptionFixture.adopt(flyway.getConfiguration().getDataSource(), httpProviderEnvironment);
    }

    static CredentialConsumerAdoptionCommand.Report restage(CredentialConsumerAdoptionCommand command, Manifest manifest,
            MaintenanceProof proof) {
        var previous = command.run(Phase.PREFLIGHT, manifest, null, null);
        if (previous.attemptId() == null) throw new IllegalStateException("Expected a seeded credential adoption attempt");
        return command.run(Phase.RESTAGE, manifest, proof, Long.valueOf(previous.attemptId()));
    }

    static CredentialAdoptionSource source(Path inventory, Path mapping, byte[] signingKey) {
        return new FileParseDeliveryAdoptionFactory().create(name -> switch (name) {
            case FileParseDeliveryAdoptionFactory.INVENTORY -> inventory.toString();
            case FileParseDeliveryAdoptionFactory.MATERIAL_MAP -> mapping.toString();
            case MATERIAL_VARIABLE -> signingKey == null ? null : Base64.getEncoder().encodeToString(signingKey);
            default -> null;
        });
    }

    static CredentialConsumerAdoptionCommand command(DataSource source, CredentialAdoptionSource adapter) {
        return new CredentialConsumerAdoptionCommand(source, adapter, Map.of(KEYRING_VERSION, KEYRING_KEY),
                KEYRING_VERSION, Clock.systemUTC(), MybatisPlusIdGenerator::nextId);
    }

    static MaintenanceProof proof() {
        return new MaintenanceProof("credential-adoption:file-parse-fixture", Instant.now().plusSeconds(180));
    }

    private static void adopt(DataSource source, FileParseDeliveryAdoptionFactory.LegacySubscription subscription,
            byte[] signingKey) {
        Path inventory = null;
        Path mapping = null;
        try {
            inventory = Files.createTempFile("file-parse-test-legacy-", ".json");
            mapping = Files.createTempFile("file-parse-test-reference-", ".json");
            Files.writeString(inventory, JSON.writeValueAsString(List.of(subscription)));
            Files.writeString(mapping, JSON.writeValueAsString(Map.of(subscription.credentialReference(), MATERIAL_VARIABLE)));
            var adapter = source(inventory, mapping, signingKey);
            var manifest = new Manifest(adapter.inventory(new JdbcTemplate(source)).stream()
                    .map(CredentialAdoptionSource.InventoryItem::authorization).toList());
            var command = command(source, adapter);
            var stage = restage(command, manifest, proof());
            require(stage, "STAGED");
            Long attempt = Long.valueOf(stage.attemptId());
            require(command.run(Phase.IMPORT, manifest, proof(), attempt), "IMPORTED");
            require(command.run(Phase.VERIFY, manifest, proof(), attempt), "VERIFIED");
            require(command.run(Phase.CUTOVER, manifest, proof(), attempt), "CUTOVER");
        } catch (java.io.IOException invalid) {
            throw new IllegalStateException(invalid);
        } finally {
            try {
                if (inventory != null) Files.deleteIfExists(inventory);
                if (mapping != null) Files.deleteIfExists(mapping);
            } catch (java.io.IOException invalid) {
                throw new IllegalStateException(invalid);
            }
        }
    }

    private static void require(CredentialConsumerAdoptionCommand.Report report, String state) {
        if (!state.equals(report.state())) throw new IllegalStateException("Test fixture adoption rejected: " + report.code());
    }
}
