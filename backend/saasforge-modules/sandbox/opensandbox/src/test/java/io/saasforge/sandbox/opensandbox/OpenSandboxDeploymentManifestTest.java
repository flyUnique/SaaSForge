package io.saasforge.sandbox.opensandbox;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.sandbox.opensandbox.protocol.OpenSandboxProtocolManifest;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

class OpenSandboxDeploymentManifestTest {

    private static final String SHA256 = "^sha256:[0-9a-f]{64}$";

    @Test
    void protocolManifestUsesTheProviderBindingProtocolVersion() {
        assertThat(OpenSandboxProtocolManifest.current().providerProtocolVersion())
                .isEqualTo(OpenSandboxProviderBindingCodec.PROTOCOL_VERSION);
    }

    @Test
    void deploymentPinsReviewedImagesAndLimitsDockerSocketToServer() throws Exception {
        Path root = repositoryRoot();
        JsonNode lock = new tools.jackson.databind.json.JsonMapper().readTree(
                Files.readString(root.resolve("deploy/opensandbox/image-lock.json")));

        assertThat(lock.path("pythonBase").asText()).matches(SHA256);
        assertThat(lock.path("server").asText()).matches(SHA256);
        assertThat(lock.path("execd").asText()).matches(SHA256);
        assertThat(lock.path("egress").asText()).matches(SHA256);
        assertThat(lock.has("sessionRuntime")).isFalse();
        assertThat(lock.has("sessionRuntimeImage")).isFalse();

        String dockerfile = Files.readString(root.resolve("deploy/opensandbox/server.Dockerfile"));
        assertThat(dockerfile).contains("python:3.12-slim@" + lock.path("pythonBase").asText());
        assertThat(dockerfile).contains("opensandbox-server==0.2.2");

        String config = Files.readString(root.resolve("deploy/opensandbox/server.toml"));
        assertThat(config).contains("max_sandbox_timeout_seconds = 86400");
        assertThat(config).contains(lock.path("execdImage").asText());
        assertThat(config).contains(lock.path("egressImage").asText());

        String compose = Files.readString(root.resolve("deploy/opensandbox/compose.yaml"));
        assertThat(compose).containsOnlyOnce("/var/run/docker.sock:/var/run/docker.sock");
        assertThat(compose).doesNotContain("privileged: true");
        assertThat(compose).contains("127.0.0.1:${OPEN_SANDBOX_PORT:-18088}:8080");
        assertThat(compose).contains("OPENSANDBOX_SERVER_API_KEY: ${OPEN_SANDBOX_API_KEY:-}");
        assertThat(compose).contains("OPENSANDBOX_INSECURE_SERVER: ${OPENSANDBOX_INSECURE_SERVER:-YES}");
        assertThat(compose).doesNotContain("local-gate-key");

        String readme = Files.readString(root.resolve("deploy/opensandbox/README.md"));
        assertThat(readme).contains("docker image inspect --format '{{.Id}}' saasforge/sandbox-runtime:session-v1");
        assertThat(readme).contains("OPEN_SANDBOX_RUNTIME_IMAGE_DIGEST=\"$SAASFORGE_RUNTIME_IMAGE_DIGEST\"");
    }

    private static Path repositoryRoot() {
        Path candidate = Path.of("").toAbsolutePath();
        while (candidate != null && !Files.isRegularFile(candidate.resolve("backend/pom.xml"))) {
            candidate = candidate.getParent();
        }
        if (candidate == null) {
            throw new IllegalStateException("repository root not found");
        }
        return candidate;
    }
}
