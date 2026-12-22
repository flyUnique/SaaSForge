package io.saasforge.sandbox.e2b;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.sandbox.provider.SandboxContentDigests;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/** Loads only the build-packaged, hash-pinned trusted launcher; never reads a deployment working directory. */
final class E2bGuardBundle {
    private static final Set<String> FILES = Set.of("bootstrap.py", "process_runner.py", "process_control.py",
            "process_state.py", "runtime_guard.py", "saasforge_sandbox_runtime/__init__.py",
            "saasforge_sandbox_runtime/launcher.py", "saasforge_sandbox_runtime/cpu.py",
            "saasforge_sandbox_runtime/security.py", "saasforge_sandbox_runtime/output.py");
    private static final ObjectMapper JSON = new tools.jackson.databind.json.JsonMapper();
    private final String bootstrap;
    private final Map<String, String> files;

    private E2bGuardBundle(String bootstrap, Map<String, String> files) {
        this.bootstrap = bootstrap;
        this.files = Map.copyOf(files);
    }

    static E2bGuardBundle load() {
        var encoded = new LinkedHashMap<String, String>();
        String bootstrap = null;
        for (String line : new String(resource("manifest.sha256"), StandardCharsets.US_ASCII).lines().toList()) {
            if (line.isBlank()) { continue; }
            String[] fields = line.split("  ", 2);
            if (fields.length != 2 || !FILES.contains(fields[1]) || encoded.containsKey(fields[1])) {
                throw new IllegalStateException("E2B trusted helper manifest is invalid");
            }
            byte[] bytes = resource(fields[1]);
            if (!SandboxContentDigests.sha256(bytes).equals("sha256:" + fields[0])) {
                throw new IllegalStateException("E2B trusted helper resource digest changed");
            }
            encoded.put(fields[1], Base64.getEncoder().encodeToString(bytes));
            if (fields[1].equals("bootstrap.py")) { bootstrap = new String(bytes, StandardCharsets.UTF_8); }
        }
        if (!encoded.keySet().equals(FILES)) {
            throw new IllegalStateException("E2B trusted helper bundle is incomplete");
        }
        encoded.remove("bootstrap.py");
        return new E2bGuardBundle(bootstrap, encoded);
    }

    String bootstrap() { return bootstrap; }

    byte[] command(String action, Map<String, Object> request) {
        try {
            return (JSON.writeValueAsString(Map.of("action", action, "files", files, "request", request)) + "\n")
                    .getBytes(StandardCharsets.UTF_8);
        } catch (JacksonException exception) {
            throw new IllegalArgumentException("E2B trusted helper request could not be encoded", exception);
        }
    }

    private static byte[] resource(String name) {
        try (var input = E2bGuardBundle.class.getResourceAsStream("/e2b/helpers/" + name)) {
            if (input == null) { throw new IllegalStateException("E2B trusted helper bundle is not packaged"); }
            return input.readAllBytes();
        } catch (IOException exception) {
            throw new IllegalStateException("E2B trusted helper bundle could not be loaded", exception);
        }
    }
}
