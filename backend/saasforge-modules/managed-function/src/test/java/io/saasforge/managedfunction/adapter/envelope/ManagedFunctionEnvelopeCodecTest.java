package io.saasforge.managedfunction.adapter.envelope;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.managedfunction.application.ManagedFunctionInvokeResult;
import io.saasforge.managedfunction.domain.ExecutionStatus;
import io.saasforge.managedfunction.domain.InvocationMode;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ManagedFunctionEnvelopeCodecTest {

    private final ObjectMapper objectMapper = new tools.jackson.databind.json.JsonMapper().rebuild().findAndAddModules().build();
    private final ManagedFunctionEnvelopeCodec codec = new ManagedFunctionEnvelopeCodec(objectMapper);

    @Test
    void encodesInvocationMatchingSharedExample() throws Exception {
        JsonNode expected = readJson("docs/foundation/cloud-function/contracts/managed-function/examples/invocation-envelope-v1.json");
        Map<String, Object> actual = codec.encodeInvocation(
                "demo.echo",
                "inv-00000000000001",
                InvocationMode.SYNC,
                "9007199254740993",
                "1",
                "1",
                "trace-0001",
                Instant.parse("2026-07-24T15:00:00Z"),
                Instant.parse("2026-07-24T15:02:00Z"),
                Map.of("message", "hello"),
                null
        );

        assertThat((JsonNode) objectMapper.valueToTree(actual)).isEqualTo(expected);
    }

    @Test
    void decodesCompletedResultMatchingSharedExample() throws Exception {
        byte[] body = Files.readAllBytes(repoRoot().resolve(
                "docs/foundation/cloud-function/contracts/managed-function/examples/result-envelope-v1.json"));
        ManagedFunctionInvokeResult result = codec.decodeResult(body);

        assertThat(result.executionStatus()).isEqualTo(ExecutionStatus.COMPLETED);
        assertThat(result.output()).containsEntry("message", "hello");
        assertThat(result.runtimeRequestId()).isEqualTo("runtime-0001");
    }

    @Test
    void decodesCompletedResultWhenOutputContainsNullValues() {
        byte[] body = """
                {
                  "schemaVersion":"v1",
                  "functionCode":"external.site-operation",
                  "invocationCode":"probe-000000000002",
                  "executionStatus":"COMPLETED",
                  "runtimeRequestId":"runtime-1",
                  "output":{
                    "outcome":"PERMANENT_FAILURE",
                    "summary":"credential binding is required",
                    "site_code":"mock",
                    "operation_code":"account.verify",
                    "operation_version":"v1",
                    "schema_version":null,
                    "data":{},
                    "artifacts":[],
                    "warnings":[],
                    "checkpoint":null,
                    "message":"credential binding is required"
                  },
                  "error":null
                }
                """.getBytes();

        ManagedFunctionInvokeResult result = codec.decodeResult(body);

        assertThat(result.executionStatus()).isEqualTo(ExecutionStatus.COMPLETED);
        assertThat(result.output())
                .containsEntry("outcome", "PERMANENT_FAILURE")
                .containsEntry("checkpoint", null)
                .containsEntry("schema_version", null);
    }

    @Test
    void rejectsAsyncWithoutWriteback() {
        assertThatThrownBy(() -> codec.encodeInvocation(
                "demo.echo",
                "inv-00000000000001",
                InvocationMode.ASYNC,
                "1",
                null,
                null,
                null,
                Instant.parse("2026-07-24T15:00:00Z"),
                Instant.parse("2026-07-24T15:02:00Z"),
                Map.of(),
                null
        )).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("writeback");
    }

    @Test
    void encodesFailedResult() {
        Map<String, Object> envelope = codec.encodeResult(
                "demo.echo",
                "inv-00000000000001",
                ManagedFunctionInvokeResult.failed(
                        new ManagedFunctionInvokeResult.ManagedFunctionError("INPUT_INVALID", "bad", false),
                        "runtime-1"
                )
        );

        assertThat(envelope)
                .containsEntry("executionStatus", "FAILED")
                .containsEntry("runtimeRequestId", "runtime-1");
        assertThat(envelope.get("error")).isInstanceOf(Map.class);
    }

    private JsonNode readJson(String relativePath) throws Exception {
        return objectMapper.readTree(Files.readString(repoRoot().resolve(relativePath)));
    }

    private static Path repoRoot() {
        Path cwd = Path.of("").toAbsolutePath();
        Path candidate = cwd;
        while (candidate != null) {
            if (Files.isRegularFile(candidate.resolve("docs/foundation/cloud-function/contracts/managed-function/invocation-envelope-v1.schema.json"))) {
                return candidate;
            }
            candidate = candidate.getParent();
        }
        throw new IllegalStateException("repository root not found from " + cwd);
    }
}
