package io.saasforge.workflow.core.graph;

import io.saasforge.common.json.JsonValues;

import java.util.Map;
import java.util.regex.Pattern;

public record CompiledWorkflowRelease(
        Map<String, Object> compiledPayload,
        String contentHash
) {

    private static final Pattern SHA_256 = Pattern.compile("^sha256:[0-9a-f]{64}$");

    public CompiledWorkflowRelease {
        compiledPayload = JsonValues.immutableJsonMap(compiledPayload, "compiledPayload");
        if (contentHash == null || !SHA_256.matcher(contentHash).matches()) {
            throw new IllegalArgumentException("contentHash must be a lowercase SHA-256 digest");
        }
    }
}
