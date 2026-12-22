package io.saasforge.sandbox.e2b;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.sandbox.provider.SandboxContentDigests;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxWorkspacePath;
import io.saasforge.sandbox.provider.SandboxProviderViews.SandboxFileReadResult;
import io.saasforge.sandbox.provider.SandboxProviderViews.SandboxFileStat;
import process.ProcessOuterClass;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Random-access chunks use the official Process API instead of repeatedly transferring the whole file. */
final class E2bFileCommandClient {
    private static final int MAX_HELPER_RESPONSE_BYTES = 2 * 1024 * 1024;
    private static final ObjectMapper JSON = new tools.jackson.databind.json.JsonMapper();
    private static final String SCRIPT = script();
    private final E2bProcessConnectClient processes;

    E2bFileCommandClient(E2bProcessConnectClient processes) {
        this.processes = Objects.requireNonNull(processes, "processes must not be null");
    }

    SandboxFileStat stat(E2bConnectRpcTransport.Endpoint endpoint, SandboxWorkspacePath path, Instant deadline) {
        JsonNode result = run(endpoint, Map.of("action", "stat", "path", absolute(path)), deadline, false);
        return new SandboxFileStat(path, result.path("directory").asBoolean(), result.path("size").longValue(),
                result.path("digest").asText());
    }

    SandboxFileReadResult read(E2bConnectRpcTransport.Endpoint endpoint, SandboxWorkspacePath path,
                              long offset, int maximumBytes, Instant deadline) {
        JsonNode result = run(endpoint, Map.of("action", "read", "path", absolute(path),
                "offset", offset, "maximumBytes", maximumBytes), deadline, false);
        byte[] bytes = Base64.getDecoder().decode(result.path("data").asText());
        if (bytes.length > maximumBytes) {
            throw new E2bDataPlaneException("E2B file helper exceeded the requested chunk size", 0, "protocol_error", false);
        }
        return new SandboxFileReadResult(bytes, offset, result.path("eof").asBoolean(), SandboxContentDigests.sha256(bytes));
    }

    void write(E2bConnectRpcTransport.Endpoint endpoint, SandboxWorkspacePath path, byte[] bytes, long offset,
               boolean finalChunk, String wholeDigest, Instant deadline) {
        run(endpoint, Map.of("action", "write", "path", absolute(path), "offset", offset,
                "data", Base64.getEncoder().encodeToString(bytes), "final", finalChunk,
                "wholeDigest", wholeDigest == null ? "" : wholeDigest), deadline, true);
    }

    void mkdir(E2bConnectRpcTransport.Endpoint endpoint, SandboxWorkspacePath path, boolean createParents,
               Instant deadline) {
        run(endpoint, Map.of("action", "mkdir", "path", absolute(path), "createParents", createParents), deadline, true);
    }

    void move(E2bConnectRpcTransport.Endpoint endpoint, SandboxWorkspacePath source, SandboxWorkspacePath target,
              boolean replaceExisting, Instant deadline) {
        run(endpoint, Map.of("action", "move", "path", absolute(source), "target", absolute(target),
                "replaceExisting", replaceExisting), deadline, true);
    }

    void remove(E2bConnectRpcTransport.Endpoint endpoint, SandboxWorkspacePath path, boolean recursive,
                Instant deadline) {
        run(endpoint, Map.of("action", "remove", "path", absolute(path), "recursive", recursive), deadline, true);
    }

    private JsonNode run(E2bConnectRpcTransport.Endpoint endpoint, Map<String, Object> request,
                         Instant deadline, boolean mutating) {
        try {
            List<ProcessOuterClass.ProcessEvent> events = processes.run(
                    endpoint, "python3", List.of("-I", "-c", SCRIPT), JSON.writeValueAsBytes(request), deadline);
            return E2bHelperResultDecoder.decode(events, MAX_HELPER_RESPONSE_BYTES, mutating);
        } catch (JacksonException exception) {
            throw new E2bDataPlaneException("E2B file helper returned an invalid result", exception, mutating);
        }
    }

    private static String absolute(SandboxWorkspacePath path) {
        return E2bWorkspacePaths.absolute(path);
    }

    private static String script() {
        try (var input = E2bFileCommandClient.class.getResourceAsStream("/e2b/helpers/file_io.py")) {
            if (input == null) {
                throw new IllegalStateException("E2B bounded file helper is missing");
            }
            return new String(input.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException exception) {
            throw new IllegalStateException("E2B bounded file helper could not be loaded", exception);
        }
    }
}
