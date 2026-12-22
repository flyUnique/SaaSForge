package io.saasforge.fileparsing.core.region;

import io.saasforge.common.json.JsonValues;

import java.math.BigDecimal;
import java.util.Map;
import java.util.Set;

public record FileParseRegionPolicy(String detectorCode, Map<String, Object> options,
        EmptyResultPolicy emptyResultPolicy, OverlapPolicy overlapPolicy, int maximumRegions,
        long maximumTotalPixels, long maximumTotalBytes, long maximumSourceBytes, long maximumSourcePixels) {
    public static final int MAXIMUM_REGIONS_CEILING = 64;

    public FileParseRegionPolicy {
        if (detectorCode == null || !detectorCode.matches("[A-Za-z0-9][A-Za-z0-9._-]{0,127}")
                || emptyResultPolicy == null || overlapPolicy == null || maximumRegions < 1
                || maximumRegions > MAXIMUM_REGIONS_CEILING || maximumTotalPixels < 1 || maximumTotalBytes < 1
                || maximumSourceBytes < 1 || maximumSourcePixels < 1) {
            throw new IllegalArgumentException("region policy must declare bounded detector, budgets and conflict policies");
        }
        options = options == null ? Map.of() : JsonValues.immutableJsonMap(options, "region detector options");
    }

    public static FileParseRegionPolicy fromParameters(Object configured, int maximumRegions,
            long maximumPixels, long maximumBytes, long maximumSourcePixels) {
        if (!(configured instanceof Map<?, ?> values)) {
            throw new IllegalArgumentException("regions must be an object");
        }
        if (!Set.of("detectorCode", "options", "emptyResultPolicy", "overlapPolicy", "maximumRegions",
                "maximumTotalPixels", "maximumTotalBytes").containsAll(values.keySet())) {
            throw new IllegalArgumentException("unknown region policy parameter");
        }
        Object code = values.get("detectorCode");
        if (!(code instanceof String detectorCode)) {
            throw new IllegalArgumentException("region detectorCode must be supplied explicitly");
        }
        Object optionsValue = values.get("options");
        Map<String, Object> options = optionsValue == null ? Map.of()
                : optionsValue instanceof Map<?, ?> optionMap ? JsonValues.immutableJsonMap(optionMap, "region options")
                : invalidOptions();
        return new FileParseRegionPolicy(detectorCode, options,
                EmptyResultPolicy.valueOf(text(values.get("emptyResultPolicy"), "REJECT")),
                OverlapPolicy.valueOf(text(values.get("overlapPolicy"), "REJECT")),
                (int) limit(values.get("maximumRegions"), Math.min(MAXIMUM_REGIONS_CEILING, maximumRegions)),
                limit(values.get("maximumTotalPixels"), maximumPixels),
                limit(values.get("maximumTotalBytes"), maximumBytes), maximumBytes, maximumSourcePixels);
    }

    private static Map<String, Object> invalidOptions() {
        throw new IllegalArgumentException("region options must be an object");
    }

    private static String text(Object value, String fallback) {
        if (value == null) return fallback;
        if (!(value instanceof String text) || text.isBlank()) {
            throw new IllegalArgumentException("region policy must be a nonblank string");
        }
        return text;
    }

    private static long limit(Object value, long ceiling) {
        if (ceiling < 1) throw new IllegalArgumentException("region budget ceiling must be positive");
        if (value == null) return ceiling;
        if (!(value instanceof Number number)) throw new IllegalArgumentException("region budget must be an integer");
        try {
            long configured = new BigDecimal(number.toString()).longValueExact();
            if (configured < 1 || configured > ceiling) throw new IllegalArgumentException("region budget exceeds server policy");
            return configured;
        } catch (ArithmeticException exception) {
            throw new IllegalArgumentException("region budget must be a positive bounded integer", exception);
        }
    }

    public enum EmptyResultPolicy { REJECT, KEEP_PAGE }
    public enum OverlapPolicy { REJECT, ALLOW }
}
