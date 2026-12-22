package io.saasforge.bi.application.dashboard;

import io.saasforge.bi.application.port.BiScalar;

import java.util.List;
import java.util.Objects;

public record BiFilterValue(List<BiScalar> values) {

    public BiFilterValue {
        values = List.copyOf(Objects.requireNonNull(values, "values"));
    }

    public static BiFilterValue scalar(BiScalar value) {
        return new BiFilterValue(List.of(Objects.requireNonNull(value, "value")));
    }
}
