package io.saasforge.notification.port;

public record SendMessageResult(
        boolean accepted,
        String providerMessageId,
        String providerStatus,
        String errorCode,
        String errorMessage,
        String actualProviderCode,
        SendFailureDisposition failureDisposition
) {

    public SendMessageResult {
        failureDisposition = failureDisposition == null ? SendFailureDisposition.RETRYABLE : failureDisposition;
    }

    public SendMessageResult(
            boolean accepted,
            String providerMessageId,
            String providerStatus,
            String errorCode,
            String errorMessage,
            String actualProviderCode
    ) {
        this(
                accepted,
                providerMessageId,
                providerStatus,
                errorCode,
                errorMessage,
                actualProviderCode,
                SendFailureDisposition.RETRYABLE
        );
    }

    public SendMessageResult(
            boolean accepted,
            String providerMessageId,
            String providerStatus,
            String errorCode,
            String errorMessage
    ) {
        this(
                accepted,
                providerMessageId,
                providerStatus,
                errorCode,
                errorMessage,
                null,
                SendFailureDisposition.RETRYABLE
        );
    }
}
