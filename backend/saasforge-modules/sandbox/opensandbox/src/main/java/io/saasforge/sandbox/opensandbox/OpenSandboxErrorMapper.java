package io.saasforge.sandbox.opensandbox;

import com.alibaba.opensandbox.sandbox.domain.exceptions.InvalidArgumentException;
import com.alibaba.opensandbox.sandbox.domain.exceptions.SandboxApiException;
import com.alibaba.opensandbox.sandbox.domain.exceptions.SnapshotFailedException;
import io.saasforge.sandbox.core.runtime.SandboxError;
import io.saasforge.sandbox.core.runtime.SandboxErrorCategory;

public final class OpenSandboxErrorMapper {

    public SandboxError map(Throwable failure, boolean requestDispatched) {
        if (failure instanceof SnapshotFailedException) {
            return new SandboxError("SANDBOX_OPENSANDBOX_SNAPSHOT_FAILED", SandboxErrorCategory.PERMANENT,
                    "OpenSandbox snapshot failed", false);
        }
        if (failure instanceof InvalidArgumentException || isPermanentApiFailure(failure)) {
            return new SandboxError(
                    "SANDBOX_OPENSANDBOX_REQUEST_REJECTED",
                    SandboxErrorCategory.PERMANENT,
                    "OpenSandbox rejected the request",
                    false);
        }
        if (isResourceExhausted(failure)) {
            return new SandboxError(
                    "SANDBOX_OPENSANDBOX_RESOURCE_EXHAUSTED",
                    SandboxErrorCategory.RESOURCE_EXHAUSTED,
                    "OpenSandbox capacity is exhausted",
                    false);
        }
        if (requestDispatched) {
            return new SandboxError(
                    "SANDBOX_OPENSANDBOX_ACCEPTANCE_UNKNOWN",
                    SandboxErrorCategory.ACCEPTANCE_UNKNOWN,
                    "OpenSandbox request acceptance is unknown and requires reconciliation",
                    false);
        }
        return new SandboxError(
                "SANDBOX_OPENSANDBOX_RETRYABLE",
                SandboxErrorCategory.RETRYABLE_BEFORE_ACCEPT,
                "OpenSandbox request failed before dispatch",
                true);
    }

    private static boolean isPermanentApiFailure(Throwable failure) {
        if (!(failure instanceof SandboxApiException api) || api.getStatusCode() == null) {
            return false;
        }
        int status = api.getStatusCode();
        return status >= 400 && status < 500 && status != 408 && status != 409 && status != 429;
    }

    private static boolean isResourceExhausted(Throwable failure) {
        return failure instanceof SandboxApiException api
                && api.getStatusCode() != null
                && api.getStatusCode() == 429;
    }
}
