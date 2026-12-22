package io.saasforge.dataexchange.application.port;

import java.util.Locale;
import java.util.Objects;

public record SqlInferredOutputColumn(
        String name,
        String type,
        boolean sensitive
) {

    public SqlInferredOutputColumn {
        name = requireText(name, "name");
        type = requireText(type, "type").toUpperCase(Locale.ROOT);
    }

    private static String requireText(String value, String name) {
        Objects.requireNonNull(value, name);
        if (value.isBlank() || !value.equals(value.trim())) {
            throw new IllegalArgumentException(name + " must be non-blank and trimmed");
        }
        return value;
    }
}
