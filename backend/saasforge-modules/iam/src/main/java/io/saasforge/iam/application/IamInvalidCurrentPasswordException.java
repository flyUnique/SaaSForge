package io.saasforge.iam.application;

import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;

public class IamInvalidCurrentPasswordException extends ApplicationException {

    public IamInvalidCurrentPasswordException() {
        super(ErrorType.UNAUTHORIZED, "IAM_INVALID_CURRENT_PASSWORD", "invalid current password");
    }
}
