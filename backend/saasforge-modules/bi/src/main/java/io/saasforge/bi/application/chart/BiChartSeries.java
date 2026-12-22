package io.saasforge.bi.application.chart;

import io.saasforge.bi.domain.version.BiContractSupport;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

public record BiChartSeries(
        String key,
        String name,
        List<BigDecimal> values
) {

    public BiChartSeries {
        BiContractSupport.requireText(key, "key");
        BiContractSupport.requireText(name, "name");
        values = Collections.unmodifiableList(new ArrayList<>(
                Objects.requireNonNull(values, "values")));
    }
}
