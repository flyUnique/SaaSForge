package io.saasforge.sandbox.provider;

import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxSnapshotCreateRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxSnapshotRestoreRequest;

public interface SandboxSnapshotProvider {

    SandboxProviderOperationResult create(SandboxProviderRequestContext context, SandboxSnapshotCreateRequest request);

    SandboxProviderOperationResult restore(SandboxProviderRequestContext context, SandboxSnapshotRestoreRequest request);
}
