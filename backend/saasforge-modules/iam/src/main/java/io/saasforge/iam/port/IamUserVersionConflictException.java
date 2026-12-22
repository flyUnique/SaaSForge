package io.saasforge.iam.port;

import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;

public final class IamUserVersionConflictException extends ApplicationException {
    public IamUserVersionConflictException() {
        super(ErrorType.CONFLICT, "IAM_USER_CONCURRENT_UPDATE", "User changed concurrently; reload and retry");
    }
}
