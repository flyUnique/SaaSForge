package io.saasforge.app.credential.upgrade;

import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.json.JsonMapper;

import javax.sql.DataSource;
import java.io.IOException;
import java.nio.file.Files;
import java.time.Instant;
import java.util.List;
import java.util.function.Function;

import static io.saasforge.app.credential.upgrade.CredentialConsumerAdoptionCommand.Manifest;
import static io.saasforge.app.credential.upgrade.CredentialConsumerAdoptionCommand.MaintenanceProof;
import static io.saasforge.app.credential.upgrade.CredentialConsumerAdoptionCommand.Phase;

final class ImChannelCredentialAdoptionFixture {
    private ImChannelCredentialAdoptionFixture() { }

    static MaintenanceProof proof() {
        return new MaintenanceProof("credential-adoption:im-http-fixture", Instant.now().plusSeconds(180));
    }

    static <T> T withSource(List<EnvironmentImSecretResolver.Grant> deployed, Function<String, String> environment,
            Function<CredentialAdoptionSource, T> test) {
        try {
            var file = Files.createTempFile("test-im-deployment-inventory-", ".json");
            try {
                Files.writeString(file, new JsonMapper().writeValueAsString(deployed));
                var adapter = new ImChannelCredentialAdoptionFactory().create(name ->
                        ImChannelCredentialAdoptionFactory.INVENTORY.equals(name) ? file.toString() : environment.apply(name));
                return test.apply(adapter);
            } finally {
                Files.deleteIfExists(file);
            }
        } catch (IOException invalid) {
            throw new IllegalStateException(invalid);
        }
    }
}
