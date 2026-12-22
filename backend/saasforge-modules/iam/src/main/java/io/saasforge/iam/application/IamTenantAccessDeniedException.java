package io.saasforge.iam.application;

import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;

public final class IamTenantAccessDeniedException extends ApplicationException {

    public IamTenantAccessDeniedException() {
        super(ErrorType.FORBIDDEN, "AUTH_TENANT_DENIED", "tenant is not available");
    }
}
