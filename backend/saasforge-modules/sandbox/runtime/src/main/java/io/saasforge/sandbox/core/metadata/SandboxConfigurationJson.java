package io.saasforge.sandbox.core.metadata;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.common.json.JsonContractSupport;
import java.nio.charset.StandardCharsets;

/** Exact bounded configuration JSON shared by native validation, persistence and installation. */
public final class SandboxConfigurationJson {
    private static final ObjectMapper JSON = JsonContractSupport.strictMapper();
    private static final int MAX_BYTES = 64 * 1024;
    private SandboxConfigurationJson() { }
    public static boolean equivalent(String left, String right) {
        try { return canonicalize(left).equals(canonicalize(right)); }
        catch (IllegalArgumentException exception) { return false; }
    }
    public static String canonicalize(String value) {
        if (value == null || value.getBytes(StandardCharsets.UTF_8).length > MAX_BYTES) throw invalid();
        try {
            var parsed = JSON.readTree(value);
            if (parsed == null || !parsed.isObject()) throw invalid();
            String canonical = JsonContractSupport.canonicalJson(parsed);
            if (canonical.getBytes(StandardCharsets.UTF_8).length > MAX_BYTES) throw invalid();
            return canonical;
        } catch (tools.jackson.core.JacksonException exception) { throw invalid(); }
    }
    private static IllegalArgumentException invalid() { return new IllegalArgumentException("Sandbox configuration must be a bounded JSON object"); }
}
