package io.saasforge.bi.domain.dataset;

import io.saasforge.bi.application.port.BiScalar;
import io.saasforge.bi.domain.version.BiContractSupport;

import java.util.Objects;

public record DatasetParameterBinding(
        String parameterName,
        DatasetParameterBindingType bindingType,
        BiScalar fixedValue,
        String viewerFilterKey,
        boolean required,
        BiScalar defaultValue
) {

    public DatasetParameterBinding {
        BiContractSupport.requireText(parameterName, "parameterName");
        Objects.requireNonNull(bindingType, "bindingType");
        if (parameterName.startsWith("__")) {
            throw new IllegalArgumentException("system parameters must not have Dataset bindings");
        }
        if (bindingType == DatasetParameterBindingType.FIXED
                && (fixedValue == null || viewerFilterKey != null || defaultValue != null)) {
            throw new IllegalArgumentException("FIXED binding requires only fixedValue");
        }
        if (bindingType == DatasetParameterBindingType.VIEWER_FILTER
                && (fixedValue != null || viewerFilterKey == null || viewerFilterKey.isBlank())) {
            throw new IllegalArgumentException(
                    "VIEWER_FILTER binding requires viewerFilterKey and no fixedValue");
        }
        if (viewerFilterKey != null && !viewerFilterKey.equals(viewerFilterKey.trim())) {
            throw new IllegalArgumentException("viewerFilterKey must be trimmed");
        }
    }

    public static DatasetParameterBinding fixed(
            String parameterName,
            boolean required,
            BiScalar fixedValue
    ) {
        return new DatasetParameterBinding(
                parameterName, DatasetParameterBindingType.FIXED,
                Objects.requireNonNull(fixedValue, "fixedValue"), null, required, null);
    }

    public static DatasetParameterBinding viewerFilter(
            String parameterName,
            String viewerFilterKey,
            boolean required,
            BiScalar defaultValue
    ) {
        return new DatasetParameterBinding(
                parameterName, DatasetParameterBindingType.VIEWER_FILTER,
                null, viewerFilterKey, required, defaultValue);
    }
}
