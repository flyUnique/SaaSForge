package io.saasforge.bi.application.port;

import java.util.Objects;

public record BiScalar(BiScalarType type, Object value) {

    public BiScalar {
        type = Objects.requireNonNull(type, "type");
        BiScalarType.validate(type, value);
    }
}
