package io.saasforge.credential.core.model;

public record CredentialConsumerRef(String type, Long id) {
    public CredentialConsumerRef {
        requireType(type);
        CredentialValues.id(id);
    }

    public static String requireType(String type) {
        if (type == null || !type.matches("[A-Z][A-Z0-9_]{0,63}")) {
            throw new IllegalArgumentException("CREDENTIAL_CONSUMER_INVALID");
        }
        return type;
    }
}
