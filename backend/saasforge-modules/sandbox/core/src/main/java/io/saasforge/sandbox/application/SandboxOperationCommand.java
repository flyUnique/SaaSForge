package io.saasforge.sandbox.application;

import io.saasforge.sandbox.core.runtime.SandboxOperationType;
import io.saasforge.sandbox.core.runtime.SandboxProtocolException;
import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;
import io.saasforge.sandbox.provider.SandboxProviderRequests;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProviderRequest;

import java.util.Objects;

public record SandboxOperationCommand(
        SandboxRuntimeScope scope,
        SandboxActorRef actor,
        Long sandboxId,
        SandboxOperationType operationType,
        SandboxProviderRequest request,
        String idempotencyKey
) {

    public SandboxOperationCommand {
        Objects.requireNonNull(scope, "scope must not be null");
        Objects.requireNonNull(actor, "actor must not be null");
        sandboxId = requirePositive(sandboxId, "sandboxId");
        Objects.requireNonNull(operationType, "operationType must not be null");
        Objects.requireNonNull(request, "request must not be null");
        if (!matches(operationType, request)) {
            throw new SandboxProtocolException("operationType does not match typed provider request");
        }
        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            throw new IllegalArgumentException("idempotencyKey must not be blank");
        }
    }

    private static boolean matches(SandboxOperationType operationType, SandboxProviderRequest request) {
        return switch (operationType) {
            case SANDBOX_CREATE -> request instanceof SandboxProviderRequests.SandboxCreateProviderRequest;
            case SANDBOX_INSPECT -> request instanceof SandboxProviderRequests.SandboxInspectProviderRequest;
            case SANDBOX_CONNECT -> request instanceof SandboxProviderRequests.SandboxConnectProviderRequest;
            case SANDBOX_RENEW -> request instanceof SandboxProviderRequests.SandboxRenewProviderRequest;
            case SANDBOX_PAUSE -> request instanceof SandboxProviderRequests.SandboxPauseProviderRequest;
            case SANDBOX_RESUME -> request instanceof SandboxProviderRequests.SandboxResumeProviderRequest;
            case SANDBOX_KILL -> request instanceof SandboxProviderRequests.SandboxKillProviderRequest;
            case SANDBOX_LIST -> request instanceof SandboxProviderRequests.SandboxProviderListRequest;
            case PROCESS_START -> request instanceof SandboxProviderRequests.SandboxProcessStartRequest;
            case PROCESS_LIST -> request instanceof SandboxProviderRequests.SandboxProcessListRequest;
            case PROCESS_INSPECT -> request instanceof SandboxProviderRequests.SandboxProcessInspectRequest;
            case PROCESS_ATTACH -> request instanceof SandboxProviderRequests.SandboxProcessAttachRequest;
            case PROCESS_INPUT -> request instanceof SandboxProviderRequests.SandboxProcessInputRequest;
            case PROCESS_CLOSE_INPUT -> request instanceof SandboxProviderRequests.SandboxProcessCloseInputRequest;
            case PROCESS_SIGNAL -> request instanceof SandboxProviderRequests.SandboxProcessSignalRequest;
            case PROCESS_RESIZE -> request instanceof SandboxProviderRequests.SandboxProcessResizeRequest;
            case PROCESS_WAIT -> request instanceof SandboxProviderRequests.SandboxProcessWaitRequest;
            case PROCESS_KILL -> request instanceof SandboxProviderRequests.SandboxProcessKillRequest;
            case FILE_STAT -> request instanceof SandboxProviderRequests.SandboxFileStatRequest;
            case FILE_READ -> request instanceof SandboxProviderRequests.SandboxFileReadRequest;
            case FILE_WRITE -> request instanceof SandboxProviderRequests.SandboxFileWriteRequest;
            case FILE_LIST -> request instanceof SandboxProviderRequests.SandboxFileListRequest;
            case FILE_MKDIR -> request instanceof SandboxProviderRequests.SandboxFileMkdirRequest;
            case FILE_MOVE -> request instanceof SandboxProviderRequests.SandboxFileMoveRequest;
            case FILE_REMOVE -> request instanceof SandboxProviderRequests.SandboxFileRemoveRequest;
            case FILE_WATCH -> request instanceof SandboxProviderRequests.SandboxFileWatchRequest;
            case PORT_EXPOSE -> request instanceof SandboxProviderRequests.SandboxPortExposeRequest;
            case PORT_RESOLVE -> request instanceof SandboxProviderRequests.SandboxPortResolveRequest;
            case PORT_REQUEST -> request instanceof io.saasforge.sandbox.provider.SandboxPortHttpRequest;
            case PORT_REVOKE -> request instanceof SandboxProviderRequests.SandboxPortRevokeRequest;
            case SNAPSHOT_CREATE -> request instanceof SandboxProviderRequests.SandboxSnapshotCreateRequest;
            case SNAPSHOT_RESTORE -> request instanceof SandboxProviderRequests.SandboxSnapshotRestoreRequest;
            case USAGE_READ -> request instanceof SandboxProviderRequests.SandboxUsageReadRequest;
        };
    }

    private static Long requirePositive(Long value, String name) {
        if (value == null || value <= 0) {
            throw new IllegalArgumentException(name + " must be positive");
        }
        return value;
    }
}
