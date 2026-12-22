package io.saasforge.bi.application.chart;

import io.saasforge.bi.application.port.BiScalar;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public record BiChartData(
        List<BiChartColumn> columns,
        List<String> categories,
        List<BiChartSeries> series,
        List<Map<String, BiScalar>> rows,
        Map<String, BigDecimal> metrics
) {

    public BiChartData {
        columns = List.copyOf(Objects.requireNonNull(columns, "columns"));
        categories = List.copyOf(Objects.requireNonNull(categories, "categories"));
        series = List.copyOf(Objects.requireNonNull(series, "series"));
        List<Map<String, BiScalar>> immutableRows = new ArrayList<>();
        for (Map<String, BiScalar> row : Objects.requireNonNull(rows, "rows")) {
            immutableRows.add(Collections.unmodifiableMap(new LinkedHashMap<>(
                    Objects.requireNonNull(row, "row"))));
        }
        rows = Collections.unmodifiableList(immutableRows);
        metrics = Collections.unmodifiableMap(new LinkedHashMap<>(
                Objects.requireNonNull(metrics, "metrics")));
    }

    public BigDecimal metric(String key) {
        Objects.requireNonNull(key, "key");
        if (!metrics.containsKey(key)) {
            throw new IllegalArgumentException("metric is not present");
        }
        return metrics.get(key);
    }

    public static BiChartData empty() {
        return new BiChartData(List.of(), List.of(), List.of(), List.of(), Map.of());
    }
}
