package io.saasforge.sandbox.port;

import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.sandbox.application.CreateSandboxCommand;
import io.saasforge.sandbox.provider.SandboxContentDigests;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxWorkspacePath;
import io.saasforge.security.SecurityContext;
import tools.jackson.databind.ObjectMapper;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;

/** The original authenticated CREATE commits to the whole input manifest before any staging. */
public record SandboxInlineInputWitness(SecurityContext viewer, CreateSandboxCommand creation, List<Input> inputs,
        Duration timeout, Long creationOperationId, long fence, Instant deadline) {

    private static final ObjectMapper MAPPER = JsonContractSupport.strictMapper();

    public SandboxInlineInputWitness {
        Objects.requireNonNull(viewer);
        Objects.requireNonNull(creation);
        inputs = List.copyOf(inputs);
        Objects.requireNonNull(timeout);
        Objects.requireNonNull(deadline);
        if (creationOperationId == null || creationOperationId <= 0 || fence < 0 || !timeout.isPositive()) {
            throw new IllegalArgumentException("Invalid original Sandbox inline input witness");
        }
    }

    public static String digest(Long sessionId, List<Input> inputs, Duration timeout) {
        if (sessionId == null || sessionId <= 0 || inputs.isEmpty()
                || inputs.stream().map(Input::path).distinct().count() != inputs.size()) {
            throw new IllegalArgumentException("Sandbox inline input requires a session and unique paths");
        }
        return SandboxContentDigests.sha256(MAPPER.writeValueAsBytes(
                List.of("sandbox-inline-input-v1", sessionId, inputs, timeout.toString())));
    }

    public record Input(SandboxWorkspacePath path, String filename, String contentType, long size, String digest,
            String classification) {
        public Input {
            Objects.requireNonNull(path);
            if (filename == null || filename.isBlank() || contentType == null || contentType.isBlank()
                    || size <= 0 || digest == null || !digest.matches("sha256:[0-9a-f]{64}")
                    || classification == null || classification.isBlank()) {
                throw new IllegalArgumentException("Invalid Sandbox inline input manifest entry");
            }
        }
    }
}
