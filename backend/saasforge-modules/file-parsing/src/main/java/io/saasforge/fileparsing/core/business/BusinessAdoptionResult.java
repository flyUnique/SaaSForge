package io.saasforge.fileparsing.core.business;

public record BusinessAdoptionResult(
        String resultType,
        String resultId,
        String resultCode
) {

    public BusinessAdoptionResult {
        requireText(resultType, "resultType must not be blank");
        requireText(resultId, "resultId must not be blank");
    }

    private static void requireText(String value, String message) {
        if (value == null || value.isBlank() || !value.equals(value.trim())) {
            throw new IllegalArgumentException(message);
        }
    }
}
