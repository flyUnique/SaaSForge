package io.saasforge.bi.domain.chart;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

public record BiChartStyle(
        boolean legend,
        boolean tooltip,
        boolean labels,
        List<String> colors,
        Integer decimalScale,
        String presentation,
        String description,
        String sourceLabel,
        String labelColumn,
        String valueColumn,
        Integer columns,
        String unit,
        Map<String, String> unitByLabel,
        Map<String, String> hintByLabel,
        Map<String, String> hintByCategory
) {

    private static final int MAX_COLORS = 12;
    private static final int MAX_PRESENTATION_COLUMNS = 6;
    private static final int MAX_STYLE_MAP_SIZE = 100;
    private static final Set<String> PRESENTATIONS = Set.of("metric-card-grid", "funnel-steps");

    public BiChartStyle(
            boolean legend,
            boolean tooltip,
            boolean labels,
            List<String> colors,
            Integer decimalScale
    ) {
        this(legend, tooltip, labels, colors, decimalScale,
                null, null, null, null, null, null, null,
                null, null, null);
    }

    public BiChartStyle {
        colors = List.copyOf(Objects.requireNonNull(colors, "colors"));
        if (colors.size() > MAX_COLORS || colors.stream().anyMatch(value ->
                value == null || !value.matches("^#[0-9A-F]{6}$"))
                || new HashSet<>(colors).size() != colors.size()) {
            throw new IllegalArgumentException("colors must be unique #RRGGBB values");
        }
        if (decimalScale != null && (decimalScale < 0 || decimalScale > 8)) {
            throw new IllegalArgumentException("decimalScale must be between 0 and 8");
        }
        presentation = cleanOptionalText(presentation, "presentation", 64);
        if (presentation != null && !PRESENTATIONS.contains(presentation)) {
            throw new IllegalArgumentException("presentation is unsupported");
        }
        description = cleanOptionalText(description, "description", 500);
        sourceLabel = cleanOptionalText(sourceLabel, "sourceLabel", 500);
        labelColumn = cleanOptionalText(labelColumn, "labelColumn", 128);
        valueColumn = cleanOptionalText(valueColumn, "valueColumn", 128);
        unit = cleanOptionalText(unit, "unit", 32);
        if (columns != null && (columns < 1 || columns > MAX_PRESENTATION_COLUMNS)) {
            throw new IllegalArgumentException("columns must be between 1 and 6");
        }
        unitByLabel = cleanOptionalMap(unitByLabel, "unitByLabel", 120, 32);
        hintByLabel = cleanOptionalMap(hintByLabel, "hintByLabel", 120, 500);
        hintByCategory = cleanOptionalMap(hintByCategory, "hintByCategory", 120, 500);
    }

    public static BiChartStyle defaults() {
        return new BiChartStyle(false, true, false, List.of(), null);
    }

    private static String cleanOptionalText(String value, String field, int maxLength) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        if (trimmed.isEmpty() || trimmed.length() > maxLength) {
            throw new IllegalArgumentException(field + " length is invalid");
        }
        return trimmed;
    }

    private static Map<String, String> cleanOptionalMap(
            Map<String, String> value,
            String field,
            int maxKeyLength,
            int maxValueLength
    ) {
        if (value == null) {
            return null;
        }
        if (value.size() > MAX_STYLE_MAP_SIZE) {
            throw new IllegalArgumentException(field + " is too large");
        }
        return value.entrySet().stream()
                .collect(Collectors.toUnmodifiableMap(
                        entry -> cleanOptionalText(entry.getKey(), field + " key", maxKeyLength),
                        entry -> cleanOptionalText(entry.getValue(), field + " value", maxValueLength)));
    }
}
