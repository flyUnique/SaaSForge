package io.saasforge.externalautomation.application;

public record ExternalOperationDefinition(
        String siteCode,
        String operationCode,
        String operationVersion,
        String operationType,
        boolean credentialRequired,
        boolean captchaAutoSolveAllowed,
        int maxPageSize,
        int maxPages
) {
    public ExternalOperationDefinition {
        siteCode = requireText(siteCode, "siteCode");
        operationCode = requireText(operationCode, "operationCode");
        operationVersion = requireText(operationVersion, "operationVersion");
        operationType = requireText(operationType, "operationType");
        if (maxPageSize < 1 || maxPageSize > 100) {
            throw new IllegalArgumentException("maxPageSize must be between 1 and 100");
        }
        if (maxPages < 1) {
            throw new IllegalArgumentException("maxPages must be positive");
        }
    }

    private static String requireText(String value, String fieldName) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(fieldName + " must not be blank");
        }
        return value;
    }
}
