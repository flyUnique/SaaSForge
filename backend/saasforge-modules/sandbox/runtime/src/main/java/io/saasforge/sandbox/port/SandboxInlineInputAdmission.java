package io.saasforge.sandbox.port;

import io.saasforge.sandbox.core.runtime.SandboxInstance;
import io.saasforge.sandbox.core.runtime.SandboxOperation;
import io.saasforge.sandbox.core.runtime.SandboxOperationOrigin;
import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;
import io.saasforge.sandbox.core.runtime.SandboxError;
import io.saasforge.sandbox.core.runtime.SandboxErrorCategory;
import io.saasforge.sandbox.core.runtime.SandboxException;

import java.util.function.Supplier;

/** App-owned authorization of the original session at durable registration and provider dispatch. */
public interface SandboxInlineInputAdmission {
    SandboxOperationOrigin lockRegistration(SandboxInstance instance, SandboxInlineInputWrite input);

    <T> T withinDispatch(SandboxRuntimeScope scope, SandboxOperation operation, Supplier<T> dispatchAdmission);

    static Denied denied() {
        return new Denied();
    }

    final class Denied extends SandboxException {
        private Denied() {
            super(new SandboxError("SANDBOX_INLINE_INPUT_AUTHORITY_DENIED", SandboxErrorCategory.PERMANENT,
                    "Original Sandbox inline input authority is unavailable", false));
        }
    }
}
