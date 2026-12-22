package io.saasforge.reporting.application.common;

import io.saasforge.reporting.domain.definition.ReportParameterDefinition;
import io.saasforge.reporting.domain.formula.ReportScalar;
import io.saasforge.reporting.domain.formula.ReportValueType;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

public final class ReportParameterNormalizer {

    private ReportParameterNormalizer() {
    }

    public static Map<String, ReportScalar> normalize(
            List<ReportParameterDefinition> schema,
            Map<String, ReportScalar> supplied
    ) {
        Objects.requireNonNull(schema, "schema");
        Map<String, ReportScalar> input = Map.copyOf(
                Objects.requireNonNull(supplied, "parameters"));
        Map<String, ReportParameterDefinition> definitions = new LinkedHashMap<>();
        for (ReportParameterDefinition definition : schema) {
            if (definitions.put(definition.parameterKey(), definition) != null) {
                throw invalidRequest();
            }
        }
        if (!definitions.keySet().containsAll(input.keySet())) {
            throw invalidRequest();
        }

        TreeMap<String, ReportScalar> normalized = new TreeMap<>();
        for (ReportParameterDefinition definition : schema) {
            boolean suppliedValue = input.containsKey(definition.parameterKey());
            ReportScalar value = suppliedValue
                    ? input.get(definition.parameterKey()) : definition.defaultValue();
            if (value == null) {
                if (definition.required()) {
                    throw invalidRequest();
                }
                value = ReportScalar.nullValue();
            }
            if (value instanceof ReportScalar.NullValue
                    && definition.valueType() != ReportValueType.NULL) {
                if (definition.required()) {
                    throw invalidRequest();
                }
            } else if (value.type() != definition.valueType()) {
                throw invalidRequest();
            }
            normalized.put(definition.parameterKey(), value);
        }
        return Collections.unmodifiableMap(new LinkedHashMap<>(normalized));
    }

    private static ReportingRuntimeException invalidRequest() {
        return new ReportingRuntimeException(
                ReportingErrorCode.INVALID_REQUEST,
                ReportingErrorCode.INVALID_REQUEST.externalCode());
    }
}
