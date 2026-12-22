package io.saasforge.ai.application;

import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;

public class AiUseCaseManagementException extends ApplicationException {

    private AiUseCaseManagementException(ErrorType errorType, String errorCode, String message) {
        super(errorType, errorCode, message);
    }

    public static AiUseCaseManagementException notFound(String message) {
        return new AiUseCaseManagementException(ErrorType.NOT_FOUND, "AI_USE_CASE_NOT_FOUND", message);
    }

    public static AiUseCaseManagementException conflict(String errorCode, String message) {
        return new AiUseCaseManagementException(ErrorType.CONFLICT, errorCode, message);
    }

    public static AiUseCaseManagementException badRequest(String errorCode, String message) {
        return new AiUseCaseManagementException(ErrorType.BAD_REQUEST, errorCode, message);
    }

    public static AiUseCaseManagementException forbidden(String errorCode, String message) {
        return new AiUseCaseManagementException(ErrorType.FORBIDDEN, errorCode, message);
    }
}
