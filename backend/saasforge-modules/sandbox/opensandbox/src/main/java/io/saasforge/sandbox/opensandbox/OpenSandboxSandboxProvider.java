package io.saasforge.sandbox.opensandbox;

import com.alibaba.opensandbox.sandbox.domain.exceptions.SandboxApiException;
import com.alibaba.opensandbox.sandbox.domain.exceptions.SnapshotFailedException;
import io.saasforge.sandbox.core.runtime.SandboxError;
import io.saasforge.sandbox.core.runtime.SandboxErrorCategory;
import io.saasforge.sandbox.core.runtime.SandboxInstanceStatus;
import io.saasforge.sandbox.core.runtime.SandboxLeaseLostException;
import io.saasforge.sandbox.core.runtime.SandboxOperationType;
import io.saasforge.sandbox.core.runtime.SandboxProtocolException;
import io.saasforge.sandbox.core.runtime.SandboxProviderEffectPhase;
import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.sandbox.opensandbox.OpenSandboxProviderBindingCodec.OpenSandboxBinding;
import io.saasforge.sandbox.opensandbox.OpenSandboxSessionMaterialCodec.OpenSandboxSessionMaterial;
import io.saasforge.sandbox.port.SandboxProviderCredentialPort;
import io.saasforge.sandbox.port.SandboxProviderCredentialReference;
import io.saasforge.sandbox.provider.SandboxContentDigests;
import io.saasforge.sandbox.provider.SandboxFilesystemProvider;
import io.saasforge.sandbox.provider.SandboxLifecycleProvider;
import io.saasforge.sandbox.provider.SandboxNetworkProvider;
import io.saasforge.sandbox.provider.SandboxPreparedProviderBinding;
import io.saasforge.sandbox.provider.SandboxProcessProvider;
import io.saasforge.sandbox.provider.SandboxProvider;
import io.saasforge.sandbox.provider.SandboxProviderConformanceDeclaration;
import io.saasforge.sandbox.provider.SandboxProviderEffectState;
import io.saasforge.sandbox.provider.SandboxProviderHealth;
import io.saasforge.sandbox.provider.SandboxProviderOperationResult;
import io.saasforge.sandbox.provider.SandboxProviderPreparationContext;
import io.saasforge.sandbox.provider.SandboxProviderReceipt;
import io.saasforge.sandbox.provider.SandboxProviderRequestContext;
import io.saasforge.sandbox.provider.SandboxProviderRouteValidationContext;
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
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProviderInstanceReference;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProviderInstanceSelector;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProviderPortTarget;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProviderListRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProviderRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProviderSnapshotReference;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxRenewProviderRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxResumeProviderRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxSnapshotCreateRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxSnapshotRestoreRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxUsageReadRequest;
import io.saasforge.sandbox.provider.SandboxProviderResourceAttempt;
import io.saasforge.sandbox.provider.SandboxProviderResourceAttemptKind;
import io.saasforge.sandbox.provider.SandboxProviderResultPayload;
import io.saasforge.sandbox.provider.SandboxProviderSessionMaterial;
import io.saasforge.sandbox.provider.SandboxProviderSessionUpdate;
import io.saasforge.sandbox.provider.SandboxProviderUsage;
import io.saasforge.sandbox.provider.SandboxProviderViews.SandboxFileEntry;
import io.saasforge.sandbox.provider.SandboxProviderViews.SandboxFileReadResult;
import io.saasforge.sandbox.provider.SandboxProviderViews.SandboxFileStat;
import io.saasforge.sandbox.provider.SandboxProviderViews.SandboxPortLeaseView;
import io.saasforge.sandbox.provider.SandboxProviderViews.SandboxProcessAttachment;
import io.saasforge.sandbox.provider.SandboxProviderViews.SandboxProviderInstanceView;
import io.saasforge.sandbox.provider.SandboxProviderViews.SandboxProviderProcessView;
import io.saasforge.sandbox.provider.SandboxProviderViews.SandboxProviderSnapshotView;
import io.saasforge.sandbox.provider.SandboxRouteConfiguration;
import io.saasforge.sandbox.provider.SandboxSnapshotProvider;
import io.saasforge.sandbox.sessionruntime.SandboxFunctionRuntimeClient;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

public final class OpenSandboxSandboxProvider implements SandboxProvider,
        SandboxLifecycleProvider,
        SandboxProcessProvider,
        SandboxFilesystemProvider,
        SandboxNetworkProvider,
        SandboxSnapshotProvider {

    public static final Set<String> ROUTE_FIELDS = Set.of(
            "apiBaseUri",
            "authMode",
            "credentialRef",
            "runtimeProfile",
            "runtimeImageDigest",
            "runtimePort",
            "namespace");

    private final OpenSandboxProviderBindingCodec bindingCodec;
    private final OpenSandboxMetadataTagCodec metadataTagCodec;
    private final OpenSandboxSdkAdapter sdk;
    private final OpenSandboxRuntimeEndpointResolver endpointResolver;
    private final OpenSandboxSessionMaterialCodec sessionCodec;
    private final SandboxFunctionRuntimeClient runtime;
    private final OpenSandboxErrorMapper errorMapper;
    private final OpenSandboxSnapshotReferenceCodec snapshotReferenceCodec;
    private final Clock clock;
    private final Optional<SandboxProviderCredentialPort> credentialPort;

    public OpenSandboxSandboxProvider(
            OpenSandboxProviderBindingCodec bindingCodec,
            OpenSandboxMetadataTagCodec metadataTagCodec,
            OpenSandboxSdkAdapter sdk,
            OpenSandboxRuntimeEndpointResolver endpointResolver,
            OpenSandboxSessionMaterialCodec sessionCodec,
            SandboxFunctionRuntimeClient runtime,
            Optional<SandboxProviderCredentialPort> credentialPort,
            Clock clock
    ) {
        this.bindingCodec = Objects.requireNonNull(bindingCodec, "bindingCodec must not be null");
        this.metadataTagCodec = Objects.requireNonNull(metadataTagCodec, "metadataTagCodec must not be null");
        this.sdk = Objects.requireNonNull(sdk, "sdk must not be null");
        this.endpointResolver = Objects.requireNonNull(endpointResolver, "endpointResolver must not be null");
        this.sessionCodec = Objects.requireNonNull(sessionCodec, "sessionCodec must not be null");
        this.runtime = Objects.requireNonNull(runtime, "runtime must not be null");
        this.credentialPort = Objects.requireNonNull(credentialPort, "credentialPort must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
        this.errorMapper = new OpenSandboxErrorMapper();
        this.snapshotReferenceCodec = new OpenSandboxSnapshotReferenceCodec();
    }

    @Override
    public String providerCode() {
        return OpenSandboxProviderBindingCodec.PROVIDER_CODE;
    }

    @Override
    public String protocolVersion() {
        return OpenSandboxProviderBindingCodec.PROTOCOL_VERSION;
    }

    @Override
    public SandboxProviderConformanceDeclaration conformanceDeclaration() {
        return SandboxProviderConformanceDeclaration.completeBaseline();
    }

    @Override
    public List<RouteField> routeFields() {
        return List.of(
                new RouteField("apiBaseUri", "OpenSandbox Server URL", true),
                new RouteField("authMode", "控制面鉴权方式", true, List.of("NONE", "API_KEY")),
                new RouteField("credentialRef", "API Key 凭据引用（API_KEY 时必填）", false),
                new RouteField("runtimeProfile", "Runtime Profile", true),
                new RouteField("runtimeImageDigest", "Runtime 镜像摘要", true),
                new RouteField("runtimePort", "Runtime 端口", true),
                new RouteField("namespace", "Runtime Namespace", true));
    }

    @Override
    public String initialRouteSnapshot() {
        return "{\"authMode\":\"NONE\"}";
    }

    @Override
    public void validateRouteConfiguration(
            SandboxProviderRouteValidationContext context,
            String routeSnapshot
    ) {
        requireAllowedRouteScope(context.routeScope());
        OpenSandboxProviderBindingCodec.OpenSandboxRoute route = bindingCodec.validateRoute(
                SandboxRouteConfiguration.parse(routeSnapshot, ROUTE_FIELDS, false));
        if (route.authMode() == OpenSandboxControlAuthMode.API_KEY) {
            credentialPort.orElseThrow(() -> new IllegalStateException(
                    "OpenSandbox API_KEY mode requires a Provider credential port"
            )).validateReference(
                    context.routeScope(),
                    context.routeScope() == MetadataScope.APP ? context.sourceAppId() : null,
                    providerCode(),
                    new SandboxProviderCredentialReference(route.credentialReference()),
                    "opensandbox-control"
            );
        }
    }

    @Override
    public SandboxProviderHealth testConnection(SandboxProviderCredentialPort.Candidate candidate) {
        try {
            var route = bindingCodec.validateRoute(SandboxRouteConfiguration.parse(candidate.snapshot(), ROUTE_FIELDS, false));
            sdk.probe(candidate, route);
            return new SandboxProviderHealth(true, "OpenSandbox lifecycle API is reachable");
        } catch (RuntimeException exception) {
            return new SandboxProviderHealth(false, "OpenSandbox lifecycle API is unavailable");
        }
    }

    @Override
    public SandboxPreparedProviderBinding prepareCreateBinding(
            SandboxProviderPreparationContext context,
            SandboxCreateProviderRequest request
    ) {
        Map<String, String> route = SandboxRouteConfiguration.parse(
                context.providerRouteSnapshot(), ROUTE_FIELDS, true);
        return bindingCodec.prepare(context, request, route);
    }

    @Override
    public SandboxProviderHealth health(SandboxProviderRequestContext context) {
        try {
            OpenSandboxBinding binding = binding(context);
            OpenSandboxSessionMaterial material = session(context, binding);
            sdk.inspect(context, binding, material.openSandboxId());
            return runtime.health(
                    context.scope(),
                    context.preparedBinding(),
                    new OpenSandboxRuntimeTransport(material));
        } catch (RuntimeException exception) {
            return new SandboxProviderHealth(false, "OpenSandbox lifecycle or session runtime is not healthy");
        }
    }

    @Override
    public SandboxProviderOperationResult usage(SandboxProviderRequestContext context, SandboxUsageReadRequest request) {
        return data(context, request);
    }

    @Override
    public SandboxProviderOperationResult create(SandboxProviderRequestContext context, SandboxCreateProviderRequest request) {
        return create(context, request, false);
    }

    @Override
    public SandboxProviderOperationResult reconcileCreate(
            SandboxProviderRequestContext context, SandboxCreateProviderRequest request) {
        return create(context, request, true);
    }

    private SandboxProviderOperationResult create(
            SandboxProviderRequestContext context, SandboxCreateProviderRequest request, boolean recoveryOnly) {
        requireOperation(context, SandboxOperationType.SANDBOX_CREATE);
        OpenSandboxBinding binding = binding(context);
        String attemptTag = metadataTagCodec.attemptTag(
                context.scope(),
                context.operationIdentity().sandboxId(),
                context.operationIdentity().operationId(),
                context.operationIdentity().canonicalRequestDigest());
        Map<String, String> metadata = metadataTagCodec.metadata(
                context.preparedBinding().providerScopeTag(),
                attemptTag,
                context.operationIdentity().canonicalRequestDigest(),
                context.preparedBinding().digest(),
                binding.runtimeImageDigest(),
                binding.namespace());
        String runtimeToken = binding.runtimeBearerToken();
        OpenSandboxSdkAdapter.CreateSpec spec = new OpenSandboxSdkAdapter.CreateSpec(
                metadata,
                request.ttl(),
                runtimeToken);

        OpenSandboxSdkAdapter.RemoteSandbox remote;
        SandboxProviderEffectState state = context.effectRecorder().current();
        if (recoveryOnly || state.phase() != SandboxProviderEffectPhase.NOT_STARTED) {
            if (state.phase() == SandboxProviderEffectPhase.COMPLETE
                    || state.phase() == SandboxProviderEffectPhase.CLEANUP_PENDING) {
                return unknown(errorMapper.map(new IllegalStateException("OpenSandbox create cleanup requires reconciliation"), true));
            }
            Optional<OpenSandboxSdkAdapter.RemoteSandbox> reconciled;
            try {
                reconciled = sdk.reconcileCreate(context, binding, metadata);
            } catch (RuntimeException exception) {
                return unknown(errorMapper.map(exception, true));
            }
            if (reconciled.isEmpty()) {
                return unknown(errorMapper.map(new IllegalStateException("OpenSandbox create not found"), true));
            }
            remote = reconciled.orElseThrow();
            if (state.phase() != SandboxProviderEffectPhase.RECONCILING
                    && state.phase() != SandboxProviderEffectPhase.CONTROL_PLANE_CONFIRMED) {
                context.effectRecorder().advance(state.version(), SandboxProviderEffectPhase.RECONCILING,
                        state.providerReferenceDigest());
            }
            confirmControl(context, remote.id());
        } else {
            beginControl(context, context.preparedBinding().digest());
            try {
                remote = sdk.create(context, binding, spec);
            } catch (RuntimeException exception) {
                return unknown(errorMapper.map(exception, true));
            }
            confirmControl(context, remote.id());
        }

        OpenSandboxSessionMaterial material = resolveMaterial(context, binding, remote, runtimeToken, 1L);
        SandboxProviderOperationResult result = runtime.execute(
                context,
                request,
                new OpenSandboxRuntimeTransport(material));
        if (result instanceof SandboxProviderOperationResult.Completed completed) {
            closeUpdate(completed.sessionUpdate());
            return new SandboxProviderOperationResult.Completed(
                    instanceView(
                            context,
                            remote,
                            Optional.of(context.issuedAt().plus(request.ttl())),
                            createAttempt(context)),
                    completed.receipt(),
                    new SandboxProviderSessionUpdate.Replace(sessionCodec.encode(material)));
        }
        if (result instanceof SandboxProviderOperationResult.Rejected) {
            cleanupCreatedSandbox(context, binding, remote.id());
        }
        return result;
    }

    @Override
    public Optional<SandboxProviderOperationResult> reconcileControl(SandboxProviderRequestContext context,
            SandboxProviderRequest request, Instant originalRequestedAt) {
        SandboxProviderInstanceReference instance = switch (request) {
            case SandboxKillProviderRequest kill -> kill.instance();
            case SandboxPauseProviderRequest pause -> pause.instance();
            case SandboxRenewProviderRequest renew -> renew.instance();
            case SandboxConnectProviderRequest connect -> connect.instance();
            case SandboxResumeProviderRequest resume -> resume.instance();
            case SandboxSnapshotCreateRequest snapshot -> snapshot.instance();
            default -> null;
        };
        if (instance == null) return Optional.empty();
        SandboxProviderOperationResult unknown = unknown(new SandboxError(
                "SANDBOX_OPENSANDBOX_RECOVERY_UNCONFIRMED", SandboxErrorCategory.ACCEPTANCE_UNKNOWN,
                "OpenSandbox has not proven the original control and runtime result", false));
        if (request instanceof SandboxSnapshotCreateRequest) return Optional.of(unknown);
        OpenSandboxBinding binding = binding(context);
        OpenSandboxSessionMaterial material = boundSession(context, binding);
        if (!instance.value().equals(material.openSandboxId())
                || !digest(instance.value()).equals(context.effectRecorder().current().providerReferenceDigest())) {
            return Optional.of(unknown);
        }
        OpenSandboxSdkAdapter.RemoteSandbox remote;
        try {
            remote = sdk.inspect(context, binding, instance.value());
        } catch (RuntimeException exception) {
            if (request instanceof SandboxKillProviderRequest && isPhysicalSandboxAbsent(exception)) {
                confirmReadback(context, instance.value());
                return Optional.of(new SandboxProviderOperationResult.Completed(
                        new SandboxProviderResultPayload.Empty(), readbackReceipt(context),
                        new SandboxProviderSessionUpdate.Clear()));
            }
            return Optional.of(unknown);
        }
        if (request instanceof SandboxPauseProviderRequest && instance.value().equals(remote.id())
                && context.preparedBinding().providerScopeTag().equals(remote.metadata().get("saasforge.scope"))
                && status(remote.state()) == SandboxInstanceStatus.PAUSED) {
            // The admitted control pause follows the completed runtime pause in the original operation.
            confirmReadback(context, instance.value());
            return Optional.of(new SandboxProviderOperationResult.Completed(
                    instanceView(context, remote, Optional.empty()), readbackReceipt(context),
                    new SandboxProviderSessionUpdate.Unchanged()));
        }
        return Optional.of(unknown);
    }

    private void confirmReadback(SandboxProviderRequestContext context, String instance) {
        if (context.effectRecorder().current().phase() != SandboxProviderEffectPhase.COMPLETE) {
            confirmControl(context, instance);
        }
    }

    private SandboxProviderReceipt readbackReceipt(SandboxProviderRequestContext context) {
        return new SandboxProviderReceipt("opensandbox-control-readback-" + context.operationIdentity().operationId(),
                clock.instant());
    }

    @Override
    public SandboxProviderOperationResult inspect(SandboxProviderRequestContext context, SandboxInspectProviderRequest request) {
        requireOperation(context, SandboxOperationType.SANDBOX_INSPECT);
        OpenSandboxBinding binding = binding(context);
        OpenSandboxSessionMaterial material = session(context, binding);
        OpenSandboxSdkAdapter.RemoteSandbox remote = sdk.inspect(context, binding, material.openSandboxId());
        SandboxProviderOperationResult result = runtime.execute(
                context, request, new OpenSandboxRuntimeTransport(material));
        return replaceInstancePayload(context, result, remote, material, false);
    }

    @Override
    public SandboxProviderOperationResult connect(SandboxProviderRequestContext context, SandboxConnectProviderRequest request) {
        requireOperation(context, SandboxOperationType.SANDBOX_CONNECT);
        OpenSandboxBinding binding = binding(context);
        OpenSandboxSessionMaterial material = session(context, binding);
        OpenSandboxSdkAdapter.RemoteSandbox remote = sdk.inspect(context, binding, material.openSandboxId());
        SandboxProviderOperationResult result = runtime.execute(
                context, request, new OpenSandboxRuntimeTransport(material));
        return replaceInstancePayload(context, result, remote, material, false);
    }

    @Override
    public SandboxProviderOperationResult renew(SandboxProviderRequestContext context, SandboxRenewProviderRequest request) {
        requireOperation(context, SandboxOperationType.SANDBOX_RENEW);
        OpenSandboxBinding binding = binding(context);
        OpenSandboxSessionMaterial old = session(context, binding);
        Duration logicalRemaining = Duration.between(clock.instant(), request.expiresAt());
        beginControl(context, digest(old.openSandboxId()));
        OpenSandboxSdkAdapter.RemoteSandbox remote;
        try {
            remote = sdk.renew(context, binding, old.openSandboxId(), logicalRemaining);
        } catch (RuntimeException exception) {
            return unknown(errorMapper.map(exception, true));
        }
        confirmControl(context, remote.id());
        OpenSandboxSessionMaterial material = resolveMaterial(
                context, binding, remote, old.runtimeBearerToken(), old.generation());
        SandboxProviderOperationResult result = runtime.execute(
                context, request, new OpenSandboxRuntimeTransport(material));
        return replaceInstancePayload(context, result, remote, material, true, Optional.of(request.expiresAt()));
    }

    @Override
    public SandboxProviderOperationResult pause(SandboxProviderRequestContext context, SandboxPauseProviderRequest request) {
        requireOperation(context, SandboxOperationType.SANDBOX_PAUSE);
        OpenSandboxBinding binding = binding(context);
        OpenSandboxSessionMaterial material = session(context, binding);
        SandboxProviderOperationResult runtimeResult = runtime.execute(
                context, request, new OpenSandboxRuntimeTransport(material));
        if (!(runtimeResult instanceof SandboxProviderOperationResult.Completed completed)) {
            return runtimeResult;
        }
        beginControl(context, digest(material.openSandboxId()));
        try {
            sdk.pause(context, binding, material.openSandboxId());
        } catch (RuntimeException exception) {
            closeUpdate(completed.sessionUpdate());
            return unknown(errorMapper.map(exception, true));
        }
        confirmControl(context, material.openSandboxId());
        OpenSandboxSdkAdapter.RemoteSandbox paused = new OpenSandboxSdkAdapter.RemoteSandbox(
                material.openSandboxId(), "Paused", material.hardExpiresAt(), binding.runtimeImageDigest(), Map.of());
        return replaceInstancePayload(context, runtimeResult, paused, material, false);
    }

    @Override
    public SandboxProviderOperationResult resume(SandboxProviderRequestContext context, SandboxResumeProviderRequest request) {
        requireOperation(context, SandboxOperationType.SANDBOX_RESUME);
        OpenSandboxBinding binding = binding(context);
        OpenSandboxSessionMaterial old = session(context, binding);
        beginControl(context, digest(old.openSandboxId()));
        try {
            sdk.resume(context, binding, old.openSandboxId());
        } catch (RuntimeException exception) {
            return unknown(errorMapper.map(exception, true));
        }
        confirmControl(context, old.openSandboxId());
        OpenSandboxSdkAdapter.RemoteSandbox remote = sdk.inspect(context, binding, old.openSandboxId());
        OpenSandboxSessionMaterial material = resolveMaterial(
                context, binding, remote, old.runtimeBearerToken(), old.generation());
        SandboxProviderOperationResult result = runtime.execute(
                context, request, new OpenSandboxRuntimeTransport(material));
        return replaceInstancePayload(context, result, remote, material, true);
    }

    @Override
    public SandboxProviderOperationResult kill(SandboxProviderRequestContext context, SandboxKillProviderRequest request) {
        requireOperation(context, SandboxOperationType.SANDBOX_KILL);
        OpenSandboxBinding binding = binding(context);
        OpenSandboxSessionMaterial material = boundSession(context, binding);
        SandboxProviderReceipt receipt = new SandboxProviderReceipt(
                "opensandbox-kill-" + context.operationIdentity().operationId(), clock.instant());
        // Runtime access may have expired while the control plane still owns the physical sandbox.
        if (material.accessExpiresAt().isAfter(context.deadline())) {
            SandboxProviderOperationResult result = runtime.execute(
                    context, request, new OpenSandboxRuntimeTransport(material));
            if (!(result instanceof SandboxProviderOperationResult.Completed completed)) {
                return result;
            }
            receipt = completed.receipt();
            closeUpdate(completed.sessionUpdate());
        }
        beginControl(context, digest(material.openSandboxId()));
        try {
            sdk.kill(context, binding, material.openSandboxId());
        } catch (RuntimeException exception) {
            if (!isPhysicalSandboxAbsent(exception)) {
                return unknown(errorMapper.map(exception, true));
            }
        }
        confirmControl(context, material.openSandboxId());
        return new SandboxProviderOperationResult.Completed(
                new SandboxProviderResultPayload.Empty(),
                receipt,
                new SandboxProviderSessionUpdate.Clear());
    }

    private static boolean isPhysicalSandboxAbsent(RuntimeException exception) {
        if (!(exception instanceof SandboxApiException api) || !Integer.valueOf(404).equals(api.getStatusCode())) {
            return false;
        }
        String code = api.getError().getCode();
        return "SANDBOX_NOT_FOUND".equals(code) || code.endsWith("::SANDBOX_NOT_FOUND");
    }

    @Override
    public List<SandboxProviderInstanceView> list(
            SandboxProviderRequestContext context,
            SandboxProviderListRequest request
    ) {
        requireOperation(context, SandboxOperationType.SANDBOX_LIST);
        OpenSandboxBinding binding = binding(context);
        List<SandboxProviderInstanceView> result = new ArrayList<>();
        for (SandboxProviderInstanceSelector selector : request.selectors()) {
            Map<String, String> requiredMetadata = selector.resourceAttempt()
                    .map(attempt -> metadataTagCodec.recoveryMetadata(
                            selector.providerScopeTag(),
                            metadataTagCodec.attemptTag(context.scope(), selector.logicalSandboxId(),
                                    attempt.operationId(), attempt.canonicalRequestDigest()),
                            attempt.canonicalRequestDigest(), context.preparedBinding().digest()))
                    .orElseGet(() -> Map.of("saasforge.scope", selector.providerScopeTag()));
            Optional<OpenSandboxSdkAdapter.RemoteSandbox> remote = selector.expectedReference()
                    .map(reference -> sdk.inspect(context, binding, reference.value()))
                    .filter(candidate -> candidate.id().equals(selector.expectedReference().orElseThrow().value()))
                    .filter(candidate -> candidate.metadata().entrySet().containsAll(requiredMetadata.entrySet()));
            if (remote.isEmpty() && selector.resourceAttempt().isPresent()) {
                remote = sdk.list(context, binding, requiredMetadata).stream()
                        .filter(candidate -> candidate.metadata().entrySet().containsAll(requiredMetadata.entrySet()))
                        .filter(candidate -> selector.expectedReference()
                                .map(reference -> reference.value().equals(candidate.id())).orElse(true))
                        .findFirst();
            }
            remote.map(value -> instanceView(context, value, selector.resourceAttempt()))
                    .ifPresent(result::add);
            if (result.size() == request.limit()) {
                break;
            }
        }
        return request.validateResult(result);
    }

    @Override
    public SandboxProviderOperationResult start(SandboxProviderRequestContext context, SandboxProcessStartRequest request) {
        return data(context, request);
    }

    @Override
    public List<SandboxProviderProcessView> list(SandboxProviderRequestContext context, SandboxProcessListRequest request) {
        return directList(context, request, SandboxProviderProcessView.class);
    }

    @Override
    public SandboxProviderProcessView inspect(SandboxProviderRequestContext context, SandboxProcessInspectRequest request) {
        return direct(context, request, SandboxProviderProcessView.class);
    }

    @Override
    public SandboxProcessAttachment attach(SandboxProviderRequestContext context, SandboxProcessAttachRequest request) {
        return direct(context, request, SandboxProcessAttachment.class);
    }

    @Override
    public SandboxProviderOperationResult input(SandboxProviderRequestContext context, SandboxProcessInputRequest request) {
        return data(context, request);
    }

    @Override
    public SandboxProviderOperationResult closeInput(
            SandboxProviderRequestContext context,
            SandboxProcessCloseInputRequest request
    ) {
        return data(context, request);
    }

    @Override
    public SandboxProviderOperationResult signal(SandboxProviderRequestContext context, SandboxProcessSignalRequest request) {
        return data(context, request);
    }

    @Override
    public SandboxProviderOperationResult resize(SandboxProviderRequestContext context, SandboxProcessResizeRequest request) {
        return data(context, request);
    }

    @Override
    public SandboxProviderOperationResult waitForExit(SandboxProviderRequestContext context, SandboxProcessWaitRequest request) {
        return data(context, request);
    }

    @Override
    public SandboxProviderOperationResult kill(SandboxProviderRequestContext context, SandboxProcessKillRequest request) {
        return data(context, request);
    }

    @Override
    public SandboxFileStat stat(SandboxProviderRequestContext context, SandboxFileStatRequest request) {
        return direct(context, request, SandboxFileStat.class);
    }

    @Override
    public SandboxFileReadResult read(SandboxProviderRequestContext context, SandboxFileReadRequest request) {
        return direct(context, request, SandboxFileReadResult.class);
    }

    @Override
    public SandboxProviderOperationResult write(SandboxProviderRequestContext context, SandboxFileWriteRequest request) {
        return data(context, request);
    }

    @Override
    public SandboxProviderOperationResult mkdir(SandboxProviderRequestContext context, SandboxFileMkdirRequest request) {
        return data(context, request);
    }

    @Override
    public List<SandboxFileEntry> list(SandboxProviderRequestContext context, SandboxFileListRequest request) {
        return directList(context, request, SandboxFileEntry.class);
    }

    @Override
    public SandboxProviderOperationResult move(SandboxProviderRequestContext context, SandboxFileMoveRequest request) {
        return data(context, request);
    }

    @Override
    public SandboxProviderOperationResult remove(SandboxProviderRequestContext context, SandboxFileRemoveRequest request) {
        return data(context, request);
    }

    @Override
    public SandboxProviderOperationResult watch(SandboxProviderRequestContext context, SandboxFileWatchRequest request) {
        return data(context, request);
    }

    @Override
    public SandboxProviderOperationResult expose(SandboxProviderRequestContext context, SandboxPortExposeRequest request) {
        OpenSandboxBinding binding = binding(context);
        OpenSandboxSessionMaterial material = session(context, binding);
        if (!material.openSandboxId().equals(request.target().instance().value())) {
            throw new SandboxLeaseLostException("OpenSandbox port target does not match the active physical instance");
        }
        SandboxPortExposeRequest runtimeRequest = new SandboxPortExposeRequest(
                new SandboxProviderPortTarget(
                        new SandboxProviderInstanceReference(material.runtimeInstanceId()),
                        request.target().port(),
                        request.target().protocol()),
                request.policy());
        return runtime.execute(context, runtimeRequest, new OpenSandboxRuntimeTransport(material));
    }

    @Override
    public SandboxPortLeaseView resolve(SandboxProviderRequestContext context, SandboxPortResolveRequest request) {
        return direct(context, request, SandboxPortLeaseView.class);
    }

    @Override
    public SandboxProviderOperationResult request(SandboxProviderRequestContext context,
            io.saasforge.sandbox.provider.SandboxPortHttpRequest request) {
        return data(context, request);
    }

    @Override
    public SandboxProviderOperationResult revoke(SandboxProviderRequestContext context, SandboxPortRevokeRequest request) {
        return data(context, request);
    }

    @Override
    public SandboxProviderOperationResult create(SandboxProviderRequestContext context, SandboxSnapshotCreateRequest request) {
        requireOperation(context, SandboxOperationType.SNAPSHOT_CREATE);
        OpenSandboxBinding binding = binding(context);
        OpenSandboxSessionMaterial material = session(context, binding);
        SandboxProviderOperationResult runtimeResult = runtime.execute(
                context, request, new OpenSandboxRuntimeTransport(material));
        if (!(runtimeResult instanceof SandboxProviderOperationResult.Completed completed)
                || !(completed.result() instanceof SandboxProviderSnapshotView runtimeSnapshot)) {
            return runtimeResult;
        }
        beginControl(context, digest(material.openSandboxId()));
        OpenSandboxSdkAdapter.RemoteSnapshot snapshot;
        try {
            snapshot = sdk.createSnapshot(context, binding, material.openSandboxId(), request.name());
        } catch (SnapshotFailedException failed) {
            closeUpdate(completed.sessionUpdate());
            return new SandboxProviderOperationResult.Rejected(errorMapper.map(failed, true));
        } catch (RuntimeException exception) {
            closeUpdate(completed.sessionUpdate());
            return unknown(errorMapper.map(exception, true));
        }
        confirmControl(context, snapshot.id());
        closeUpdate(completed.sessionUpdate());
        return new SandboxProviderOperationResult.Completed(
                new SandboxProviderSnapshotView(
                        runtimeSnapshot.snapshotId(),
                        snapshotReferenceCodec.encode(runtimeSnapshot.providerSnapshotId(), snapshot.id()),
                        runtimeSnapshot.digest()),
                completed.receipt(),
                new SandboxProviderSessionUpdate.Unchanged());
    }

    @Override
    public SandboxProviderOperationResult restore(SandboxProviderRequestContext context, SandboxSnapshotRestoreRequest request) {
        requireOperation(context, SandboxOperationType.SNAPSHOT_RESTORE);
        OpenSandboxBinding binding = binding(context);
        OpenSandboxSessionMaterial material = session(context, binding);
        OpenSandboxSnapshotReferenceCodec.SnapshotReference reference =
                snapshotReferenceCodec.decode(request.snapshot().value());
        SandboxSnapshotRestoreRequest runtimeRequest = new SandboxSnapshotRestoreRequest(
                request.instance(),
                new SandboxProviderSnapshotReference(reference.runtimeSnapshotId()),
                request.replaceInstance());
        SandboxProviderOperationResult result = runtime.execute(
                context, runtimeRequest, new OpenSandboxRuntimeTransport(material));
        if (!(result instanceof SandboxProviderOperationResult.Completed completed)
                || !(completed.result() instanceof SandboxProviderInstanceView runtimeView)) {
            return result;
        }
        OpenSandboxSdkAdapter.RemoteSandbox remote = sdk.inspect(
                context, binding, material.openSandboxId());
        closeUpdate(completed.sessionUpdate());
        return new SandboxProviderOperationResult.Completed(
                instanceView(context, remote, runtimeView.resourceAttempt()),
                completed.receipt(),
                new SandboxProviderSessionUpdate.Unchanged());
    }

    private SandboxProviderOperationResult data(SandboxProviderRequestContext context, SandboxProviderRequest request) {
        OpenSandboxBinding binding = binding(context);
        OpenSandboxSessionMaterial material = session(context, binding);
        return runtime.execute(context, request, new OpenSandboxRuntimeTransport(material));
    }

    private <T extends SandboxProviderResultPayload> T direct(
            SandboxProviderRequestContext context,
            SandboxProviderRequest request,
            Class<T> type
    ) {
        SandboxProviderOperationResult result = data(context, request);
        try {
            if (result instanceof SandboxProviderOperationResult.Completed completed) {
                return type.cast(completed.result());
            }
            throw failure(result);
        } finally {
            closeUpdate(result);
        }
    }

    private <T extends SandboxProviderResultPayload> List<T> directList(
            SandboxProviderRequestContext context,
            SandboxProviderRequest request,
            Class<T> type
    ) {
        SandboxProviderOperationResult result = data(context, request);
        try {
            if (result instanceof SandboxProviderOperationResult.Completed completed
                    && completed.result() instanceof SandboxProviderResultPayload.ListResult list) {
                return list.items().stream().map(type::cast).toList();
            }
            throw failure(result);
        } finally {
            closeUpdate(result);
        }
    }

    private OpenSandboxBinding binding(SandboxProviderRequestContext context) {
        return bindingCodec.decode(
                context.preparedBinding(),
                context.scope(),
                context.operationIdentity().sandboxId());
    }

    private OpenSandboxSessionMaterial session(
            SandboxProviderRequestContext context,
            OpenSandboxBinding binding
    ) {
        OpenSandboxSessionMaterial material = boundSession(context, binding);
        if (!material.accessExpiresAt().isAfter(context.deadline())) {
            throw new SandboxLeaseLostException("OpenSandbox signed runtime endpoint has expired");
        }
        return material;
    }

    private OpenSandboxSessionMaterial boundSession(
            SandboxProviderRequestContext context,
            OpenSandboxBinding binding
    ) {
        SandboxProviderSessionMaterial encoded = context.sessionMaterial()
                .orElseThrow(() -> new SandboxLeaseLostException("OpenSandbox session material is missing"));
        OpenSandboxSessionMaterial material = sessionCodec.decode(encoded);
        material.requireBinding(binding, context.scope(), context.operationIdentity().sandboxId());
        return material;
    }

    private OpenSandboxSessionMaterial resolveMaterial(
            SandboxProviderRequestContext context,
            OpenSandboxBinding binding,
            OpenSandboxSdkAdapter.RemoteSandbox remote,
            String runtimeToken,
            long generation
    ) {
        Duration endpointTtl = Duration.between(clock.instant(), remote.expiresAt());
        if (endpointTtl.isZero() || endpointTtl.isNegative()) {
            throw new SandboxLeaseLostException("OpenSandbox physical session has expired");
        }
        OpenSandboxSdkAdapter.RemoteEndpoint endpoint = sdk.signedEndpoint(
                context, binding, remote.id(), endpointTtl);
        return endpointResolver.resolve(
                binding,
                endpoint,
                remote,
                context.scope(),
                runtimeToken,
                generation,
                remote.expiresAt());
    }

    private SandboxProviderOperationResult replaceInstancePayload(
            SandboxProviderRequestContext context,
            SandboxProviderOperationResult result,
            OpenSandboxSdkAdapter.RemoteSandbox remote,
            OpenSandboxSessionMaterial material,
            boolean replaceSession
    ) {
        return replaceInstancePayload(context, result, remote, material, replaceSession, Optional.empty());
    }

    private SandboxProviderOperationResult replaceInstancePayload(
            SandboxProviderRequestContext context,
            SandboxProviderOperationResult result,
            OpenSandboxSdkAdapter.RemoteSandbox remote,
            OpenSandboxSessionMaterial material,
            boolean replaceSession,
            Optional<Instant> logicalExpiresAt
    ) {
        if (!(result instanceof SandboxProviderOperationResult.Completed completed)) {
            return result;
        }
        closeUpdate(completed.sessionUpdate());
        SandboxProviderSessionUpdate sessionUpdate = replaceSession
                ? new SandboxProviderSessionUpdate.Replace(sessionCodec.encode(material))
                : new SandboxProviderSessionUpdate.Unchanged();
        return new SandboxProviderOperationResult.Completed(
                instanceView(context, remote, logicalExpiresAt, Optional.empty()),
                completed.receipt(),
                sessionUpdate);
    }

    private SandboxProviderInstanceView instanceView(
            SandboxProviderRequestContext context,
            OpenSandboxSdkAdapter.RemoteSandbox remote,
            Optional<SandboxProviderResourceAttempt> attempt
    ) {
        return instanceView(context, remote, Optional.empty(), attempt);
    }

    private SandboxProviderInstanceView instanceView(
            SandboxProviderRequestContext context,
            OpenSandboxSdkAdapter.RemoteSandbox remote,
            Optional<Instant> logicalExpiresAt,
            Optional<SandboxProviderResourceAttempt> attempt
    ) {
        SandboxInstanceStatus providerStatus = status(remote.state());
        Optional<Instant> physicalExpiresAt = Instant.MAX.equals(remote.expiresAt())
                || (providerStatus != SandboxInstanceStatus.RUNNING
                && providerStatus != SandboxInstanceStatus.PAUSED)
                ? Optional.empty()
                : Optional.of(remote.expiresAt());
        return new SandboxProviderInstanceView(
                context.operationIdentity().sandboxId(),
                new SandboxProviderInstanceReference(remote.id()),
                context.preparedBinding().providerScopeTag(),
                providerStatus,
                logicalExpiresAt,
                physicalExpiresAt,
                attempt);
    }

    private static Optional<SandboxProviderResourceAttempt> createAttempt(SandboxProviderRequestContext context) {
        return Optional.of(new SandboxProviderResourceAttempt(
                SandboxProviderResourceAttemptKind.INITIAL_CREATE,
                context.operationIdentity().operationId(),
                SandboxOperationType.SANDBOX_CREATE,
                context.operationIdentity().canonicalRequestDigest()));
    }

    private void beginControl(SandboxProviderRequestContext context, String referenceDigest) {
        SandboxProviderEffectState current = context.effectRecorder().current();
        if (current.phase() == SandboxProviderEffectPhase.CONTROL_PLANE_PENDING) {
            return;
        }
        context.effectRecorder().advance(
                current.version(), SandboxProviderEffectPhase.CONTROL_PLANE_PENDING, referenceDigest);
    }

    private void confirmControl(SandboxProviderRequestContext context, String providerReference) {
        SandboxProviderEffectState current = context.effectRecorder().current();
        String referenceDigest = digest(providerReference);
        if (current.phase() == SandboxProviderEffectPhase.CONTROL_PLANE_CONFIRMED) {
            return;
        }
        context.effectRecorder().advance(
                current.version(), SandboxProviderEffectPhase.CONTROL_PLANE_CONFIRMED, referenceDigest);
    }

    private void cleanupCreatedSandbox(
            SandboxProviderRequestContext context,
            OpenSandboxBinding binding,
            String sandboxId
    ) {
        SandboxProviderEffectState current = context.effectRecorder().current();
        if (current.phase().canAdvanceTo(SandboxProviderEffectPhase.CLEANUP_PENDING)) {
            current = context.effectRecorder().advance(
                    current.version(), SandboxProviderEffectPhase.CLEANUP_PENDING, digest(sandboxId));
        }
        try {
            sdk.kill(context, binding, sandboxId);
            if (current.phase() == SandboxProviderEffectPhase.CLEANUP_PENDING) {
                context.effectRecorder().advance(
                        current.version(), SandboxProviderEffectPhase.COMPLETE, digest(sandboxId));
            }
        } catch (RuntimeException ignored) {
        }
    }

    private static SandboxProviderOperationResult unknown(SandboxError error) {
        return new SandboxProviderOperationResult.AcceptanceUnknown(error);
    }

    private static RuntimeException failure(SandboxProviderOperationResult result) {
        if (result instanceof SandboxProviderOperationResult.Rejected rejected) {
            return new io.saasforge.sandbox.core.runtime.SandboxException(rejected.error());
        }
        if (result instanceof SandboxProviderOperationResult.AcceptanceUnknown unknown) {
            return new io.saasforge.sandbox.core.runtime.SandboxException(unknown.error());
        }
        return new SandboxProtocolException("OpenSandbox runtime operation did not complete synchronously");
    }

    private static void closeUpdate(SandboxProviderOperationResult result) {
        if (result instanceof SandboxProviderOperationResult.Completed completed) {
            closeUpdate(completed.sessionUpdate());
        } else if (result instanceof SandboxProviderOperationResult.Accepted accepted) {
            closeUpdate(accepted.sessionUpdate());
        }
    }

    private static void closeUpdate(SandboxProviderSessionUpdate update) {
        update.close();
    }

    private static void requireOperation(SandboxProviderRequestContext context, SandboxOperationType expected) {
        Objects.requireNonNull(context, "context must not be null");
        if (context.operationIdentity().operationType() != expected) {
            throw new SandboxProtocolException("OpenSandbox provider operation type does not match method");
        }
    }

    private static String digest(String value) {
        return SandboxContentDigests.sha256(value.getBytes(StandardCharsets.UTF_8));
    }

    private static SandboxInstanceStatus status(String state) {
        return switch (state.toLowerCase(java.util.Locale.ROOT)) {
            case "pending" -> SandboxInstanceStatus.PROVISIONING;
            case "running" -> SandboxInstanceStatus.RUNNING;
            case "pausing" -> SandboxInstanceStatus.PAUSING;
            case "paused" -> SandboxInstanceStatus.PAUSED;
            case "resuming" -> SandboxInstanceStatus.RESUMING;
            case "stopping" -> SandboxInstanceStatus.TERMINATING;
            case "terminated" -> SandboxInstanceStatus.TERMINATED;
            case "failed", "unknown" -> SandboxInstanceStatus.FAILED;
            default -> throw new SandboxProtocolException("OpenSandbox returned an unsupported sandbox state");
        };
    }
}
