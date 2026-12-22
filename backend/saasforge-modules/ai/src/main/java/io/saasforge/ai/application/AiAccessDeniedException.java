package io.saasforge.ai.application;

import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;

public class AiAccessDeniedException extends ApplicationException {

    public AiAccessDeniedException() {
        super(ErrorType.FORBIDDEN, "AI_SENSITIVE_INPUT_FORBIDDEN", "AI use case is not authorized to send restricted input");
    }
}
