package io.saasforge.sandbox.opensandbox;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.sandbox.sessionruntime.SandboxFunctionRuntimeCall;
import io.saasforge.sandbox.sessionruntime.SandboxFunctionRuntimeExchange;
import io.saasforge.sandbox.sessionruntime.SandboxFunctionRuntimeTransport;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class OpenSandboxRuntimeTransportTest {

    private static final String DIGEST = "sha256:" + "a".repeat(64);

    @Test
    void bindsRuntimeRequestToOpenSandboxInstanceStorageAndIdentity() throws Exception {
        RecordingTransport delegate = new RecordingTransport();
        OpenSandboxRuntimeTransport transport = new OpenSandboxRuntimeTransport(
                delegate,
                DIGEST,
                "runtime-secret-0123456789abcdef");

        transport.exchange(new SandboxFunctionRuntimeCall(
                "SANDBOX_CREATE",
                "{\"payload\":{\"ttlSeconds\":60}}".getBytes(StandardCharsets.UTF_8),
                Instant.parse("2026-09-12T12:00:00Z"),
                DIGEST,
                null));

        Map<String, Object> document = new tools.jackson.databind.json.JsonMapper().readValue(
                delegate.call.body(),
                new TypeReference<>() { });
        Map<String, Object> payload = new tools.jackson.databind.json.JsonMapper().convertValue(
                document.get("payload"),
                new TypeReference<>() { });
        assertThat(payload).containsEntry("workspaceBinding", DIGEST);
        assertThat(payload).containsEntry(
                "physicalSessionBinding",
                io.saasforge.sandbox.provider.SandboxContentDigests.sha256(
                        "runtime-secret-0123456789abcdef".getBytes(StandardCharsets.UTF_8)));
    }

    private static final class RecordingTransport implements SandboxFunctionRuntimeTransport {

        private SandboxFunctionRuntimeCall call;

        @Override
        public SandboxFunctionRuntimeExchange exchange(SandboxFunctionRuntimeCall call) {
            this.call = call;
            return new SandboxFunctionRuntimeExchange(
                    200,
                    "{}".getBytes(StandardCharsets.UTF_8),
                    URI.create("http://127.0.0.1:8080/operations"));
        }

        @Override
        public String endpointBindingDigest() {
            return DIGEST;
        }
    }
}
