package io.saasforge.expression.aviator.provider;

import com.googlecode.aviator.runtime.function.AbstractFunction;
import com.googlecode.aviator.runtime.type.AviatorBoolean;
import com.googlecode.aviator.runtime.type.AviatorObject;
import io.saasforge.expression.application.JsonNumberNormalizer;

import java.util.List;
import java.util.Map;
import java.util.Objects;

public final class AviatorIncludeFunction extends AbstractFunction {
    @Override
    public String getName() {
        return "include";
    }

    @Override
    public AviatorObject call(
            Map<String, Object> environment,
            AviatorObject sequence,
            AviatorObject candidate) {
        Object sequenceValue = sequence.getValue(environment);
        Object candidateValue = candidate.getValue(environment);
        if (!(sequenceValue instanceof List<?> values) || candidateValue == null) {
            throw new IllegalArgumentException("include requires a list and a non-null candidate");
        }
        Object normalizedCandidate = normalizeScalar(candidateValue);
        boolean included = false;
        for (Object value : values) {
            Object normalizedValue = normalizeScalar(value);
            if (normalizedValue.getClass() != normalizedCandidate.getClass()) {
                throw new IllegalArgumentException(
                        "include list elements and candidate must have the same JSON scalar type");
            }
            included |= Objects.equals(normalizedValue, normalizedCandidate);
        }
        return AviatorBoolean.valueOf(included);
    }

    private static Object normalizeScalar(Object value) {
        if (value instanceof Number number) {
            return JsonNumberNormalizer.normalize(number);
        }
        if (value instanceof Boolean || value instanceof String) {
            return value;
        }
        throw new IllegalArgumentException("include requires non-null JSON scalar values");
    }
}
