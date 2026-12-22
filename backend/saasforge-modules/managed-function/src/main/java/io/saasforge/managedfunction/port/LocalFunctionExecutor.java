package io.saasforge.managedfunction.port;

import io.saasforge.managedfunction.application.ManagedFunctionInvokeCommand;
import io.saasforge.managedfunction.application.ManagedFunctionRouteBinding;
import io.saasforge.managedfunction.application.ManagedFunctionTargetSnapshot;

import java.util.Map;

public interface LocalFunctionExecutor {

    /** Internal evidence supplied by a caller that owns the invocation. */
    interface Origin { }

    record Invocation(ManagedFunctionInvokeCommand command, ManagedFunctionTargetSnapshot target,
            ManagedFunctionRouteBinding binding, Origin origin) { }

    default Map<String, Object> execute(Invocation invocation) {
        return execute(invocation.command().input());
    }

    boolean supports(String functionCode);

    Map<String, Object> execute(Map<String, Object> input);
}
