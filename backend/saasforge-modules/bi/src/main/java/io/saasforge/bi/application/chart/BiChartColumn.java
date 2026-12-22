package io.saasforge.bi.application.chart;

import io.saasforge.bi.application.port.BiScalarType;
import io.saasforge.bi.domain.version.BiContractSupport;

import java.util.Objects;

public record BiChartColumn(
        String key,
        String label,
        BiScalarType scalarType,
        String role
) {

    public BiChartColumn {
        BiContractSupport.requireText(key, "key");
        BiContractSupport.requireText(label, "label");
        Objects.requireNonNull(scalarType, "scalarType");
        BiContractSupport.requireText(role, "role");
    }
}
