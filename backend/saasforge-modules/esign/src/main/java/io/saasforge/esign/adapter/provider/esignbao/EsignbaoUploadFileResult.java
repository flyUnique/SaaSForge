package io.saasforge.esign.adapter.provider.esignbao;

public record EsignbaoUploadFileResult(String providerFileId) {
    public EsignbaoUploadFileResult {
        requireText(providerFileId, "providerFileId must not be blank");
    }

    @Override
    public String toString() {
        return "EsignbaoUploadFileResult[reference=<redacted>]";
    }

    private static void requireText(String value, String message) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(message);
        }
    }
}
