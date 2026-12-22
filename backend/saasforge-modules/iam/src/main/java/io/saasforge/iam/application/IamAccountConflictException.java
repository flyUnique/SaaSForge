package io.saasforge.iam.application;

import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;

public class IamAccountConflictException extends ApplicationException {

    public IamAccountConflictException() {
        super(ErrorType.CONFLICT, "IAM_ACCOUNT_ALREADY_EXISTS", "account already exists");
    }

    public IamAccountConflictException(Throwable cause) {
        super(ErrorType.CONFLICT, "IAM_ACCOUNT_ALREADY_EXISTS", "account already exists", cause);
    }
}
