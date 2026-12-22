package io.saasforge.agent.core.definition;

import io.saasforge.agent.core.support.AgentContracts;
import java.math.BigDecimal;
import java.util.Collections;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

/** One bounded scalar and exact-number contract for drafts and immutable releases. */
public final class AgentModelParameterOverrides {
    private static final int MAX_ENTRIES = 16;
    private AgentModelParameterOverrides() { }
    public static Map<String, Object> copy(Map<String, Object> values) {
        Objects.requireNonNull(values, "modelParameterOverrides must not be null");
        if (values.size() > MAX_ENTRIES) throw new IllegalArgumentException("modelParameterOverrides must contain at most 16 entries");
        var sorted = new TreeMap<String, Object>();
        values.forEach((key, value) -> {
            String requiredKey = AgentContracts.requireNonBlank(key, "modelParameterOverride key");
            if (value == null || !(value instanceof String || value instanceof Number || value instanceof Boolean))
                throw new IllegalArgumentException("modelParameterOverrides values must be scalar");
            Object canonical = value instanceof Number ? new BigDecimal(value.toString()).stripTrailingZeros() : value;
            if (sorted.putIfAbsent(requiredKey, canonical) != null) throw new IllegalArgumentException("Duplicate model parameter key");
        });
        return Collections.unmodifiableMap(sorted);
    }
}
