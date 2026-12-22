package io.saasforge.credential.core.model;

/** Validation shared by the typed credential contracts. Never includes submitted values in errors. */
public final class CredentialValues {
    public static final int MAX_MATERIAL_BYTES = 128 * 1024;

    private CredentialValues() {
    }

    public static String text(String value, int maxLength) {
        if (value == null || value.isBlank() || value.length() > maxLength) {
            throw new IllegalArgumentException("CREDENTIAL_VALUE_INVALID");
        }
        return value;
    }

    public static String headerSecret(String value) {
        text(value, MAX_MATERIAL_BYTES);
        if (value.indexOf('\r') >= 0 || value.indexOf('\n') >= 0 || value.indexOf(0) >= 0) {
            throw new IllegalArgumentException("CREDENTIAL_VALUE_INVALID");
        }
        return value;
    }

    public static Long id(Long value) {
        if (value == null || value <= 0) {
            throw new IllegalArgumentException("CREDENTIAL_ID_INVALID");
        }
        return value;
    }

    public static long positiveVersion(long value) {
        if (value <= 0) {
            throw new IllegalArgumentException("CREDENTIAL_VERSION_INVALID");
        }
        return value;
    }
}
