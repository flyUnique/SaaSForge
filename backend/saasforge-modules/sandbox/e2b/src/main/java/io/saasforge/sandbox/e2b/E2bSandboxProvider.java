package io.saasforge.sandbox.e2b;

import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.sandbox.port.SandboxProviderCredentialPort;
import io.saasforge.sandbox.port.SandboxProviderCredentialReference;
import io.saasforge.sandbox.provider.SandboxFilesystemProvider;
import io.saasforge.sandbox.provider.SandboxLifecycleProvider;
import io.saasforge.sandbox.provider.SandboxNetworkProvider;
import io.saasforge.sandbox.provider.SandboxPortHttpRequest;
import io.saasforge.sandbox.provider.SandboxPreparedProviderBinding;
import io.saasforge.sandbox.provider.SandboxProcessProvider;
import io.saasforge.sandbox.provider.SandboxProvider;
import io.saasforge.sandbox.provider.SandboxProviderConformanceDeclaration;
import io.saasforge.sandbox.provider.SandboxProviderHealth;
import io.saasforge.sandbox.provider.SandboxProviderOperationResult;
import io.saasforge.sandbox.provider.SandboxProviderEffectRecorder;
import io.saasforge.sandbox.provider.SandboxProviderOperationIdentity;
import io.saasforge.sandbox.provider.SandboxProviderPreparationContext;
import io.saasforge.sandbox.provider.SandboxProviderRequestContext;
import io.saasforge.sandbox.provider.SandboxProviderRouteValidationContext;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProviderRequest;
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
import io.saasforge.sandbox.provider.SandboxProviderViews.SandboxFileEntry;
import io.saasforge.sandbox.provider.SandboxProviderViews.SandboxFileReadResult;
import io.saasforge.sandbox.provider.SandboxProviderViews.SandboxFileStat;
import io.saasforge.sandbox.provider.SandboxProviderViews.SandboxPortLeaseView;
import io.saasforge.sandbox.provider.SandboxProviderViews.SandboxProcessAttachment;
import io.saasforge.sandbox.provider.SandboxProviderViews.SandboxProviderInstanceView;
import io.saasforge.sandbox.provider.SandboxProviderViews.SandboxProviderProcessView;
import io.saasforge.sandbox.provider.SandboxSnapshotProvider;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

public final class E2bSandboxProvider implements SandboxProvider,
        SandboxLifecycleProvider,
        SandboxProcessProvider,
        SandboxFilesystemProvider,
        SandboxNetworkProvider,
        SandboxSnapshotProvider {

    private final E2bSandboxClient client;
    private final E2bSandboxProperties properties;
    private final E2bProviderBindingCodec bindingCodec;
    private final SandboxProviderCredentialPort credentialPort;

    public E2bSandboxProvider(
            E2bSandboxClient client,
            E2bSandboxProperties properties,
            E2bProviderBindingCodec bindingCodec,
            SandboxProviderCredentialPort credentialPort
    ) {
        this.client = Objects.requireNonNull(client, "client must not be null");
        this.properties = Objects.requireNonNull(properties, "properties must not be null");
        this.bindingCodec = Objects.requireNonNull(bindingCodec, "bindingCodec must not be null");
        this.credentialPort = Objects.requireNonNull(credentialPort, "credentialPort must not be null");
        this.properties.validate();
    }

    @Override
    public String providerCode() {
        return properties.getProviderCode();
    }

    @Override
    public String protocolVersion() {
        return properties.getProtocolVersion();
    }

    @Override
    public SandboxProviderConformanceDeclaration conformanceDeclaration() {
        return SandboxProviderConformanceDeclaration.completeBaseline();
    }

    @Override
    public SandboxPreparedProviderBinding prepareCreateBinding(
            SandboxProviderPreparationContext context,
            SandboxCreateProviderRequest request
    ) {
        return client.prepareCreateBinding(context, request);
    }

    @Override
    public SandboxProviderHealth health(SandboxProviderRequestContext context) {
        return client.health(context);
    }

    @Override
    public List<SandboxProvider.RouteField> routeFields() {
        return List.of(
                new SandboxProvider.RouteField("controlBaseUri", "E2B Control Base URI", true),
                new SandboxProvider.RouteField("apiKeyReference", "E2B API Key Reference", true),
                new SandboxProvider.RouteField("templateId", "E2B Template ID", true)
        );
    }

    @Override
    public String initialRouteSnapshot() { return client.initialRouteSnapshot(); }

    @Override
    public void validateRouteConfiguration(SandboxProviderRouteValidationContext context, String snapshot) {
        requireAllowedRouteScope(context.routeScope());
        client.validateRouteConfiguration(snapshot);
        E2bProviderBindingCodec.ValidatedRoute route = bindingCodec.validatedRoute(snapshot);
        credentialPort.validateReference(
                context.routeScope(),
                context.routeScope() == MetadataScope.APP ? context.sourceAppId() : null,
                providerCode(),
                new SandboxProviderCredentialReference(route.apiKeyReference()),
                "e2b-control"
        );
    }

    @Override
    public SandboxProviderHealth testConnection(SandboxRuntimeScope scope, String snapshot) {
        return client.testConnection(scope, snapshot);
    }

    @Override
    public SandboxProviderHealth testConnection(
            io.saasforge.sandbox.port.SandboxProviderCredentialPort.Candidate candidate) {
        return client.testConnection(candidate);
    }

    @Override
    public SandboxProviderOperationResult usage(SandboxProviderRequestContext context, SandboxUsageReadRequest request) {
        return client.usage(context, request);
    }

    @Override
    public SandboxProviderOperationResult request(SandboxProviderRequestContext context, SandboxPortHttpRequest request) {
        return client.request(context, request);
    }

    @Override
    public SandboxProviderOperationResult create(SandboxProviderRequestContext context, SandboxCreateProviderRequest request) {
        return client.create(context, request);
    }

    @Override
    public SandboxProviderOperationResult reconcileCreate(
            SandboxProviderRequestContext context, SandboxCreateProviderRequest request) {
        return client.reconcileCreate(context, request);
    }

    @Override
    public Optional<SandboxProviderOperationResult> reconcileControl(SandboxProviderRequestContext context,
            SandboxProviderRequest request, Instant originalRequestedAt) {
        return client.reconcileControl(context, request, originalRequestedAt);
    }

    @Override
    public SandboxProviderOperationResult inspect(SandboxProviderRequestContext context, SandboxInspectProviderRequest request) {
        return client.inspect(context, request);
    }

    @Override
    public SandboxProviderOperationResult connect(SandboxProviderRequestContext context, SandboxConnectProviderRequest request) {
        return client.connect(context, request);
    }

    @Override
    public SandboxProviderOperationResult renew(SandboxProviderRequestContext context, SandboxRenewProviderRequest request) {
        return client.renew(context, request);
    }

    @Override
    public SandboxProviderOperationResult pause(SandboxProviderRequestContext context, SandboxPauseProviderRequest request) {
        return client.pause(context, request);
    }

    @Override
    public SandboxProviderOperationResult resume(SandboxProviderRequestContext context, SandboxResumeProviderRequest request) {
        return client.resume(context, request);
    }

    @Override
    public SandboxProviderOperationResult kill(SandboxProviderRequestContext context, SandboxKillProviderRequest request) {
        return client.kill(context, request);
    }

    @Override
    public List<SandboxProviderInstanceView> list(SandboxProviderRequestContext context, SandboxProviderListRequest request) {
        return client.list(context, request);
    }

    @Override
    public SandboxProviderOperationResult start(SandboxProviderRequestContext context, SandboxProcessStartRequest request) {
        return client.start(context, request);
    }

    @Override
    public List<SandboxProviderProcessView> list(SandboxProviderRequestContext context, SandboxProcessListRequest request) {
        return client.list(context, request);
    }

    @Override
    public SandboxProviderProcessView inspect(SandboxProviderRequestContext context, SandboxProcessInspectRequest request) {
        return client.inspect(context, request);
    }

    @Override
    public SandboxProcessAttachment attach(SandboxProviderRequestContext context, SandboxProcessAttachRequest request) {
        return client.attach(context, request);
    }

    @Override
    public SandboxProviderOperationResult input(SandboxProviderRequestContext context, SandboxProcessInputRequest request) {
        return client.input(context, request);
    }

    @Override
    public SandboxProviderOperationResult closeInput(SandboxProviderRequestContext context, SandboxProcessCloseInputRequest request) {
        return client.closeInput(context, request);
    }

    @Override
    public SandboxProviderOperationResult signal(SandboxProviderRequestContext context, SandboxProcessSignalRequest request) {
        return client.signal(context, request);
    }

    @Override
    public SandboxProviderOperationResult resize(SandboxProviderRequestContext context, SandboxProcessResizeRequest request) {
        return client.resize(context, request);
    }

    @Override
    public SandboxProviderOperationResult waitForExit(SandboxProviderRequestContext context, SandboxProcessWaitRequest request) {
        return client.waitForExit(context, request);
    }

    @Override
    public SandboxProviderOperationResult kill(SandboxProviderRequestContext context, SandboxProcessKillRequest request) {
        return client.kill(context, request);
    }

    @Override
    public SandboxFileStat stat(SandboxProviderRequestContext context, SandboxFileStatRequest request) {
        return client.stat(context, request);
    }

    @Override
    public SandboxFileReadResult read(SandboxProviderRequestContext context, SandboxFileReadRequest request) {
        return client.read(context, request);
    }

    @Override
    public SandboxProviderOperationResult write(SandboxProviderRequestContext context, SandboxFileWriteRequest request) {
        return client.write(context, request);
    }

    @Override
    public Optional<SandboxProviderOperationResult.Completed> recoverConfirmedWrite(SandboxProviderOperationIdentity operation,
            SandboxFileWriteRequest request, SandboxProviderEffectRecorder effects) {
        return client.recoverConfirmedWrite(operation, request, effects);
    }

    @Override
    public SandboxProviderOperationResult mkdir(SandboxProviderRequestContext context, SandboxFileMkdirRequest request) {
        return client.mkdir(context, request);
    }

    @Override
    public List<SandboxFileEntry> list(SandboxProviderRequestContext context, SandboxFileListRequest request) {
        return client.list(context, request);
    }

    @Override
    public SandboxProviderOperationResult move(SandboxProviderRequestContext context, SandboxFileMoveRequest request) {
        return client.move(context, request);
    }

    @Override
    public SandboxProviderOperationResult remove(SandboxProviderRequestContext context, SandboxFileRemoveRequest request) {
        return client.remove(context, request);
    }

    @Override
    public SandboxProviderOperationResult watch(SandboxProviderRequestContext context, SandboxFileWatchRequest request) {
        return client.watch(context, request);
    }

    @Override
    public SandboxProviderOperationResult expose(SandboxProviderRequestContext context, SandboxPortExposeRequest request) {
        return client.expose(context, request);
    }

    @Override
    public SandboxPortLeaseView resolve(SandboxProviderRequestContext context, SandboxPortResolveRequest request) {
        return client.resolve(context, request);
    }

    @Override
    public SandboxProviderOperationResult revoke(SandboxProviderRequestContext context, SandboxPortRevokeRequest request) {
        return client.revoke(context, request);
    }

    @Override
    public SandboxProviderOperationResult create(SandboxProviderRequestContext context, SandboxSnapshotCreateRequest request) {
        return client.create(context, request);
    }

    @Override
    public SandboxProviderOperationResult restore(SandboxProviderRequestContext context, SandboxSnapshotRestoreRequest request) {
        return client.restore(context, request);
    }
}
