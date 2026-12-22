package io.saasforge.usage;

import io.saasforge.common.json.JsonValues;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import io.saasforge.common.provider.SafeProviderMetadata;

final class UsageContracts {
    private UsageContracts() { }
    static Long positive(Long value, String name) {
        if (value == null || value <= 0) throw new IllegalArgumentException(name + " must be positive");
        return value;
    }
    static String text(String value, String name) {
        if (value == null || value.isBlank()) throw new IllegalArgumentException(name + " must not be blank");
        return JsonValues.requireValidUtf16(value, name);
    }
    static String safeCode(String value) {
        if (value != null && !value.matches("[A-Za-z][A-Za-z0-9_.:-]{0,127}")) {
            throw new IllegalArgumentException("safeCode must be a bounded code, never error text");
        }
        return value;
    }
    static List<UsageMeasurement> measurements(List<UsageMeasurement> measurements) {
        var result = List.copyOf(Objects.requireNonNull(measurements, "measurements"));
        var keys = new HashSet<String>();
        for (var measurement : result) {
            if (!keys.add(measurement.metricCode())) throw new IllegalArgumentException("duplicate metric code");
        }
        return result;
    }
    static Map<String, String> dimensions(Map<String, String> dimensions) {
        return SafeProviderMetadata.validate(dimensions);
    }
}
