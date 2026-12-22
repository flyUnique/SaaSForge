package io.saasforge.fileparsing.core.business;

/**
 * A business validation finding. For a configured candidate array, a canonical JSON Pointer such as
 * {@code /documents/0/amount} scopes the finding to that array element. Null, malformed or
 * out-of-range paths remain request-level findings; they must never silently disappear.
 */
public record FileParseBusinessIssue(
        String code,
        String severity,
        String path,
        String message
) {

    public FileParseBusinessIssue {
        requireText(code, "code must not be blank");
        requireText(severity, "severity must not be blank");
    }

    private static void requireText(String value, String message) {
        if (value == null || value.isBlank() || !value.equals(value.trim())) {
            throw new IllegalArgumentException(message);
        }
    }
}
