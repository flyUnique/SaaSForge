package io.saasforge.bi.domain.version;

public record BiValidationIssue(String code, String message, String path) {

    public BiValidationIssue {
        BiContractSupport.requireCode(code, "code");
        BiContractSupport.requireText(message, "message");
        if (path != null && path.isBlank()) {
            throw new IllegalArgumentException("path must not be blank");
        }
    }
}
