package io.saasforge.sandbox.contract;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import com.networknt.schema.Schema;
import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.SpecificationVersion;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class SandboxFunctionV1SchemaTest {

    private final ObjectMapper objectMapper = new tools.jackson.databind.json.JsonMapper();
    private final SchemaRegistry schemaRegistry = SchemaRegistry.withDefaultDialect(SpecificationVersion.DRAFT_2020_12);

    @Test
    void resultSchemaAllowsRuntimeListArraysButRejectsScalarEntries() throws Exception {
        Schema resultSchema = schemaRegistry.getSchema(readJson(contractsDirectory()
                .resolve("operation-result.schema.json")).path("properties").path("result"));
        assertThat(resultSchema.validate(objectMapper.readTree("[]"))).isEmpty();
        assertThat(resultSchema.validate(objectMapper.readTree(
                "[{\"path\":\"work/a.txt\",\"directory\":false,\"sizeBytes\":1}]"))).isEmpty();
        assertThat(resultSchema.validate(objectMapper.readTree("{\"status\":\"RUNNING\"}"))).isEmpty();
        assertThat(resultSchema.validate(objectMapper.readTree("[1]"))).isNotEmpty();
        assertThat(resultSchema.validate(objectMapper.readTree("null"))).isNotEmpty();
    }

    @Test
    void rejectsUnknownTopLevelFieldsAndAcceptsStringIds() throws Exception {
        Path contracts = contractsDirectory();
        Schema schema = schemaRegistry.getSchema(readJson(contracts.resolve("operation-envelope.schema.json")));

        JsonNode valid = readJson(contracts.resolve("examples/process-start.json"));
        assertThat(valid.get("sandboxId").isTextual()).isTrue();
        assertThat(valid.get("tenantId").isTextual()).isTrue();
        assertThat(valid.get("sourceAppId").isTextual()).isTrue();
        assertThat(valid.get("fencingToken").isTextual()).isTrue();
        assertThat(valid.has("traceparent")).isFalse();
        assertThat(schema.validate(valid)).isEmpty();

        assertThat(schema.validate(readJson(contracts.resolve("invalid/operation-envelope-extra-property.json"))))
                .isNotEmpty()
                .asString()
                .contains("traceparent");
    }

    @Test
    void operationEnumContainsTheCompleteBaseline() throws Exception {
        Path contracts = contractsDirectory();
        Schema schema = schemaRegistry.getSchema(readJson(contracts.resolve("operation-envelope.schema.json")));
        Set<String> operationCodes = Set.of(
                "SANDBOX_CREATE",
                "SANDBOX_INSPECT",
                "SANDBOX_CONNECT",
                "SANDBOX_RENEW",
                "SANDBOX_PAUSE",
                "SANDBOX_RESUME",
                "SANDBOX_KILL",
                "SANDBOX_LIST",
                "PROCESS_START",
                "PROCESS_INSPECT",
                "PROCESS_ATTACH",
                "PROCESS_INPUT",
                "PROCESS_CLOSE_INPUT",
                "PROCESS_SIGNAL",
                "PROCESS_RESIZE",
                "PROCESS_WAIT",
                "PROCESS_LIST",
                "PROCESS_KILL",
                "FILE_STAT",
                "FILE_READ",
                "FILE_WRITE",
                "FILE_LIST",
                "FILE_MKDIR",
                "FILE_MOVE",
                "FILE_REMOVE",
                "FILE_WATCH",
                "PORT_EXPOSE",
                "PORT_RESOLVE",
                "PORT_REQUEST",
                "PORT_REVOKE",
                "SNAPSHOT_CREATE",
                "SNAPSHOT_RESTORE",
                "USAGE_READ"
        );

        for (String operationCode : operationCodes) {
            JsonNode envelope = processStartEnvelopeWithOperation(operationCode);
            assertThat(schema.validate(envelope)).as(operationCode).isEmpty();
        }
    }

    private Path contractsDirectory() {
        return repoRoot().resolve("docs/foundation/sandbox/contracts/v1");
    }

    private Path repoRoot() {
        Path candidate = Path.of("").toAbsolutePath();
        while (candidate != null) {
            if (Files.isRegularFile(candidate.resolve("docs/foundation/sandbox/contracts/v1/operation-envelope.schema.json"))) {
                return candidate;
            }
            candidate = candidate.getParent();
        }
        throw new IllegalStateException("repository root not found");
    }

    private JsonNode processStartEnvelopeWithOperation(String operationCode) throws IOException {
        return ((tools.jackson.databind.node.ObjectNode) readJson(
                contractsDirectory().resolve("examples/process-start.json")))
                .put("operation", operationCode);
    }

    private JsonNode readJson(Path path) throws IOException {
        return objectMapper.readTree(path.toFile());
    }
}
