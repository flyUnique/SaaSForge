package io.saasforge.managedfunction.port;

import io.saasforge.managedfunction.application.ManagedFunctionInvokeResult;
import io.saasforge.managedfunction.application.ManagedFunctionTargetSnapshot;
import io.saasforge.managedfunction.domain.ManagedFunctionTransport;

public interface RemoteFunctionInvoker {

    ManagedFunctionTransport transport();

    ManagedFunctionInvocationOutcome invoke(
            ManagedFunctionTargetSnapshot target,
            byte[] encodedEnvelope,
            boolean async,
            ManagedFunctionTransportHeaders headers
    );

    sealed interface ManagedFunctionInvocationOutcome {
        record Completed(ManagedFunctionInvokeResult result) implements ManagedFunctionInvocationOutcome {
        }

        record Accepted(String providerRequestId) implements ManagedFunctionInvocationOutcome {
        }

        record Rejected(String code, String message) implements ManagedFunctionInvocationOutcome {
        }

        record AcceptanceUnknown(String message) implements ManagedFunctionInvocationOutcome {
        }
    }
}
