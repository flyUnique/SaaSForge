package io.saasforge.esign.adapter.messaging;

import io.saasforge.asynctask.core.AsyncJobResult;
import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;

final class EsignAsyncJobErrors {

    private EsignAsyncJobErrors() {
    }

    static AsyncJobResult failureFor(RuntimeException exception) {
        String message = errorMessage(exception);
        if (isPermanent(exception)) {
            return AsyncJobResult.permanentFailure(message);
        }
        return AsyncJobResult.failure(message);
    }

    static String errorMessage(RuntimeException exception) {
        String message = exception.getMessage();
        if (message == null || message.isBlank()) {
            return exception.getClass().getSimpleName();
        }
        return message;
    }

    private static boolean isPermanent(RuntimeException exception) {
        if (!(exception instanceof ApplicationException applicationException)) {
            return false;
        }
        if ("ESIGN_PROVIDER_REJECTED".equals(applicationException.errorCode())) {
            return true;
        }
        return applicationException.errorType() == ErrorType.BAD_REQUEST
                || applicationException.errorType() == ErrorType.FORBIDDEN
                || applicationException.errorType() == ErrorType.NOT_FOUND
                || applicationException.errorType() == ErrorType.CONFLICT;
    }
}
