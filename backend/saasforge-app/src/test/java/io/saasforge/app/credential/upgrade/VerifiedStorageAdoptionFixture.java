package io.saasforge.app.credential.upgrade;

import org.flywaydb.core.Flyway;

import javax.sql.DataSource;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static io.saasforge.app.credential.upgrade.CredentialConsumerAdoptionCommand.Manifest;
import static io.saasforge.app.credential.upgrade.CredentialConsumerAdoptionCommand.Phase;
import static io.saasforge.app.credential.upgrade.FileParseDeliveryAdoptionFixture.command;
import static io.saasforge.app.credential.upgrade.FileParseDeliveryAdoptionFixture.proof;

/** Runs the owning offline command over populated storage inventory before app composition. */
public final class VerifiedStorageAdoptionFixture {
    private VerifiedStorageAdoptionFixture() { }

    public static void migrateBaseline(DataSource source) {
        Flyway.configure().dataSource(source).load().migrate();
    }

    public static Long verify(DataSource source, Path inventoryFile, String inventory, String accessKey, String secretKey)
            throws java.io.IOException {
        Files.writeString(inventoryFile, inventory);
        var environment = Map.of(StorageCredentialAdoptionFactory.INVENTORY, inventoryFile.toString(),
                "TEST_LEGACY_STORAGE_ACCESS_KEY", accessKey, "TEST_LEGACY_STORAGE_SECRET_KEY", secretKey);
        var command = command(source, new StorageCredentialAdoptionFactory().create(environment::get));
        var preflight = command.run(Phase.PREFLIGHT, new Manifest(List.of()), null, null);
        if (!"MANIFEST_MISMATCH".equals(preflight.code()) || preflight.inventory().isEmpty())
            throw new IllegalStateException("Expected authorized storage inventory, got " + preflight.code());
        var manifest = new Manifest(preflight.inventory().stream().map(CredentialAdoptionSource.InventoryItem::authorization).toList());
        var staged = FileParseDeliveryAdoptionFixture.restage(command, manifest, proof());
        require(staged, "STAGED");
        var attempt = Long.valueOf(staged.attemptId());
        require(command.run(Phase.IMPORT, manifest, proof(), attempt), "IMPORTED");
        require(command.run(Phase.VERIFY, manifest, proof(), attempt), "VERIFIED");
        return attempt;
    }

    private static void require(CredentialConsumerAdoptionCommand.Report report, String state) {
        if (!state.equals(report.state())) throw new IllegalStateException("Fixture storage adoption failed: " + report.code());
    }
}
