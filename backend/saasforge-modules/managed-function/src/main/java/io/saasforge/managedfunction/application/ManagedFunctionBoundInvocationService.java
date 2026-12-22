package io.saasforge.managedfunction.application;

import io.saasforge.managedfunction.port.LocalFunctionExecutor;
import io.saasforge.managedfunction.port.ManagedFunctionTransportHeaders;

public interface ManagedFunctionBoundInvocationService {

    default ManagedFunctionInvokeResult invoke(
            ManagedFunctionRouteBinding binding,
            ManagedFunctionInvokeCommand command
    ) {
        return invoke(binding, command, ManagedFunctionTransportHeaders.empty());
    }

    default ManagedFunctionInvokeResult invoke(
            ManagedFunctionRouteBinding binding,
            ManagedFunctionInvokeCommand command,
            ManagedFunctionTransportHeaders headers,
            LocalFunctionExecutor.Origin origin
    ) {
        if (origin != null) throw new IllegalArgumentException("Owned LOCAL invocation is unsupported");
        return invoke(binding, command, headers);
    }

    ManagedFunctionInvokeResult invoke(
            ManagedFunctionRouteBinding binding,
            ManagedFunctionInvokeCommand command,
            ManagedFunctionTransportHeaders headers
    );
}
