package io.saasforge.sandbox.sessionruntime;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.sandbox.core.runtime.SandboxOperationType;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxCreateProviderRequest;
import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.SpecificationVersion;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;

import static io.saasforge.sandbox.sessionruntime.SandboxFunctionRuntimeTestFixtures.PROFILE_DIGEST;
import static io.saasforge.sandbox.sessionruntime.SandboxFunctionRuntimeTestFixtures.TEMPLATE_DIGEST;
import static io.saasforge.sandbox.sessionruntime.SandboxFunctionRuntimeTestFixtures.context;
import static org.assertj.core.api.Assertions.assertThat;

class SandboxFunctionV1SchemaTest {

    @Test
    void generatedEnvelopeMatchesRepositorySchema() throws Exception {
        ObjectMapper mapper = new tools.jackson.databind.json.JsonMapper();
        var codec = new SandboxFunctionRuntimeCodec(mapper);
        JsonNode envelope = mapper.readTree(codec.encode(
                context(SandboxOperationType.SANDBOX_CREATE),
                new SandboxCreateProviderRequest(
                        7001L,
                        TEMPLATE_DIGEST,
                        PROFILE_DIGEST,
                        Duration.ofMinutes(30))).body());
        Path schemaPath = repoRoot().resolve(
                "docs/foundation/sandbox/contracts/v1/operation-envelope.schema.json");
        var registry = SchemaRegistry.withDefaultDialect(SpecificationVersion.DRAFT_2020_12);

        assertThat(registry.getSchema(mapper.readTree(schemaPath.toFile())).validate(envelope)).isEmpty();
    }

    @Test
    void resultSchemaAcceptsEncryptedSessionReplacementAndRejectsUnknownFields() throws Exception {
        ObjectMapper mapper = new tools.jackson.databind.json.JsonMapper();
        Path schemaPath = repoRoot().resolve(
                "docs/foundation/sandbox/contracts/v1/operation-result.schema.json");
        var registry = SchemaRegistry.withDefaultDialect(SpecificationVersion.DRAFT_2020_12);
        var schema = registry.getSchema(mapper.readTree(schemaPath.toFile()));
        var valid = (tools.jackson.databind.node.ObjectNode) mapper.readTree("""
                {"schemaVersion":"sandbox-function-v1","operationId":"9001",\
                "requestId":"sandbox-request-9001","status":"SUCCEEDED",\
                "result":{},"sessionUpdateDigest":"sha256:dddddddddddddddddddddddddddddddddddddddddddddddddddddddddddddddd",\
                "sessionUpdate":{"action":"REPLACE","format":"sandbox-function-v1-session",\
                "canonicalPayloadBase64":"e30=",\
                "digest":"sha256:dddddddddddddddddddddddddddddddddddddddddddddddddddddddddddddddd"}}
                """);

        assertThat(schema.validate(valid)).isEmpty();
        valid.put("credential", "must-never-be-accepted");
        assertThat(schema.validate(valid)).isNotEmpty();
    }

    private Path repoRoot() {
        Path candidate = Path.of("").toAbsolutePath();
        while (candidate != null) {
            if (Files.isRegularFile(candidate.resolve(
                    "docs/foundation/sandbox/contracts/v1/operation-envelope.schema.json"))) {
                return candidate;
            }
            candidate = candidate.getParent();
        }
        throw new IllegalStateException("repository root not found");
    }
}
