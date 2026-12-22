package io.saasforge.sandbox.provider;

import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProcessAttachRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProcessCloseInputRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProcessInputRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProcessInspectRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProcessKillRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProcessListRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProcessResizeRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProcessSignalRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProcessStartRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProcessWaitRequest;
import io.saasforge.sandbox.provider.SandboxProviderViews.SandboxProcessAttachment;
import io.saasforge.sandbox.provider.SandboxProviderViews.SandboxProviderProcessView;

import java.util.List;

public interface SandboxProcessProvider {

    SandboxProviderOperationResult start(SandboxProviderRequestContext context, SandboxProcessStartRequest request);

    List<SandboxProviderProcessView> list(SandboxProviderRequestContext context, SandboxProcessListRequest request);

    SandboxProviderProcessView inspect(SandboxProviderRequestContext context, SandboxProcessInspectRequest request);

    SandboxProcessAttachment attach(SandboxProviderRequestContext context, SandboxProcessAttachRequest request);

    SandboxProviderOperationResult input(SandboxProviderRequestContext context, SandboxProcessInputRequest request);

    SandboxProviderOperationResult closeInput(SandboxProviderRequestContext context, SandboxProcessCloseInputRequest request);

    SandboxProviderOperationResult signal(SandboxProviderRequestContext context, SandboxProcessSignalRequest request);

    SandboxProviderOperationResult resize(SandboxProviderRequestContext context, SandboxProcessResizeRequest request);

    SandboxProviderOperationResult waitForExit(SandboxProviderRequestContext context, SandboxProcessWaitRequest request);

    SandboxProviderOperationResult kill(SandboxProviderRequestContext context, SandboxProcessKillRequest request);
}
