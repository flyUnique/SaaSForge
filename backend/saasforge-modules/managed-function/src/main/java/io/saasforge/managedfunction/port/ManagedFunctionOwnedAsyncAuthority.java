package io.saasforge.managedfunction.port;

import io.saasforge.asynctask.core.AsyncJobInvocationLease;
import io.saasforge.managedfunction.application.ManagedFunctionInvokeCommand;

/** A registered owner can admit one exact prepared asynchronous invocation. */
public interface ManagedFunctionOwnedAsyncAuthority {
    interface Proof { }

    boolean supports(Proof proof);

    AsyncJobInvocationLease claim(ManagedFunctionInvokeCommand command, Proof proof);
}
