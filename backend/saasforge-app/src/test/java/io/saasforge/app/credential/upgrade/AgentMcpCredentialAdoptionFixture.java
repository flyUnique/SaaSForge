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

final class AgentMcpCredentialAdoptionFixture {
    private AgentMcpCredentialAdoptionFixture() { }

    static <T> T withSource(List<AgentMcpLegacyGrants.Grant> deployed, List<AgentMcpLegacyGrants.Mapping> mapped,
            Function<String, String> environment, Function<CredentialAdoptionSource, T> test) {
        try {
            var inventory = Files.createTempFile("test-mcp-deployment-inventory-", ".json");
            var map = Files.createTempFile("test-mcp-mapping-", ".json");
            try {
                var json = new JsonMapper();
                Files.writeString(inventory, json.writeValueAsString(deployed));
                Files.writeString(map, json.writeValueAsString(mapped));
                var adapter = new AgentMcpCredentialAdoptionFactory().create(name -> switch (name) {
                    case AgentMcpCredentialAdoptionFactory.INVENTORY -> inventory.toString();
                    case AgentMcpCredentialAdoptionFactory.MATERIAL_MAP -> map.toString();
                    default -> environment.apply(name);
                });
                return test.apply(adapter);
            } finally {
                Files.deleteIfExists(inventory);
                Files.deleteIfExists(map);
            }
        } catch (IOException invalid) {
            throw new IllegalStateException(invalid);
        }
    }
}
