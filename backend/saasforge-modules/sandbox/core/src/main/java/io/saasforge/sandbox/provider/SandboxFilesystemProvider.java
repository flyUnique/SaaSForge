package io.saasforge.sandbox.provider;

import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxFileListRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxFileMkdirRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxFileMoveRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxFileReadRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxFileRemoveRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxFileStatRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxFileWatchRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxFileWriteRequest;
import io.saasforge.sandbox.provider.SandboxProviderViews.SandboxFileEntry;
import io.saasforge.sandbox.provider.SandboxProviderViews.SandboxFileReadResult;
import io.saasforge.sandbox.provider.SandboxProviderViews.SandboxFileStat;

import java.util.List;
import java.util.Optional;

public interface SandboxFilesystemProvider {

    SandboxFileStat stat(SandboxProviderRequestContext context, SandboxFileStatRequest request);

    SandboxFileReadResult read(SandboxProviderRequestContext context, SandboxFileReadRequest request);

    SandboxProviderOperationResult write(SandboxProviderRequestContext context, SandboxFileWriteRequest request);

    /** Adopt a proven write from its persisted provider effect without opening a provider session or using the network. */
    default Optional<SandboxProviderOperationResult.Completed> recoverConfirmedWrite(SandboxProviderOperationIdentity operation,
            SandboxFileWriteRequest request, SandboxProviderEffectRecorder effects) {
        return Optional.empty();
    }

    SandboxProviderOperationResult mkdir(SandboxProviderRequestContext context, SandboxFileMkdirRequest request);

    List<SandboxFileEntry> list(SandboxProviderRequestContext context, SandboxFileListRequest request);

    SandboxProviderOperationResult move(SandboxProviderRequestContext context, SandboxFileMoveRequest request);

    SandboxProviderOperationResult remove(SandboxProviderRequestContext context, SandboxFileRemoveRequest request);

    SandboxProviderOperationResult watch(SandboxProviderRequestContext context, SandboxFileWatchRequest request);
}
