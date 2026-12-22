package io.saasforge.sandbox.provider;

import io.saasforge.common.provider.SafeProviderMetadata;
import java.util.Map;
import java.util.LinkedHashMap;
import java.util.Collections;
import java.util.Objects;

public record SandboxProviderUsage(
        Map<String, Long> counters,
        Map<String, String> dimensions
) implements SandboxProviderResultPayload {

    public SandboxProviderUsage {
        Objects.requireNonNull(counters, "counters must not be null");
        Objects.requireNonNull(dimensions, "dimensions must not be null");
        var copied = new LinkedHashMap<String, Long>();
        counters.forEach((code, quantity) -> {
            if (code == null || !code.matches("[A-Za-z][A-Za-z0-9_.:-]{0,127}")) {
                throw new IllegalArgumentException("counter must have a bounded metric code");
            }
            if (quantity != null && quantity < 0) throw new IllegalArgumentException("counter must be non-negative or unknown");
            copied.put(code, quantity);
        });
        counters = Collections.unmodifiableMap(copied);
        dimensions = SafeProviderMetadata.validate(dimensions);
    }
}
