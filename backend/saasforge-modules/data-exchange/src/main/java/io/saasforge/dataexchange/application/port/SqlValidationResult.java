package io.saasforge.dataexchange.application.port;

public record SqlValidationResult(boolean valid, String errorCode) {

    public SqlValidationResult {
        if (valid && errorCode != null) {
            throw new IllegalArgumentException("Valid result cannot have an error code");
        }
        if (!valid && (errorCode == null || errorCode.isBlank())) {
            throw new IllegalArgumentException("Invalid result requires an error code");
        }
    }

    public static SqlValidationResult accepted() {
        return new SqlValidationResult(true, null);
    }

    public static SqlValidationResult rejected(String errorCode) {
        return new SqlValidationResult(false, errorCode);
    }
}
