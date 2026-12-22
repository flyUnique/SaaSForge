package io.saasforge.sandbox.conformance;

import io.saasforge.sandbox.core.runtime.SandboxFilesystemDeniedException;
import io.saasforge.sandbox.core.runtime.SandboxInstanceStatus;
import io.saasforge.sandbox.core.runtime.SandboxLeaseLostException;
import io.saasforge.sandbox.core.runtime.SandboxOperationType;
import io.saasforge.sandbox.core.runtime.SandboxProtocolException;
import io.saasforge.sandbox.provider.SandboxFilesystemProvider;
import io.saasforge.sandbox.provider.SandboxLifecycleProvider;
import io.saasforge.sandbox.provider.SandboxNetworkProvider;
import io.saasforge.sandbox.provider.SandboxPreparedProviderBinding;
import io.saasforge.sandbox.provider.SandboxProcessProvider;
import io.saasforge.sandbox.provider.SandboxProvider;
import io.saasforge.sandbox.provider.SandboxProviderBinding;
import io.saasforge.sandbox.provider.SandboxProviderConformanceDeclaration;
import io.saasforge.sandbox.provider.SandboxProviderHealth;
import io.saasforge.sandbox.provider.SandboxProviderOperationResult;
import io.saasforge.sandbox.provider.SandboxProviderRequestContext;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxConnectProviderRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxCreateProviderRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxFileListRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxFileMkdirRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxFileMoveRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxFileReadRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxFileRemoveRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxFileStatRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxFileWatchRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxFileWriteRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxInspectProviderRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxKillProviderRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxPauseProviderRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxPortExposeRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxPortResolveRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxPortRevokeRequest;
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
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProviderListRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxRenewProviderRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxResumeProviderRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxSnapshotCreateRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxSnapshotRestoreRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxUsageReadRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxWorkspacePath;
import io.saasforge.sandbox.provider.SandboxProviderViews.SandboxFileEntry;
import io.saasforge.sandbox.provider.SandboxProviderViews.SandboxFileReadResult;
import io.saasforge.sandbox.provider.SandboxProviderViews.SandboxFileStat;
import io.saasforge.sandbox.provider.SandboxProviderViews.SandboxFileWatch;
import io.saasforge.sandbox.provider.SandboxProviderViews.SandboxPortLeaseView;
import io.saasforge.sandbox.provider.SandboxProviderViews.SandboxProcessAttachment;
import io.saasforge.sandbox.provider.SandboxProviderViews.SandboxProviderInstanceView;
import io.saasforge.sandbox.provider.SandboxProviderViews.SandboxProviderProcessView;
import io.saasforge.sandbox.provider.SandboxProviderViews.SandboxProviderSnapshotView;
import io.saasforge.sandbox.provider.SandboxProviderUsage;
import io.saasforge.sandbox.provider.SandboxSnapshotProvider;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;

public final class FakeSandboxProvider implements SandboxProvider, SandboxLifecycleProvider, SandboxProcessProvider,
        SandboxFilesystemProvider, SandboxNetworkProvider, SandboxSnapshotProvider {

    private final String providerCode;
    private final String protocolVersion;
    private final SandboxProviderConformanceDeclaration declaration;

    private FakeSandboxProvider(
            String providerCode,
            String protocolVersion,
            SandboxProviderConformanceDeclaration declaration
    ) {
        this.providerCode = providerCode;
        this.protocolVersion = protocolVersion;
        this.declaration = declaration;
    }

    public static SandboxProviderBinding completeBinding(String providerCode, String protocolVersion) {
        FakeSandboxProvider provider = new FakeSandboxProvider(
                providerCode,
                protocolVersion,
                SandboxProviderConformanceDeclaration.completeBaseline()
        );
        return new SandboxProviderBinding(providerCode, protocolVersion, provider, provider, provider, provider, provider, provider);
    }

    public static SandboxProviderBinding incompleteBinding(String providerCode, String protocolVersion) {
        FakeSandboxProvider provider = new FakeSandboxProvider(
                providerCode,
                protocolVersion,
                new SandboxProviderConformanceDeclaration(false, List.of(SandboxOperationType.SANDBOX_CREATE))
        );
        return new SandboxProviderBinding(providerCode, protocolVersion, provider, provider, provider, provider, provider, provider);
    }

    @Override
    public String providerCode() {
        return providerCode;
    }

    @Override
    public String protocolVersion() {
        return protocolVersion;
    }

    @Override
    public SandboxProviderConformanceDeclaration conformanceDeclaration() {
        return declaration;
    }

    @Override
    public SandboxPreparedProviderBinding prepareCreateBinding(
            io.saasforge.sandbox.provider.SandboxProviderPreparationContext context,
            SandboxCreateProviderRequest request
    ) {
        return new SandboxPreparedProviderBinding(
                providerCode,
                protocolVersion,
                "json",
                ("{\"sandboxId\":\"" + context.sandboxId() + "\"}").getBytes(StandardCharsets.UTF_8),
                "sha256:" + "a".repeat(64),
                "scope-tag-" + context.sandboxId()
        , java.util.Set.of());
    }

    @Override
    public SandboxProviderHealth health(SandboxProviderRequestContext context) {
        return new SandboxProviderHealth(true, "healthy");
    }

    @Override
    public SandboxProviderOperationResult usage(SandboxProviderRequestContext context, SandboxUsageReadRequest request) {
        return completed(new SandboxProviderUsage(Map.of("sandbox", 1L), Map.of("provider", providerCode)));
    }

    @Override
    public SandboxProviderOperationResult create(SandboxProviderRequestContext context, SandboxCreateProviderRequest request) {
        return completed(instanceView(context));
    }

    @Override
    public SandboxProviderOperationResult inspect(SandboxProviderRequestContext context, SandboxInspectProviderRequest request) {
        return completed(instanceView(context));
    }

    @Override
    public SandboxProviderOperationResult connect(SandboxProviderRequestContext context, SandboxConnectProviderRequest request) {
        return completed(instanceView(context));
    }

    @Override
    public SandboxProviderOperationResult renew(SandboxProviderRequestContext context, SandboxRenewProviderRequest request) {
        return accepted();
    }

    @Override
    public SandboxProviderOperationResult pause(SandboxProviderRequestContext context, SandboxPauseProviderRequest request) {
        return accepted();
    }

    @Override
    public SandboxProviderOperationResult resume(SandboxProviderRequestContext context, SandboxResumeProviderRequest request) {
        return accepted();
    }

    @Override
    public SandboxProviderOperationResult kill(SandboxProviderRequestContext context, SandboxKillProviderRequest request) {
        return accepted();
    }

    @Override
    public List<SandboxProviderInstanceView> list(SandboxProviderRequestContext context, SandboxProviderListRequest request) {
        return request.selectors().stream()
                .map(selector -> new SandboxProviderInstanceView(
                        selector.logicalSandboxId(),
                        selector.providerInstanceReference()
                                .orElseGet(() -> new io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProviderInstanceReference(
                                        "provider-recovered-" + selector.logicalSandboxId()
                                )),
                        selector.providerScopeTag(),
                        SandboxInstanceStatus.RUNNING,
                        selector.resourceAttempt()
                ))
                .toList();
    }

    @Override
    public SandboxProviderOperationResult start(SandboxProviderRequestContext context, SandboxProcessStartRequest request) {
        return completed(new SandboxProviderProcessView(request.processId(), "provider-process-1", "RUNNING"));
    }

    @Override
    public List<SandboxProviderProcessView> list(SandboxProviderRequestContext context, SandboxProcessListRequest request) {
        return List.of(new SandboxProviderProcessView(8001L, "provider-process-1", "RUNNING"));
    }

    @Override
    public SandboxProviderProcessView inspect(SandboxProviderRequestContext context, SandboxProcessInspectRequest request) {
        return new SandboxProviderProcessView(request.processId(), "provider-process-1", "RUNNING");
    }

    @Override
    public SandboxProcessAttachment attach(SandboxProviderRequestContext context, SandboxProcessAttachRequest request) {
        return new SandboxProcessAttachment(request.processId(), true);
    }

    @Override
    public SandboxProviderOperationResult input(SandboxProviderRequestContext context, SandboxProcessInputRequest request) {
        return accepted();
    }

    @Override
    public SandboxProviderOperationResult closeInput(SandboxProviderRequestContext context, SandboxProcessCloseInputRequest request) {
        return accepted();
    }

    @Override
    public SandboxProviderOperationResult signal(SandboxProviderRequestContext context, SandboxProcessSignalRequest request) {
        return accepted();
    }

    @Override
    public SandboxProviderOperationResult resize(SandboxProviderRequestContext context, SandboxProcessResizeRequest request) {
        return accepted();
    }

    @Override
    public SandboxProviderOperationResult waitForExit(SandboxProviderRequestContext context, SandboxProcessWaitRequest request) {
        return accepted();
    }

    @Override
    public SandboxProviderOperationResult kill(SandboxProviderRequestContext context, SandboxProcessKillRequest request) {
        return accepted();
    }

    @Override
    public SandboxFileStat stat(SandboxProviderRequestContext context, SandboxFileStatRequest request) {
        requireSafePath(request.path());
        return new SandboxFileStat(request.path(), false, 12L, "sha256:" + "b".repeat(64));
    }

    @Override
    public SandboxFileReadResult read(SandboxProviderRequestContext context, SandboxFileReadRequest request) {
        if (!context.scope().equals(new io.saasforge.sandbox.core.scope.SandboxRuntimeScope(10L, 2L))) {
            throw new SandboxLeaseLostException("scope mismatch");
        }
        requireSafePath(request.path());
        return new SandboxFileReadResult("hello".getBytes(StandardCharsets.UTF_8), 0L, true, "sha256:" + "c".repeat(64));
    }

    @Override
    public SandboxProviderOperationResult write(SandboxProviderRequestContext context, SandboxFileWriteRequest request) {
        requireSafePath(request.path());
        return accepted();
    }

    @Override
    public SandboxProviderOperationResult mkdir(SandboxProviderRequestContext context, SandboxFileMkdirRequest request) {
        requireSafePath(request.path());
        return accepted();
    }

    @Override
    public List<SandboxFileEntry> list(SandboxProviderRequestContext context, SandboxFileListRequest request) {
        requireSafePath(request.path());
        return List.of(new SandboxFileEntry(request.path(), false, 12L));
    }

    @Override
    public SandboxProviderOperationResult move(SandboxProviderRequestContext context, SandboxFileMoveRequest request) {
        requireSafePath(request.source());
        requireSafePath(request.target());
        return accepted();
    }

    @Override
    public SandboxProviderOperationResult remove(SandboxProviderRequestContext context, SandboxFileRemoveRequest request) {
        requireSafePath(request.path());
        return accepted();
    }

    @Override
    public SandboxProviderOperationResult watch(SandboxProviderRequestContext context, SandboxFileWatchRequest request) {
        requireSafePath(request.path());
        return completed(new SandboxFileWatch(request.path(), "watch-1", 0, true, false, List.of()));
    }

    @Override
    public SandboxProviderOperationResult expose(SandboxProviderRequestContext context, SandboxPortExposeRequest request) {
        return completed(new SandboxPortLeaseView("lease-1", request.port(), Instant.parse("2026-08-25T10:10:00Z")));
    }

    @Override
    public SandboxPortLeaseView resolve(SandboxProviderRequestContext context, SandboxPortResolveRequest request) {
        return new SandboxPortLeaseView(request.leaseId(), 8080, Instant.parse("2026-08-25T10:10:00Z"));
    }

    @Override
    public SandboxProviderOperationResult request(SandboxProviderRequestContext context,
            io.saasforge.sandbox.provider.SandboxPortHttpRequest request) {
        return completed(new io.saasforge.sandbox.provider.SandboxPortHttpResponse(200, Map.of(), new byte[0]));
    }

    @Override
    public SandboxProviderOperationResult revoke(SandboxProviderRequestContext context, SandboxPortRevokeRequest request) {
        return accepted();
    }

    @Override
    public SandboxProviderOperationResult create(SandboxProviderRequestContext context, SandboxSnapshotCreateRequest request) {
        return completed(new SandboxProviderSnapshotView(3001L, "snapshot-1", "sha256:" + "d".repeat(64)));
    }

    @Override
    public SandboxProviderOperationResult restore(SandboxProviderRequestContext context, SandboxSnapshotRestoreRequest request) {
        return completed(instanceView(context));
    }

    private SandboxProviderInstanceView instanceView(SandboxProviderRequestContext context) {
        return new SandboxProviderInstanceView(
                context.operationIdentity().sandboxId(),
                new io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProviderInstanceReference("provider-instance-1"),
                "scope-tag-" + context.operationIdentity().sandboxId(),
                SandboxInstanceStatus.RUNNING
        );
    }

    private SandboxProviderOperationResult completed(io.saasforge.sandbox.provider.SandboxProviderResultPayload payload) {
        return new SandboxProviderOperationResult.Completed(
                payload,
                new io.saasforge.sandbox.provider.SandboxProviderReceipt("receipt-1", Instant.parse("2026-08-25T10:00:01Z")),
                new io.saasforge.sandbox.provider.SandboxProviderSessionUpdate.Unchanged()
        );
    }

    private SandboxProviderOperationResult accepted() {
        return new SandboxProviderOperationResult.Accepted(
                new io.saasforge.sandbox.provider.SandboxProviderReceipt("receipt-1", Instant.parse("2026-08-25T10:00:01Z")),
                new io.saasforge.sandbox.provider.SandboxProviderSessionUpdate.Unchanged()
        );
    }

    private void requireSafePath(SandboxWorkspacePath path) {
        if (path.value().contains("..")) {
            throw new SandboxFilesystemDeniedException("path escapes workspace");
        }
    }
}
