package io.saasforge.ai.application;

import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;

public class AiSynchronousUseCaseRequiredException extends ApplicationException {

    public AiSynchronousUseCaseRequiredException() {
        super(ErrorType.BAD_REQUEST, "AI_SYNCHRONOUS_USE_CASE_REQUIRED", "AI use case must use synchronous execution");
    }
}
