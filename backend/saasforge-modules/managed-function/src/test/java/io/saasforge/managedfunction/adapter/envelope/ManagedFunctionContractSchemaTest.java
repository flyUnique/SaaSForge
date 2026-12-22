package io.saasforge.managedfunction.adapter.envelope;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;
import com.networknt.schema.Schema;
import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.SpecificationVersion;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class ManagedFunctionContractSchemaTest {

    private final ObjectMapper objectMapper = new tools.jackson.databind.json.JsonMapper().rebuild().findAndAddModules().build();
    private final SchemaRegistry schemaRegistry = SchemaRegistry.withDefaultDialect(SpecificationVersion.DRAFT_2020_12);

    @Test
    void schemasForbidAdditionalProperties() throws Exception {
        JsonNode invocationSchema = readJson(
                "docs/foundation/cloud-function/contracts/managed-function/invocation-envelope-v1.schema.json");
        JsonNode resultSchema = readJson(
                "docs/foundation/cloud-function/contracts/managed-function/result-envelope-v1.schema.json");

        assertThat(invocationSchema.at("/additionalProperties").asBoolean()).isFalse();
        assertThat(invocationSchema.at("/properties/writeback/additionalProperties").asBoolean()).isFalse();
        assertThat(resultSchema.at("/additionalProperties").asBoolean()).isFalse();
        assertThat(resultSchema.at("/properties/error/additionalProperties").asBoolean()).isFalse();

        List<String> propertyNames = new ArrayList<>();
        invocationSchema.get("properties").propertyNames().iterator().forEachRemaining(propertyNames::add);
        assertThat(propertyNames).doesNotContain("siteCode", "site_code", "operationCode", "operation_code");
    }

    @Test
    void invocationSchemaAcceptsSharedExample() throws Exception {
        Schema schema = schemaRegistry.getSchema(Files.readString(repoRoot().resolve(
                "docs/foundation/cloud-function/contracts/managed-function/invocation-envelope-v1.schema.json")));
        JsonNode example = readJson(
                "docs/foundation/cloud-function/contracts/managed-function/examples/invocation-envelope-v1.json");

        assertThat(schema.validate(example)).isEmpty();
    }

    @Test
    void invocationSchemaRejectsTopLevelSiteCode() throws Exception {
        Schema schema = schemaRegistry.getSchema(Files.readString(repoRoot().resolve(
                "docs/foundation/cloud-function/contracts/managed-function/invocation-envelope-v1.schema.json")));
        ObjectNode invalid = (ObjectNode) readJson(
                "docs/foundation/cloud-function/contracts/managed-function/examples/invocation-envelope-v1.json");
        invalid.put("siteCode", "hk-cr");

        assertThat(schema.validate(invalid)).isNotEmpty();
        assertThat(schema.validate(invalid).toString()).containsIgnoringCase("siteCode");
    }

    @Test
    void resultSchemaAcceptsSharedExample() throws Exception {
        Schema schema = schemaRegistry.getSchema(Files.readString(repoRoot().resolve(
                "docs/foundation/cloud-function/contracts/managed-function/result-envelope-v1.schema.json")));
        JsonNode example = readJson(
                "docs/foundation/cloud-function/contracts/managed-function/examples/result-envelope-v1.json");

        assertThat(schema.validate(example)).isEmpty();
    }

    private JsonNode readJson(String relativePath) throws Exception {
        return objectMapper.readTree(Files.readString(repoRoot().resolve(relativePath)));
    }

    private static Path repoRoot() {
        Path cwd = Path.of("").toAbsolutePath();
        Path candidate = cwd;
        while (candidate != null) {
            if (Files.isRegularFile(candidate.resolve(
                    "docs/foundation/cloud-function/contracts/managed-function/invocation-envelope-v1.schema.json"))) {
                return candidate;
            }
            candidate = candidate.getParent();
        }
        throw new IllegalStateException("repository root not found from " + cwd);
    }
}
