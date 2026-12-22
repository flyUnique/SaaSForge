package io.saasforge.managedfunction.application;

import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;

public final class ManagedFunctionRouteConflictException extends ApplicationException {

    public ManagedFunctionRouteConflictException(String functionCode) {
        super(
                ErrorType.CONFLICT,
                "MANAGED_FUNCTION_ROUTE_VERSION_CONFLICT",
                "managed function route was modified concurrently: " + functionCode
        );
    }
}
