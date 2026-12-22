package io.saasforge.sandbox.provider;

import io.saasforge.sandbox.core.runtime.SandboxError;

import java.util.Objects;

public sealed interface SandboxProviderOperationResult
        permits SandboxProviderOperationResult.Completed,
                SandboxProviderOperationResult.Accepted,
                SandboxProviderOperationResult.Rejected,
                SandboxProviderOperationResult.AcceptanceUnknown {

    record Completed(
            SandboxProviderResultPayload result,
            SandboxProviderReceipt receipt,
            SandboxProviderSessionUpdate sessionUpdate
    ) implements SandboxProviderOperationResult {

        public Completed {
            Objects.requireNonNull(result, "result must not be null");
            Objects.requireNonNull(receipt, "receipt must not be null");
            Objects.requireNonNull(sessionUpdate, "sessionUpdate must not be null");
        }
    }

    record Accepted(
            SandboxProviderReceipt receipt,
            SandboxProviderSessionUpdate sessionUpdate
    ) implements SandboxProviderOperationResult {

        public Accepted {
            Objects.requireNonNull(receipt, "receipt must not be null");
            Objects.requireNonNull(sessionUpdate, "sessionUpdate must not be null");
        }
    }

    record Rejected(SandboxError error) implements SandboxProviderOperationResult {

        public Rejected {
            Objects.requireNonNull(error, "error must not be null");
        }
    }

    record AcceptanceUnknown(SandboxError error) implements SandboxProviderOperationResult {

        public AcceptanceUnknown {
            Objects.requireNonNull(error, "error must not be null");
        }
    }
}
