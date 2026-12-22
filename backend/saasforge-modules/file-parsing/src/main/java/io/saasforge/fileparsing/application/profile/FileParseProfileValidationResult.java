package io.saasforge.fileparsing.application.profile;

import java.util.List;

public record FileParseProfileValidationResult(
        boolean valid,
        List<String> errors
) {

    public FileParseProfileValidationResult {
        errors = errors == null ? List.of() : List.copyOf(errors);
        if (valid && !errors.isEmpty()) {
            throw new IllegalArgumentException("valid result must not contain errors");
        }
        if (!valid && errors.isEmpty()) {
            throw new IllegalArgumentException("invalid result must contain errors");
        }
    }

    public static FileParseProfileValidationResult ok() {
        return new FileParseProfileValidationResult(true, List.of());
    }

    public static FileParseProfileValidationResult invalid(String message) {
        if (message == null || message.isBlank()) {
            throw new IllegalArgumentException("message must not be blank");
        }
        return new FileParseProfileValidationResult(false, List.of(message));
    }
}
