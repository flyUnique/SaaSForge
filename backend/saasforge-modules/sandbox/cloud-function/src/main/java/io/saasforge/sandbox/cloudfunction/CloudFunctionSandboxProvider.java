package io.saasforge.sandbox.cloudfunction;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.managedfunction.application.ManagedFunctionBoundInvocationService;
import io.saasforge.managedfunction.application.ManagedFunctionRouteReference;
import io.saasforge.managedfunction.application.ManagedFunctionSessionCapabilities;
import io.saasforge.managedfunction.application.ManagedFunctionSessionCommand;
import io.saasforge.managedfunction.application.ManagedFunctionSessionControllerRegistry;
import io.saasforge.managedfunction.application.ManagedFunctionSessionSelector;
import io.saasforge.managedfunction.application.ManagedFunctionSessionView;
import io.saasforge.managedfunction.domain.ManagedFunctionSessionState;
import io.saasforge.managedfunction.port.ManagedFunctionSessionController;
import io.saasforge.managedfunction.port.ManagedFunctionSessionAuthority;
import io.saasforge.sandbox.core.runtime.SandboxError;
import io.saasforge.sandbox.core.runtime.SandboxErrorCategory;
import io.saasforge.sandbox.core.runtime.SandboxException;
import io.saasforge.sandbox.core.runtime.SandboxInstanceStatus;
import io.saasforge.sandbox.core.runtime.SandboxLeaseLostException;
import io.saasforge.sandbox.core.runtime.SandboxOperationType;
import io.saasforge.sandbox.core.runtime.SandboxProtocolException;
import io.saasforge.sandbox.core.runtime.SandboxProviderEffectPhase;
import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;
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
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProviderListRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProviderPortTarget;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProviderRequest;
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
import io.saasforge.sandbox.provider.SandboxProviderViews.SandboxFileEntry;
import io.saasforge.sandbox.provider.SandboxProviderViews.SandboxFileReadResult;
import io.saasforge.sandbox.provider.SandboxProviderViews.SandboxFileStat;
import io.saasforge.sandbox.provider.SandboxProviderViews.SandboxPortLeaseView;
import io.saasforge.sandbox.provider.SandboxProviderViews.SandboxProcessAttachment;
import io.saasforge.sandbox.provider.SandboxProviderViews.SandboxProviderInstanceView;
import io.saasforge.sandbox.provider.SandboxProviderViews.SandboxProviderProcessView;
import io.saasforge.sandbox.provider.SandboxRouteConfiguration;
import io.saasforge.sandbox.provider.SandboxSnapshotProvider;
import io.saasforge.sandbox.sessionruntime.SandboxFunctionRuntimeClient;
import io.saasforge.sandbox.sessionruntime.SandboxFunctionRuntimeCodec;
import io.saasforge.sandbox.sessionruntime.SandboxFunctionRuntimeSessionReplacementRequest;
import io.saasforge.sandbox.sessionruntime.SandboxFunctionRuntimeSessionReplacementStage;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

public final class CloudFunctionSandboxProvider implements SandboxProvider,
        SandboxLifecycleProvider,
        SandboxProcessProvider,
        SandboxFilesystemProvider,
        SandboxNetworkProvider,
        SandboxSnapshotProvider {

    public static final Set<String> ROUTE_FIELDS = Set.of(
            "functionCode", "runtimeCredentialReference", "workspaceBinding");

    private final CloudFunctionProviderBindingCodec bindingCodec;
    private final CloudFunctionSessionAffinity sessionIds;
    private final CloudFunctionSessionMaterialCodec sessionCodec;
    private final ManagedFunctionSessionControllerRegistry controllers;
    private final ManagedFunctionBoundInvocationService invocationService;
    private final SandboxFunctionRuntimeClient runtime;
    private final SandboxFunctionRuntimeCodec runtimeCodec;
    private final SandboxProviderCredentialPort credentialPort;
    private final ObjectMapper objectMapper;
    private final CloudFunctionCredentials managedCredentials;
    private final CloudFunctionSandboxProperties properties;
    private final Clock clock;

    public CloudFunctionSandboxProvider(
            CloudFunctionProviderBindingCodec bindingCodec,
            CloudFunctionSessionAffinity sessionIds,
            CloudFunctionSessionMaterialCodec sessionCodec,
            ManagedFunctionSessionControllerRegistry controllers,
            ManagedFunctionBoundInvocationService invocationService,
            SandboxFunctionRuntimeClient runtime,
            SandboxProviderCredentialPort credentialPort,
            ObjectMapper objectMapper,
            CloudFunctionSandboxProperties properties,
            Clock clock
    ) {
        this(bindingCodec, sessionIds, sessionCodec, controllers, invocationService, runtime, credentialPort,
                objectMapper, properties, clock, null);
    }

    public CloudFunctionSandboxProvider(CloudFunctionProviderBindingCodec bindingCodec, CloudFunctionSessionAffinity sessionIds,
            CloudFunctionSessionMaterialCodec sessionCodec, ManagedFunctionSessionControllerRegistry controllers,
            ManagedFunctionBoundInvocationService invocationService, SandboxFunctionRuntimeClient runtime,
            SandboxProviderCredentialPort credentialPort, ObjectMapper objectMapper, CloudFunctionSandboxProperties properties,
            Clock clock, CloudFunctionCredentials managedCredentials) {
        this.managedCredentials = managedCredentials;
        this.bindingCodec = Objects.requireNonNull(bindingCodec, "bindingCodec must not be null");
        this.sessionIds = Objects.requireNonNull(sessionIds, "sessionIds must not be null");
        this.sessionCodec = Objects.requireNonNull(sessionCodec, "sessionCodec must not be null");
        this.controllers = Objects.requireNonNull(controllers, "controllers must not be null");
        this.invocationService = Objects.requireNonNull(invocationService, "invocationService must not be null");
        this.runtime = Objects.requireNonNull(runtime, "runtime must not be null");
        this.credentialPort = Objects.requireNonNull(credentialPort, "credentialPort must not be null");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper must not be null").rebuild().build();
        this.runtimeCodec = new SandboxFunctionRuntimeCodec(this.objectMapper);
        this.properties = Objects.requireNonNull(properties, "properties must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
        properties.validate();
    }

    @Override
    public String providerCode() {
        return CloudFunctionProviderBindingCodec.PROVIDER_CODE;
    }

    @Override
    public String protocolVersion() {
        return CloudFunctionProviderBindingCodec.PROTOCOL_VERSION;
    }

    @Override
    public SandboxProviderConformanceDeclaration conformanceDeclaration() {
        return SandboxProviderConformanceDeclaration.completeBaseline();
    }

    @Override
    public List<RouteField> routeFields() {
        return List.of(
                new RouteField("functionCode", "托管函数编码", true),
                new RouteField("runtimeCredentialReference", "Runtime Bearer 凭据引用", true),
                new RouteField("workspaceBinding", "工作区绑定", true)
        );
    }

    @Override
    public String initialRouteSnapshot() {
        return "{}";
    }

    @Override
    public Set<io.saasforge.metadata.MetadataScope> allowedRouteScopes() {
        return Set.of(io.saasforge.metadata.MetadataScope.APP);
    }

    @Override
    public void validateRouteConfiguration(
            SandboxProviderRouteValidationContext context,
            String routeSnapshot
    ) {
        requireAllowedRouteScope(context.routeScope());
        Map<String, String> route = SandboxRouteConfiguration.parse(routeSnapshot, ROUTE_FIELDS, true);
        if (managedCredentials == null) credentialPort.validateReference(
                io.saasforge.metadata.MetadataScope.APP,
                context.sourceAppId(),
                providerCode(),
                new SandboxProviderCredentialReference(route.get("runtimeCredentialReference")),
                "cloud-function-runtime-invocation"
        );
        var managedFunction = bindingCodec.bindRoute(
                ManagedFunctionRouteReference.app(context.sourceAppId()),
                route.get("functionCode"),
                "cloud-function-route-validation");
        CloudFunctionProviderBindingCodec.validateTarget(managedFunction);
        var controller = controllers.require(managedFunction.target());
        if (managedCredentials == null) requireCapabilities(controller.capabilities(managedFunction.target()));
    }

    @Override
    public SandboxProviderHealth testConnection(SandboxRuntimeScope scope, String routeSnapshot) {
        if (managedCredentials != null) return new SandboxProviderHealth(false, "authenticated management context is required");
        return testConnection(scope, routeSnapshot, null);
    }

    @Override
    public SandboxProviderHealth testConnection(SandboxProviderCredentialPort.Candidate candidate) {
        return testConnection(new SandboxRuntimeScope(candidate.manager().tenantId(), candidate.manager().appId()),
                candidate.snapshot(), candidate);
    }

    private SandboxProviderHealth testConnection(SandboxRuntimeScope scope, String routeSnapshot,
            SandboxProviderCredentialPort.Candidate candidate) {
        try {
            Map<String, String> route = SandboxRouteConfiguration.parse(routeSnapshot, ROUTE_FIELDS, true);
            var binding = bindingCodec.bindRoute(ManagedFunctionRouteReference.app(scope.sourceAppId()),
                    route.get("functionCode"), "cloud-function-connectivity-probe");
            CloudFunctionProviderBindingCodec.validateTarget(binding);
            ManagedFunctionSessionController controller = controllers.require(binding.target());
            var authority = managedCredentials == null ? null : managedCredentials.probe(candidate, binding);
            requireCapabilities(controller.capabilities(binding.target(), authority));
            controller.checkConnection(binding.target(), clock.instant().plusSeconds(10), authority);
            return new SandboxProviderHealth(true,
                    "control plane authenticated and reachable; session runtime not checked (requires an active sandbox)");
        } catch (RuntimeException exception) {
            return new SandboxProviderHealth(false,
                    "control-plane connectivity not verified; check route, credentials, permissions and provider support");
        }
    }

    @Override
    public SandboxPreparedProviderBinding prepareCreateBinding(
            SandboxProviderPreparationContext context,
            SandboxCreateProviderRequest request
    ) {
        return bindingCodec.prepare(
                context,
                request,
                SandboxRouteConfiguration.parse(context.providerRouteSnapshot(), ROUTE_FIELDS, true));
    }

    @Override
    public SandboxProviderHealth health(SandboxProviderRequestContext context) {
        try {
            CloudFunctionProviderBinding binding = binding(context);
            CloudFunctionSessionMaterial material = session(context, binding);
            ManagedFunctionSessionView provider = controller(binding).inspect(selector(context, binding, material));
            if (!active(provider.state())) {
                return new SandboxProviderHealth(false, "cloud-function provider session is not active");
            }
            return runtime.health(context.scope(), context.preparedBinding(), transport(context, binding, material));
        } catch (RuntimeException exception) {
            return new SandboxProviderHealth(false, "cloud-function lifecycle or runtime health check failed");
        }
    }

    @Override
    public SandboxProviderOperationResult create(
            SandboxProviderRequestContext context,
            SandboxCreateProviderRequest request
    ) {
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
        CloudFunctionProviderBinding binding = binding(context);
        ManagedFunctionSessionController controller = controller(binding);
        ManagedFunctionSessionCapabilities capabilities = controller.capabilities(binding.managedFunction().target(), control(context, binding, 1L));
        requireCapabilities(capabilities);
        SandboxProviderResourceAttempt attempt = initialAttempt(context);
        String sessionId = sessionIds.derive(context.scope(), binding, request.sandboxId(), attempt);
        Instant logicalExpiresAt = context.issuedAt().plus(request.ttl());
        ManagedFunctionSessionCommand command = command(
                context, binding, sessionId, 1L, physicalExpiry(logicalExpiresAt, capabilities));

        ManagedFunctionSessionView providerView;
        SandboxProviderEffectState effect = context.effectRecorder().current();
        if (recoveryOnly || effect.phase() != SandboxProviderEffectPhase.NOT_STARTED) {
            if (effect.phase() == SandboxProviderEffectPhase.COMPLETE
                    || effect.phase() == SandboxProviderEffectPhase.CLEANUP_PENDING) {
                return unknown("SANDBOX_CLOUD_SESSION_CREATE_CLEANUP_UNKNOWN");
            }
            providerView = controller.inspect(selector(context, binding, sessionId, 1L));
            if (!active(providerView.state()) || !sessionId.equals(providerView.providerSessionId())) {
                return unknown("SANDBOX_CLOUD_SESSION_CREATE_UNKNOWN");
            }
            if (effect.phase() != SandboxProviderEffectPhase.CONTROL_PLANE_PENDING
                    && effect.phase() != SandboxProviderEffectPhase.CONTROL_PLANE_CONFIRMED
                    && effect.phase() != SandboxProviderEffectPhase.RECONCILING) {
                context.effectRecorder().advance(effect.version(), SandboxProviderEffectPhase.RECONCILING,
                        effect.providerReferenceDigest());
            }
            confirmControl(context, sessionId);
        } else if (capabilities.explicitCreate()) {
            providerView = controlCreate(context, controller, command);
            if (providerView.state() == ManagedFunctionSessionState.UNKNOWN) {
                return unknown("SANDBOX_CLOUD_SESSION_CREATE_UNKNOWN");
            }
        } else {
            providerView = controller.create(command);
            if (providerView.state() != ManagedFunctionSessionState.TERMINATED) {
                return unknown("SANDBOX_CLOUD_SESSION_PRECONDITION_UNKNOWN");
            }
        }

        String physicalSessionBinding = physicalSessionBinding(providerView);
        SandboxProviderOperationResult runtimeResult = runtime.execute(
                context, request, transport(context, binding, sessionId, physicalSessionBinding));
        if (!(runtimeResult instanceof SandboxProviderOperationResult.Completed completed)
                || !(completed.result() instanceof SandboxProviderInstanceView runtimeView)) {
            if (runtimeResult instanceof SandboxProviderOperationResult.Rejected) {
                cleanup(context, controller, command);
            }
            return runtimeResult;
        }
        closeUpdate(completed.sessionUpdate());
        providerView = controlReadback(context, controller, selector(context, binding, sessionId, 1L));
        if (!active(providerView.state())
                || !physicalSessionBinding.equals(physicalSessionBinding(providerView))) {
            return unknown("SANDBOX_CLOUD_SESSION_READBACK_UNKNOWN");
        }
        CloudFunctionSessionMaterial material = material(
                context, binding, providerView, runtimeView.reference().value(), 1L);
        return new SandboxProviderOperationResult.Completed(
                instanceView(context, providerView, logicalExpiresAt, Optional.of(attempt)),
                completed.receipt(),
                new SandboxProviderSessionUpdate.Replace(sessionCodec.encode(material)));
    }

    @Override
    public SandboxProviderOperationResult inspect(
            SandboxProviderRequestContext context,
            SandboxInspectProviderRequest request
    ) {
        requireOperation(context, SandboxOperationType.SANDBOX_INSPECT);
        CloudFunctionProviderBinding binding = binding(context);
        CloudFunctionSessionMaterial material = session(context, binding);
        ManagedFunctionSessionView providerView = controller(binding).inspect(selector(context, binding, material));
        if (providerView.state() == ManagedFunctionSessionState.PAUSED) {
            if (!material.physicalSessionBinding().equals(physicalSessionBinding(providerView))) {
                return unknown("SANDBOX_CLOUD_SESSION_PHYSICAL_INSTANCE_CHANGED");
            }
            return completed(context, instanceView(context, providerView, material.providerHardExpiresAt(), Optional.empty()));
        }
        SandboxProviderOperationResult result = runtime.execute(context, request, transport(context, binding, material));
        return mergeInstance(context, result, providerView, material.providerHardExpiresAt());
    }

    @Override
    public SandboxProviderOperationResult connect(
            SandboxProviderRequestContext context,
            SandboxConnectProviderRequest request
    ) {
        requireOperation(context, SandboxOperationType.SANDBOX_CONNECT);
        CloudFunctionProviderBinding binding = binding(context);
        CloudFunctionSessionMaterial material = session(context, binding);
        ManagedFunctionSessionView providerView = controller(binding).inspect(selector(context, binding, material));
        if (!active(providerView.state())) {
            return rejected("SANDBOX_CLOUD_SESSION_NOT_ACTIVE", "cloud-function session must be resumed before connect");
        }
        return mergeInstance(
                context,
                runtime.execute(context, request, transport(context, binding, material)),
                providerView,
                material.providerHardExpiresAt());
    }

    @Override
    public SandboxProviderOperationResult renew(
            SandboxProviderRequestContext context,
            SandboxRenewProviderRequest request
    ) {
        requireOperation(context, SandboxOperationType.SANDBOX_RENEW);
        CloudFunctionProviderBinding binding = binding(context);
        CloudFunctionSessionMaterial old = session(context, binding);
        ManagedFunctionSessionController controller = controller(binding);
        ManagedFunctionSessionCapabilities capabilities = controller.capabilities(binding.managedFunction().target(), control(context, binding, old.generation()));
        if (request.expiresAt().isAfter(old.providerCreatedAt().plus(capabilities.maximumSessionTtl()))) {
            return rotateSession(context, request, binding, old, controller, capabilities);
        }
        ManagedFunctionSessionCommand command = command(
                context, binding, old.providerSessionId(), old.generation(), request.expiresAt());
        ManagedFunctionSessionState expectedState = providerState(old);
        ManagedFunctionSessionView updated = controlUpdate(context, controller, command, expectedState);
        if (!activeOrPaused(updated.state())
                || !old.physicalSessionBinding().equals(physicalSessionBinding(updated))) {
            return unknown("SANDBOX_CLOUD_SESSION_RENEW_UNKNOWN");
        }
        boolean temporarilyResumed = expectedState == ManagedFunctionSessionState.PAUSED;
        if (temporarilyResumed && updated.state() == ManagedFunctionSessionState.PAUSED) {
            updated = controller.resume(command);
        }
        if (temporarilyResumed && (!active(updated.state())
                || !old.physicalSessionBinding().equals(physicalSessionBinding(updated)))) {
            return unknown("SANDBOX_CLOUD_SESSION_RENEW_RESUME_UNKNOWN");
        }
        SandboxProviderOperationResult runtimeResult = runtime.execute(
                context, request, transport(context, binding, old));
        if (!(runtimeResult instanceof SandboxProviderOperationResult.Completed completed)) {
            if (runtimeResult instanceof SandboxProviderOperationResult.Rejected
                    && temporarilyResumed
                    && pauseAndReadback(controller, command, old.physicalSessionBinding()) == null) {
                return unknown("SANDBOX_CLOUD_SESSION_RENEW_COMPENSATION_UNKNOWN");
            }
            return runtimeResult;
        }
        closeUpdate(completed.sessionUpdate());
        if (temporarilyResumed) {
            updated = pauseAndReadback(controller, command, old.physicalSessionBinding());
            if (updated == null) {
                return unknown("SANDBOX_CLOUD_SESSION_RENEW_PAUSE_UNKNOWN");
            }
        }
        CloudFunctionSessionMaterial replacement = material(
                context, binding, updated, old.runtimeInstanceId(), old.generation());
        return new SandboxProviderOperationResult.Completed(
                instanceView(context, updated, request.expiresAt(), Optional.empty()),
                completed.receipt(),
                new SandboxProviderSessionUpdate.Replace(sessionCodec.encode(replacement)));
    }

    private SandboxProviderOperationResult rotateSession(
            SandboxProviderRequestContext context,
            SandboxRenewProviderRequest request,
            CloudFunctionProviderBinding binding,
            CloudFunctionSessionMaterial old,
            ManagedFunctionSessionController controller,
            ManagedFunctionSessionCapabilities capabilities
    ) {
        long generation = old.generation() + 1;
        SandboxProviderResourceAttempt attempt = replacementAttempt(context);
        String replacementSessionId = sessionIds.derive(
                context.scope(), binding, context.operationIdentity().sandboxId(), attempt);
        ManagedFunctionSessionState returnState = providerState(old);
        SandboxInstanceStatus runtimeReturnStatus = returnState == ManagedFunctionSessionState.PAUSED
                ? SandboxInstanceStatus.PAUSED : SandboxInstanceStatus.RUNNING;
        Instant physicalExpiresAt = physicalExpiry(request.expiresAt(), capabilities);
        ManagedFunctionSessionCommand oldCommand = command(
                context, binding, old.providerSessionId(), old.generation(), old.providerHardExpiresAt());
        ManagedFunctionSessionCommand replacementCommand = command(
                context, binding, replacementSessionId, generation, physicalExpiresAt);

        SandboxProviderEffectState effect = context.effectRecorder().current();
        ManagedFunctionSessionView replacement = null;
        boolean restoreOldPauseOnRejection = returnState == ManagedFunctionSessionState.PAUSED;
        boolean replacementCreated = false;
        boolean managedRecovery = managedCredentials != null && context.jobProof() != null && context.jobProof().reconciliation();
        if (managedRecovery) {
            var prepareRequest = replacementRuntimeRequest(old.runtimeInstanceId(), request.expiresAt(), generation, binding,
                    runtimeReturnStatus, SandboxFunctionRuntimeSessionReplacementStage.PREPARE);
            replacement = recoverReplacement(context, binding, old, controller, replacementCommand, capabilities, prepareRequest);
            if (returnState == ManagedFunctionSessionState.PAUSED && replacement.state() == ManagedFunctionSessionState.PAUSED) {
                var proof = managedCredentials.pausedReplacementRecovery(context, binding, replacementSessionId, generation).orElse(null);
                if (proof == null || !replacementSessionId.equals(replacement.providerSessionId())
                        || !proof.physicalSessionDigest().equals(physicalSessionBinding(replacement))) {
                    return unknown("SANDBOX_CLOUD_SESSION_ROTATION_READBACK_UNKNOWN");
                }
                confirmControl(context, replacementSessionId);
                if (!managedCredentials.controlWasAdmitted(context, binding, old.providerSessionId(), old.generation(),
                        ManagedFunctionSessionAuthority.Action.TERMINATE)) {
                    var oldView = controller.inspect(selector(oldCommand));
                    if (!old.providerSessionId().equals(oldView.providerSessionId())
                            || !terminal(oldView.state()) && (!activeOrPaused(oldView.state())
                                || !old.physicalSessionBinding().equals(physicalSessionBinding(oldView)))) {
                        return unknown("SANDBOX_CLOUD_SESSION_ROTATION_OLD_INSTANCE_CHANGED");
                    }
                    if (terminal(oldView.state())) {
                        return completeRotation(context, request, binding, replacement, old.runtimeInstanceId(), generation, attempt,
                                proof.activationReceipt());
                    }
                }
                return retireOldRotation(context, request, binding, controller, oldCommand, replacement, old.runtimeInstanceId(),
                        generation, attempt, proof.activationReceipt());
            }
            if (!active(replacement.state())) return unknown("SANDBOX_CLOUD_SESSION_ROTATION_CREATE_UNKNOWN");
            replacementCreated = true;
        } else if (effect.phase() == SandboxProviderEffectPhase.RECONCILING) {
            replacement = controller.inspect(selector(replacementCommand));
            replacementCreated = activeOrPaused(replacement.state());
        }
        if (managedRecovery) {
            if (context.effectRecorder().current().phase() == SandboxProviderEffectPhase.RECONCILING) {
                confirmControl(context, replacementSessionId);
            }
        } else if (!matches(returnState, replacement == null ? ManagedFunctionSessionState.UNKNOWN : replacement.state())) {
            ManagedFunctionSessionView oldView = controller.inspect(selector(oldCommand));
            if (activeOrPaused(oldView.state())) {
                if (!old.physicalSessionBinding().equals(physicalSessionBinding(oldView))) {
                    return unknown("SANDBOX_CLOUD_SESSION_ROTATION_OLD_INSTANCE_CHANGED");
                }
                if (returnState == ManagedFunctionSessionState.PAUSED
                        && oldView.state() == ManagedFunctionSessionState.PAUSED) {
                    oldView = controller.resume(oldCommand);
                    if (!active(oldView.state())) {
                        return unknown("SANDBOX_CLOUD_SESSION_ROTATION_OLD_RESUME_UNKNOWN");
                    }
                }
                SandboxProviderOperationResult prepared = runtime.execute(
                        context,
                        replacementRuntimeRequest(
                                old.runtimeInstanceId(), request.expiresAt(), generation, binding,
                                runtimeReturnStatus, SandboxFunctionRuntimeSessionReplacementStage.PREPARE),
                        transport(context, binding, old));
                if (!(prepared instanceof SandboxProviderOperationResult.Completed completed)) {
                    if (prepared instanceof SandboxProviderOperationResult.Rejected) {
                        boolean compensated = compensateRejectedRotation(
                                controller, oldCommand, replacementCommand,
                                restoreOldPauseOnRejection, old.physicalSessionBinding(), replacementCreated);
                        if (!compensated) {
                            return unknown("SANDBOX_CLOUD_SESSION_ROTATION_COMPENSATION_UNKNOWN");
                        }
                    }
                    return prepared;
                }
                closeUpdate(completed.sessionUpdate());
            } else if (!terminal(oldView.state())) {
                return unknown("SANDBOX_CLOUD_SESSION_ROTATION_OLD_STATE_UNKNOWN");
            }
            replacement = replaceControlSession(context, controller, replacementCommand, capabilities);
            replacementCreated = activeOrPaused(replacement.state());
            if (!active(replacement.state()) && capabilities.explicitCreate()) {
                return unknown("SANDBOX_CLOUD_SESSION_ROTATION_CREATE_UNKNOWN");
            }
        } else {
            beginControl(context, replacementSessionId);
            confirmControl(context, replacementSessionId);
        }

        if (replacement.state() == ManagedFunctionSessionState.PAUSED) {
            replacement = controller.resume(replacementCommand);
        }
        if (!active(replacement.state())) {
            return unknown("SANDBOX_CLOUD_SESSION_ROTATION_REPLACEMENT_NOT_ACTIVE");
        }
        String replacementPhysicalBinding = physicalSessionBinding(replacement);
        if (old.physicalSessionBinding().equals(replacementPhysicalBinding)) {
            return unknown("SANDBOX_CLOUD_SESSION_ROTATION_INSTANCE_NOT_REPLACED");
        }
        SandboxProviderOperationResult activated = runtime.execute(
                context,
                replacementRuntimeRequest(
                        old.runtimeInstanceId(), request.expiresAt(), generation, binding,
                        runtimeReturnStatus, SandboxFunctionRuntimeSessionReplacementStage.ACTIVATE),
                transport(context, binding, replacementSessionId, replacementPhysicalBinding));
        if (!(activated instanceof SandboxProviderOperationResult.Completed completed)
                || !(completed.result() instanceof SandboxProviderInstanceView runtimeView)) {
            if (activated instanceof SandboxProviderOperationResult.Rejected) {
                boolean compensated = compensateRejectedRotation(
                        controller, oldCommand, replacementCommand,
                        restoreOldPauseOnRejection, old.physicalSessionBinding(), replacementCreated);
                if (!compensated) {
                    return unknown("SANDBOX_CLOUD_SESSION_ROTATION_COMPENSATION_UNKNOWN");
                }
            }
            return activated;
        }
        closeUpdate(completed.sessionUpdate());
        if (returnState == ManagedFunctionSessionState.PAUSED) {
            replacement = rotationControl(context, binding, controller, replacementCommand, ManagedFunctionSessionAuthority.Action.PAUSE);
            if (replacement.state() != ManagedFunctionSessionState.PAUSED) {
                return unknown("SANDBOX_CLOUD_SESSION_ROTATION_REPLACEMENT_PAUSE_UNKNOWN");
            }
        }
        ManagedFunctionSessionView readback = controlReadback(
                context, controller, selector(context, binding, replacementSessionId, generation));
        if (!matches(returnState, readback.state())
                || !replacementPhysicalBinding.equals(physicalSessionBinding(readback))) {
            return unknown("SANDBOX_CLOUD_SESSION_ROTATION_READBACK_UNKNOWN");
        }
        return retireOldRotation(context, request, binding, controller, oldCommand, readback, runtimeView.reference().value(),
                generation, attempt, completed.receipt());
    }

    private SandboxProviderOperationResult retireOldRotation(SandboxProviderRequestContext context, SandboxRenewProviderRequest request,
            CloudFunctionProviderBinding binding, ManagedFunctionSessionController controller, ManagedFunctionSessionCommand oldCommand,
            ManagedFunctionSessionView readback, String runtimeInstanceId, long generation, SandboxProviderResourceAttempt attempt,
            SandboxProviderReceipt receipt) {
        var terminated = rotationControl(context, binding, controller, oldCommand, ManagedFunctionSessionAuthority.Action.TERMINATE);
        if (!oldCommand.providerSessionId().equals(terminated.providerSessionId()) || !terminal(terminated.state())) {
            return unknown("SANDBOX_CLOUD_SESSION_ROTATION_TERMINATE_OLD_UNKNOWN");
        }
        return completeRotation(context, request, binding, readback, runtimeInstanceId, generation, attempt, receipt);
    }

    private SandboxProviderOperationResult completeRotation(SandboxProviderRequestContext context, SandboxRenewProviderRequest request,
            CloudFunctionProviderBinding binding, ManagedFunctionSessionView readback, String runtimeInstanceId, long generation,
            SandboxProviderResourceAttempt attempt, SandboxProviderReceipt receipt) {
        CloudFunctionSessionMaterial replacementMaterial = material(context, binding, readback, runtimeInstanceId, generation);
        return new SandboxProviderOperationResult.Completed(
                instanceView(context, readback, request.expiresAt(), Optional.of(attempt)),
                receipt, new SandboxProviderSessionUpdate.Replace(sessionCodec.encode(replacementMaterial)));
    }

    private ManagedFunctionSessionView rotationControl(SandboxProviderRequestContext context, CloudFunctionProviderBinding binding,
            ManagedFunctionSessionController controller, ManagedFunctionSessionCommand command, ManagedFunctionSessionAuthority.Action action) {
        if (managedCredentials != null && context.jobProof() != null && context.jobProof().reconciliation()
                && managedCredentials.controlWasAdmitted(context, binding, command.providerSessionId(), command.generation(), action)) {
            return controller.inspect(selector(command));
        }
        return action == ManagedFunctionSessionAuthority.Action.PAUSE ? controller.pause(command) : controller.terminate(command);
    }

    private ManagedFunctionSessionView recoverReplacement(SandboxProviderRequestContext context, CloudFunctionProviderBinding binding,
            CloudFunctionSessionMaterial old, ManagedFunctionSessionController controller, ManagedFunctionSessionCommand replacement,
            ManagedFunctionSessionCapabilities capabilities, SandboxFunctionRuntimeSessionReplacementRequest prepareRequest) {
        String sessionId = replacement.providerSessionId();
        var recovery = managedCredentials.replacementRecovery(context, binding, sessionId, replacement.generation());
        if (recovery == CloudFunctionCredentials.ReplacementRecovery.PREPARE_RECEIPT_REQUIRED) {
            var oldView = controller.inspect(selector(context, binding, old));
            if (!active(oldView.state()) || !old.physicalSessionBinding().equals(physicalSessionBinding(oldView))) {
                return unknownView(sessionId);
            }
            var recovered = runtime.execute(context, prepareRequest, transport(context, binding, old));
            if (!(recovered instanceof SandboxProviderOperationResult.Completed completed)) return unknownView(sessionId);
            closeUpdate(completed.sessionUpdate());
            recovery = managedCredentials.replacementRecovery(context, binding, sessionId, replacement.generation());
        }
        return switch (recovery) {
            case CREATE_ADMITTED -> {
                var view = controller.inspect(selector(replacement));
                if (active(view.state())) confirmControl(context, sessionId);
                yield view;
            }
            case PREPARED_NOT_SENT -> {
                var view = controller.inspect(selector(replacement));
                if (terminal(view.state())) yield replaceControlSession(context, controller, replacement, capabilities);
                yield unknownView(sessionId);
            }
            case PREPARE_RECEIPT_REQUIRED, NOT_PROVEN -> unknownView(sessionId);
        };
    }

    private static boolean compensateRejectedRotation(
            ManagedFunctionSessionController controller,
            ManagedFunctionSessionCommand oldCommand,
            ManagedFunctionSessionCommand replacementCommand,
            boolean restoreOldPause,
            String oldPhysicalSessionBinding,
            boolean replacementCreated
    ) {
        boolean compensated = true;
        if (restoreOldPause) {
            compensated = pauseAndReadback(controller, oldCommand, oldPhysicalSessionBinding) != null;
        }
        if (replacementCreated) {
            compensated = terminateAndReadback(controller, replacementCommand) && compensated;
        }
        return compensated;
    }

    private static ManagedFunctionSessionView pauseAndReadback(
            ManagedFunctionSessionController controller,
            ManagedFunctionSessionCommand command,
            String expectedPhysicalSessionBinding
    ) {
        try {
            ManagedFunctionSessionView paused = controller.pause(command);
            if (paused.state() != ManagedFunctionSessionState.PAUSED
                    || !expectedPhysicalSessionBinding.equals(physicalSessionBinding(paused))) {
                return null;
            }
            ManagedFunctionSessionView readback = controller.inspect(selector(command));
            if (readback.state() != ManagedFunctionSessionState.PAUSED
                    || !expectedPhysicalSessionBinding.equals(physicalSessionBinding(readback))) {
                return null;
            }
            return readback;
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    private static boolean terminateAndReadback(
            ManagedFunctionSessionController controller,
            ManagedFunctionSessionCommand command
    ) {
        try {
            ManagedFunctionSessionView terminated = controller.terminate(command);
            if (!terminal(terminated.state())) {
                return false;
            }
            return terminal(controller.inspect(selector(command)).state());
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    private ManagedFunctionSessionView replaceControlSession(
            SandboxProviderRequestContext context,
            ManagedFunctionSessionController controller,
            ManagedFunctionSessionCommand replacementCommand,
            ManagedFunctionSessionCapabilities capabilities
    ) {
        if (!capabilities.explicitCreate()) {
            return unknownView(replacementCommand.providerSessionId());
        }
        beginControl(context, replacementCommand.providerSessionId());
        ManagedFunctionSessionView created = controller.create(replacementCommand);
        if (active(created.state())) {
            confirmControl(context, replacementCommand.providerSessionId());
        }
        return created;
    }

    private static SandboxFunctionRuntimeSessionReplacementRequest replacementRuntimeRequest(
            String runtimeInstanceId,
            Instant expiresAt,
            long generation,
            CloudFunctionProviderBinding binding,
            SandboxInstanceStatus returnStatus,
            SandboxFunctionRuntimeSessionReplacementStage stage
    ) {
        return new SandboxFunctionRuntimeSessionReplacementRequest(
                new SandboxProviderInstanceReference(runtimeInstanceId),
                expiresAt,
                stage,
                generation,
                binding.workspaceBinding(),
                returnStatus);
    }

    @Override
    public SandboxProviderOperationResult pause(
            SandboxProviderRequestContext context,
            SandboxPauseProviderRequest request
    ) {
        requireOperation(context, SandboxOperationType.SANDBOX_PAUSE);
        CloudFunctionProviderBinding binding = binding(context);
        CloudFunctionSessionMaterial old = session(context, binding);
        var recovered = readRuntimeFirstControl(context, binding, old, ManagedFunctionSessionAuthority.Action.PAUSE,
                ManagedFunctionSessionState.PAUSED);
        if (recovered.isPresent()) return recovered.orElseThrow();
        SandboxProviderOperationResult runtimeResult = runtime.execute(
                context, request, transport(context, binding, old));
        if (!(runtimeResult instanceof SandboxProviderOperationResult.Completed completed)) {
            return runtimeResult;
        }
        ManagedFunctionSessionView paused = controlAfterRuntime(context, binding, old, ManagedFunctionSessionAuthority.Action.PAUSE,
                ManagedFunctionSessionState.PAUSED);
        closeUpdate(completed.sessionUpdate());
        if (paused.state() != ManagedFunctionSessionState.PAUSED) {
            return unknown("SANDBOX_CLOUD_SESSION_PAUSE_UNKNOWN");
        }
        return new SandboxProviderOperationResult.Completed(
                instanceView(context, paused, old.providerHardExpiresAt(), Optional.empty()),
                completed.receipt(),
                new SandboxProviderSessionUpdate.Replace(sessionCodec.encode(material(
                        context, binding, paused, old.runtimeInstanceId(), old.generation()))));
    }

    @Override
    public SandboxProviderOperationResult resume(
            SandboxProviderRequestContext context,
            SandboxResumeProviderRequest request
    ) {
        requireOperation(context, SandboxOperationType.SANDBOX_RESUME);
        CloudFunctionProviderBinding binding = binding(context);
        CloudFunctionSessionMaterial old = session(context, binding);
        ManagedFunctionSessionView resumed = controlResume(
                context, controller(binding), command(context, binding, old));
        if (!active(resumed.state())) {
            return unknown("SANDBOX_CLOUD_SESSION_RESUME_UNKNOWN");
        }
        SandboxProviderOperationResult runtimeResult = runtime.execute(
                context, request, transport(context, binding, old));
        if (!(runtimeResult instanceof SandboxProviderOperationResult.Completed completed)) {
            return runtimeResult;
        }
        closeUpdate(completed.sessionUpdate());
        return new SandboxProviderOperationResult.Completed(
                instanceView(context, resumed, old.providerHardExpiresAt(), Optional.empty()),
                completed.receipt(),
                new SandboxProviderSessionUpdate.Replace(sessionCodec.encode(material(
                        context, binding, resumed, old.runtimeInstanceId(), old.generation()))));
    }

    @Override
    public SandboxProviderOperationResult kill(
            SandboxProviderRequestContext context,
            SandboxKillProviderRequest request
    ) {
        requireOperation(context, SandboxOperationType.SANDBOX_KILL);
        CloudFunctionProviderBinding binding = binding(context);
        CloudFunctionSessionMaterial old = session(context, binding);
        var recovered = readRuntimeFirstControl(context, binding, old, ManagedFunctionSessionAuthority.Action.TERMINATE,
                ManagedFunctionSessionState.TERMINATED);
        if (recovered.isPresent()) return recovered.orElseThrow();
        SandboxProviderOperationResult runtimeResult = runtime.execute(
                context, request, transport(context, binding, old));
        if (!(runtimeResult instanceof SandboxProviderOperationResult.Completed completed)) {
            return runtimeResult;
        }
        ManagedFunctionSessionView terminated = controlAfterRuntime(context, binding, old, ManagedFunctionSessionAuthority.Action.TERMINATE,
                ManagedFunctionSessionState.TERMINATED);
        closeUpdate(completed.sessionUpdate());
        if (!terminal(terminated.state())) {
            return unknown("SANDBOX_CLOUD_SESSION_TERMINATE_UNKNOWN");
        }
        return new SandboxProviderOperationResult.Completed(
                instanceView(context, terminated, old.providerHardExpiresAt(), Optional.empty()),
                completed.receipt(),
                new SandboxProviderSessionUpdate.Clear());
    }

    @Override
    public List<SandboxProviderInstanceView> list(
            SandboxProviderRequestContext context,
            SandboxProviderListRequest request
    ) {
        CloudFunctionProviderBinding binding = binding(context);
        ManagedFunctionSessionController controller = controller(binding);
        List<SandboxProviderInstanceView> result = new ArrayList<>();
        for (SandboxProviderInstanceSelector item : request.selectors()) {
            // Control-session existence cannot prove an in-place runtime restore.
            if (item.resourceAttempt().filter(attempt ->
                    attempt.kind() == SandboxProviderResourceAttemptKind.SNAPSHOT_REPLACEMENT).isPresent()) {
                continue;
            }
            String sessionId = item.expectedReference().map(SandboxProviderInstanceReference::value)
                    .orElseGet(() -> sessionIds.derive(
                            context.scope(), binding, item.logicalSandboxId(), item.resourceAttempt().orElseThrow()));
            long generation = item.resourceAttempt()
                    .filter(value -> value.kind() == SandboxProviderResourceAttemptKind.SESSION_REPLACEMENT)
                    .map(ignored -> 2L)
                    .orElse(1L);
            ManagedFunctionSessionView view = controller.inspect(selector(context, binding, sessionId, generation));
            if (terminal(view.state())) {
                continue;
            }
            result.add(instanceView(
                    context,
                    view,
                    view.expiresAt() == null ? context.deadline() : view.expiresAt(),
                    item.resourceAttempt()));
            if (result.size() == request.limit()) {
                break;
            }
        }
        return request.validateResult(result);
    }

    @Override
    public SandboxProviderOperationResult usage(SandboxProviderRequestContext context, SandboxUsageReadRequest request) {
        return data(context, request);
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
        CloudFunctionProviderBinding binding = binding(context);
        CloudFunctionSessionMaterial material = session(context, binding);
        if (!material.providerSessionId().equals(request.target().instance().value())) {
            throw new SandboxLeaseLostException("cloud-function port target is not the active provider session");
        }
        return runtime.execute(
                context,
                new SandboxPortExposeRequest(
                        new SandboxProviderPortTarget(
                                new SandboxProviderInstanceReference(material.runtimeInstanceId()),
                                request.target().port(),
                                request.target().protocol()),
                        request.policy()),
                transport(context, binding, material));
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
        return data(context, request);
    }

    @Override
    public Optional<SandboxProviderOperationResult> reconcileControl(
            SandboxProviderRequestContext context, SandboxProviderRequest request, Instant originalRequestedAt) {
        if (!(request instanceof SandboxSnapshotRestoreRequest restore)) return Optional.empty();
        var unconfirmed = Optional.of(unknown("SANDBOX_RESTORE_COMPLETION_UNCONFIRMED"));
        if (managedCredentials == null || context.jobProof() == null || !context.jobProof().reconciliation()) {
            return unconfirmed;
        }
        CloudFunctionProviderBinding binding = binding(context);
        CloudFunctionSessionMaterial material = session(context, binding);
        if (!restore.instance().value().equals(material.providerSessionId())) {
            return unconfirmed;
        }
        var call = runtimeCodec.encode(context, request);
        var response = transport(context, binding, material).readReceipt(call);
        SandboxProviderOperationResult result;
        try {
            result = runtimeCodec.decode(context, request, response);
        } catch (SandboxProtocolException invalidReceipt) {
            return unconfirmed;
        }
        if (!(result instanceof SandboxProviderOperationResult.Completed completed)) return unconfirmed;
        closeUpdate(completed.sessionUpdate());
        var identity = context.operationIdentity();
        var attempt = new SandboxProviderResourceAttempt(SandboxProviderResourceAttemptKind.SNAPSHOT_REPLACEMENT,
                identity.operationId(), identity.operationType(), identity.canonicalRequestDigest());
        if (!(completed.result() instanceof SandboxProviderInstanceView view)
                || !(completed.sessionUpdate() instanceof SandboxProviderSessionUpdate.Unchanged)
                || !view.logicalSandboxId().equals(identity.sandboxId())
                || !view.providerScopeTag().equals(context.preparedBinding().providerScopeTag())
                || !view.reference().value().equals(material.runtimeInstanceId())
                || !view.resourceAttempt().equals(Optional.of(attempt))) {
            return unconfirmed;
        }
        return Optional.of(new SandboxProviderOperationResult.Completed(
                new SandboxProviderInstanceView(view.logicalSandboxId(), restore.instance(), view.providerScopeTag(),
                        view.status(), view.expiresAt(), Optional.of(material.providerHardExpiresAt()), view.resourceAttempt()),
                completed.receipt(), new SandboxProviderSessionUpdate.Unchanged()));
    }

    @Override
    public SandboxProviderOperationResult restore(SandboxProviderRequestContext context, SandboxSnapshotRestoreRequest request) {
        CloudFunctionProviderBinding binding = binding(context);
        CloudFunctionSessionMaterial material = session(context, binding);
        SandboxProviderOperationResult result = runtime.execute(context, request, transport(context, binding, material));
        if (!(result instanceof SandboxProviderOperationResult.Completed completed)
                || !(completed.result() instanceof SandboxProviderInstanceView)) {
            return result;
        }
        closeUpdate(completed.sessionUpdate());
        ManagedFunctionSessionView providerView = controller(binding).inspect(selector(context, binding, material));
        return new SandboxProviderOperationResult.Completed(
                instanceView(context, providerView, material.providerHardExpiresAt(), Optional.empty()),
                completed.receipt(),
                new SandboxProviderSessionUpdate.Unchanged());
    }

    private SandboxProviderOperationResult data(SandboxProviderRequestContext context, SandboxProviderRequest request) {
        CloudFunctionProviderBinding binding = binding(context);
        CloudFunctionSessionMaterial material = session(context, binding);
        return runtime.execute(context, request, transport(context, binding, material));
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

    private CloudFunctionProviderBinding binding(SandboxProviderRequestContext context) {
        return bindingCodec.decode(
                context.preparedBinding(), context.scope(), context.operationIdentity().sandboxId());
    }

    private CloudFunctionSessionMaterial session(
            SandboxProviderRequestContext context,
            CloudFunctionProviderBinding binding
    ) {
        SandboxProviderSessionMaterial encoded = context.sessionMaterial().orElseThrow(
                () -> new SandboxLeaseLostException("cloud-function session material is missing"));
        CloudFunctionSessionMaterial material = sessionCodec.decode(encoded);
        material.requireBinding(
                context.preparedBinding().digest(),
                context.scope(),
                context.operationIdentity().sandboxId(),
                context.fencingToken());
        if (material.platform() != binding.managedFunction().target().platform()
                || !material.targetCode().equals(binding.managedFunction().target().code())
                || !material.targetBindingDigest().equals(binding.managedFunction().bindingDigest())
                || material.affinityRoutingType() != binding.managedFunction().target().sessionRouting().type()
                || !material.affinityKeyName().equals(binding.managedFunction().target().sessionRouting().keyName())
                || !material.providerSessionId().equals(material.affinityValue())
                || !material.workspaceBinding().equals(binding.workspaceBinding())) {
            throw new SandboxLeaseLostException("cloud-function session material does not match the pinned target");
        }
        return material;
    }

    private ManagedFunctionSandboxRuntimeTransport transport(
            SandboxProviderRequestContext context,
            CloudFunctionProviderBinding binding,
            CloudFunctionSessionMaterial material
    ) {
        return transport(
                context, binding, material.providerSessionId(), material.physicalSessionBinding());
    }

    private ManagedFunctionSandboxRuntimeTransport transport(
            SandboxProviderRequestContext context,
            CloudFunctionProviderBinding binding,
            String sessionId,
            String physicalSessionBinding
    ) {
        return new ManagedFunctionSandboxRuntimeTransport(
                invocationService, objectMapper, credentialPort, context.scope(), binding, sessionId, physicalSessionBinding,
                managedCredentials, context);
    }

    private io.saasforge.managedfunction.port.ManagedFunctionSessionAuthority control(
            SandboxProviderRequestContext context, CloudFunctionProviderBinding binding, long generation) {
        return managedCredentials == null ? null : managedCredentials.control(context, binding, generation);
    }

    private ManagedFunctionSessionController controller(CloudFunctionProviderBinding binding) {
        return controllers.require(binding.managedFunction().target());
    }

    private ManagedFunctionSessionCommand command(
            SandboxProviderRequestContext context,
            CloudFunctionProviderBinding binding,
            CloudFunctionSessionMaterial material
    ) {
        return command(context, binding, material.providerSessionId(), material.generation(),
                material.providerHardExpiresAt());
    }

    private ManagedFunctionSessionCommand command(
            SandboxProviderRequestContext context,
            CloudFunctionProviderBinding binding,
            String sessionId,
            long generation,
            Instant desiredExpiresAt
    ) {
        return new ManagedFunctionSessionCommand(
                binding.managedFunction().target(),
                binding.managedFunction().bindingDigest(),
                sessionId,
                context.operationIdentity().operationId(),
                context.operationIdentity().idempotencyKey(),
                context.operationIdentity().canonicalRequestDigest(),
                context.deadline(),
                generation,
                context.fencingToken(),
                desiredExpiresAt,
                properties.getSessionIdleTimeout(),
                binding.workspaceBinding(), control(context, binding, generation));
    }

    private ManagedFunctionSessionSelector selector(
            SandboxProviderRequestContext context,
            CloudFunctionProviderBinding binding,
            CloudFunctionSessionMaterial material
    ) {
        return selector(context, binding, material.providerSessionId(), material.generation());
    }

    private ManagedFunctionSessionSelector selector(
            SandboxProviderRequestContext context,
            CloudFunctionProviderBinding binding,
            String sessionId,
            long generation
    ) {
        return new ManagedFunctionSessionSelector(
                binding.managedFunction().target(),
                binding.managedFunction().bindingDigest(),
                sessionId,
                context.deadline(),
                generation,
                context.fencingToken(), control(context, binding, generation));
    }

    private ManagedFunctionSessionView controlCreate(
            SandboxProviderRequestContext context,
            ManagedFunctionSessionController controller,
            ManagedFunctionSessionCommand command
    ) {
        SandboxProviderEffectState state = context.effectRecorder().current();
        if (state.phase() == SandboxProviderEffectPhase.CONTROL_PLANE_PENDING
                || state.phase() == SandboxProviderEffectPhase.CONTROL_PLANE_CONFIRMED
                || state.phase() == SandboxProviderEffectPhase.RECONCILING) {
            ManagedFunctionSessionView view = controller.inspect(selector(command));
            if (activeOrPaused(view.state())) {
                confirmControl(context, command.providerSessionId());
                return view;
            }
            return unknownView(command.providerSessionId());
        }
        beginControl(context, command.providerSessionId());
        ManagedFunctionSessionView view = controller.create(command);
        if (view.state() != ManagedFunctionSessionState.UNKNOWN) {
            confirmControl(context, command.providerSessionId());
        }
        return view;
    }

    private ManagedFunctionSessionView controlReadback(
            SandboxProviderRequestContext context,
            ManagedFunctionSessionController controller,
            ManagedFunctionSessionSelector selector
    ) {
        beginControl(context, selector.requireProviderSessionId());
        ManagedFunctionSessionView view = controller.inspect(selector);
        if (view.state() != ManagedFunctionSessionState.UNKNOWN) {
            confirmControl(context, selector.requireProviderSessionId());
        }
        return view;
    }

    private ManagedFunctionSessionView controlUpdate(
            SandboxProviderRequestContext context,
            ManagedFunctionSessionController controller,
            ManagedFunctionSessionCommand command,
            ManagedFunctionSessionState expectedState
    ) {
        SandboxProviderEffectState state = context.effectRecorder().current();
        if (state.phase() == SandboxProviderEffectPhase.CONTROL_PLANE_PENDING
                || state.phase() == SandboxProviderEffectPhase.RECONCILING) {
            ManagedFunctionSessionView view = controller.inspect(selector(command));
            boolean resumedPausedRenew = state.phase() == SandboxProviderEffectPhase.RECONCILING
                    && expectedState == ManagedFunctionSessionState.PAUSED
                    && active(view.state());
            if ((matches(expectedState, view.state()) || resumedPausedRenew)
                    && view.expiresAt() != null
                    && !view.expiresAt().isBefore(command.desiredExpiresAt())) {
                confirmControl(context, command.providerSessionId());
                return view;
            }
            return unknownView(command.providerSessionId());
        }
        if (state.phase() == SandboxProviderEffectPhase.CONTROL_PLANE_CONFIRMED) {
            return controller.inspect(selector(command));
        }
        beginControl(context, command.providerSessionId());
        ManagedFunctionSessionView view = controller.updateLease(command);
        if (matches(expectedState, view.state())
                && view.expiresAt() != null
                && !view.expiresAt().isBefore(command.desiredExpiresAt())) {
            confirmControl(context, command.providerSessionId());
        }
        return view;
    }

    private Optional<SandboxProviderOperationResult> readRuntimeFirstControl(SandboxProviderRequestContext context,
            CloudFunctionProviderBinding binding, CloudFunctionSessionMaterial old, ManagedFunctionSessionAuthority.Action action,
            ManagedFunctionSessionState expected) {
        if (managedCredentials == null || context.jobProof() == null || !context.jobProof().reconciliation()) return Optional.empty();
        var proof = managedCredentials.runtimeFirstRecovery(context, binding, old.providerSessionId(), old.generation(), action);
        if (proof.isEmpty()) return Optional.empty();
        var view = controller(binding).inspect(selector(context, binding, old));
        boolean paused = expected == ManagedFunctionSessionState.PAUSED;
        if (!sameControlSession(old, view, expected)) {
            return Optional.of(unknown("SANDBOX_CLOUD_SESSION_CONTROL_READBACK_UNCONFIRMED"));
        }
        confirmControl(context, old.providerSessionId());
        var receipt = proof.orElseThrow();
        var update = paused ? new SandboxProviderSessionUpdate.Replace(sessionCodec.encode(material(
                context, binding, view, old.runtimeInstanceId(), old.generation()))) : new SandboxProviderSessionUpdate.Clear();
        return Optional.of(new SandboxProviderOperationResult.Completed(
                instanceView(context, view, old.providerHardExpiresAt(), Optional.empty()), receipt, update));
    }

    private ManagedFunctionSessionView controlAfterRuntime(SandboxProviderRequestContext context, CloudFunctionProviderBinding binding,
            CloudFunctionSessionMaterial session, ManagedFunctionSessionAuthority.Action action, ManagedFunctionSessionState expected) {
        var controller = controller(binding);
        var command = command(context, binding, session);
        if (managedCredentials != null && context.jobProof() != null && context.jobProof().reconciliation()
                && managedCredentials.controlWasAdmitted(context, binding, session.providerSessionId(), session.generation(), action)) {
            var view = controller.inspect(selector(command));
            return sameControlSession(session, view, expected) ? view : unknownView(session.providerSessionId());
        }
        var view = action == ManagedFunctionSessionAuthority.Action.PAUSE
                ? controlPause(context, controller, command) : controlTerminate(context, controller, command);
        return sameControlSession(session, view, expected) ? view : unknownView(session.providerSessionId());
    }

    private static boolean sameControlSession(CloudFunctionSessionMaterial original, ManagedFunctionSessionView view,
            ManagedFunctionSessionState expected) {
        if (!original.providerSessionId().equals(view.providerSessionId()) || !matches(expected, view.state())) return false;
        if (view.physicalInstanceId() != null) {
            return original.physicalSessionBinding().equals(physicalSessionBinding(view));
        }
        // Exact original-session absence (including FC 404) remains conclusive for termination only.
        return expected == ManagedFunctionSessionState.TERMINATED && terminal(view.state());
    }

    private ManagedFunctionSessionView controlPause(
            SandboxProviderRequestContext context,
            ManagedFunctionSessionController controller,
            ManagedFunctionSessionCommand command
    ) {
        return controlMutation(context, controller, command, ManagedFunctionSessionState.PAUSED,
                () -> controller.pause(command));
    }

    private ManagedFunctionSessionView controlResume(
            SandboxProviderRequestContext context,
            ManagedFunctionSessionController controller,
            ManagedFunctionSessionCommand command
    ) {
        return controlMutation(context, controller, command, ManagedFunctionSessionState.ACTIVE,
                () -> controller.resume(command));
    }

    private ManagedFunctionSessionView controlTerminate(
            SandboxProviderRequestContext context,
            ManagedFunctionSessionController controller,
            ManagedFunctionSessionCommand command
    ) {
        return controlMutation(context, controller, command, ManagedFunctionSessionState.TERMINATED,
                () -> controller.terminate(command));
    }

    private ManagedFunctionSessionView controlMutation(
            SandboxProviderRequestContext context,
            ManagedFunctionSessionController controller,
            ManagedFunctionSessionCommand command,
            ManagedFunctionSessionState expected,
            java.util.function.Supplier<ManagedFunctionSessionView> mutation
    ) {
        SandboxProviderEffectState state = context.effectRecorder().current();
        if (state.phase() == SandboxProviderEffectPhase.CONTROL_PLANE_PENDING
                || state.phase() == SandboxProviderEffectPhase.RECONCILING) {
            ManagedFunctionSessionView view = controller.inspect(selector(command));
            if (matches(expected, view.state())) {
                confirmControl(context, command.providerSessionId());
                return view;
            }
            return unknownView(command.providerSessionId());
        }
        if (state.phase() == SandboxProviderEffectPhase.CONTROL_PLANE_CONFIRMED) {
            return controller.inspect(selector(command));
        }
        beginControl(context, command.providerSessionId());
        ManagedFunctionSessionView view = mutation.get();
        if (view.state() != ManagedFunctionSessionState.UNKNOWN) {
            confirmControl(context, command.providerSessionId());
        }
        return view;
    }

    private void cleanup(
            SandboxProviderRequestContext context,
            ManagedFunctionSessionController controller,
            ManagedFunctionSessionCommand command
    ) {
        SandboxProviderEffectState state = context.effectRecorder().current();
        if (state.phase().canAdvanceTo(SandboxProviderEffectPhase.CLEANUP_PENDING)) {
            state = context.effectRecorder().advance(
                    state.version(), SandboxProviderEffectPhase.CLEANUP_PENDING, digest(command.providerSessionId()));
        }
        try {
            controller.terminate(command);
            if (state.phase() == SandboxProviderEffectPhase.CLEANUP_PENDING) {
                context.effectRecorder().advance(
                        state.version(), SandboxProviderEffectPhase.COMPLETE, digest(command.providerSessionId()));
            }
        } catch (RuntimeException ignored) {
        }
    }

    private void beginControl(SandboxProviderRequestContext context, String providerReference) {
        SandboxProviderEffectState current = context.effectRecorder().current();
        if (current.phase() == SandboxProviderEffectPhase.CONTROL_PLANE_PENDING) {
            return;
        }
        if (!current.phase().canAdvanceTo(SandboxProviderEffectPhase.CONTROL_PLANE_PENDING)) {
            throw new SandboxProtocolException(
                    "cloud-function control plane call is not allowed from phase " + current.phase());
        }
        context.effectRecorder().advance(
                current.version(), SandboxProviderEffectPhase.CONTROL_PLANE_PENDING, digest(providerReference));
    }

    private void confirmControl(SandboxProviderRequestContext context, String providerReference) {
        SandboxProviderEffectState current = context.effectRecorder().current();
        if (current.phase() == SandboxProviderEffectPhase.CONTROL_PLANE_CONFIRMED) {
            return;
        }
        context.effectRecorder().advance(
                current.version(), SandboxProviderEffectPhase.CONTROL_PLANE_CONFIRMED, digest(providerReference));
    }

    private CloudFunctionSessionMaterial material(
            SandboxProviderRequestContext context,
            CloudFunctionProviderBinding binding,
            ManagedFunctionSessionView provider,
            String runtimeInstanceId,
            long generation
    ) {
        Instant createdAt = provider.createdAt() == null ? context.issuedAt() : provider.createdAt();
        Instant hardExpiresAt = provider.expiresAt() == null
                ? createdAt.plus(controller(binding).capabilities(binding.managedFunction().target(), control(context, binding, generation)).maximumSessionTtl())
                : provider.expiresAt();
        Instant updatedAt = provider.updatedAt() == null ? context.issuedAt() : provider.updatedAt();
        Instant idleExpiresAt = updatedAt.plus(provider.idleTimeout() == null
                ? properties.getSessionIdleTimeout() : provider.idleTimeout());
        if (idleExpiresAt.isAfter(hardExpiresAt)) {
            idleExpiresAt = hardExpiresAt;
        }
        return new CloudFunctionSessionMaterial(
                provider.providerSessionId(),
                binding.managedFunction().target().platform(),
                binding.managedFunction().target().code(),
                binding.managedFunction().bindingDigest(),
                binding.managedFunction().target().sessionRouting().type(),
                binding.managedFunction().target().sessionRouting().keyName(),
                provider.providerSessionId(),
                binding.workspaceBinding(),
                generation,
                context.fencingToken(),
                createdAt,
                hardExpiresAt,
                idleExpiresAt,
                provider.state().name(),
                runtimeInstanceId,
                physicalSessionBinding(provider),
                context.preparedBinding().digest(),
                context.scope().tenantId(),
                context.scope().sourceAppId(),
                context.operationIdentity().sandboxId());
    }

    private SandboxProviderOperationResult mergeInstance(
            SandboxProviderRequestContext context,
            SandboxProviderOperationResult result,
            ManagedFunctionSessionView provider,
            Instant logicalExpiresAt
    ) {
        if (!(result instanceof SandboxProviderOperationResult.Completed completed)) {
            return result;
        }
        closeUpdate(completed.sessionUpdate());
        return new SandboxProviderOperationResult.Completed(
                instanceView(context, provider, logicalExpiresAt, Optional.empty()),
                completed.receipt(),
                new SandboxProviderSessionUpdate.Unchanged());
    }

    private SandboxProviderInstanceView instanceView(
            SandboxProviderRequestContext context,
            ManagedFunctionSessionView provider,
            Instant logicalExpiresAt,
            Optional<SandboxProviderResourceAttempt> attempt
    ) {
        Optional<Instant> physicalExpiresAt = activeOrPaused(provider.state())
                ? Optional.ofNullable(provider.expiresAt())
                : Optional.empty();
        return new SandboxProviderInstanceView(
                context.operationIdentity().sandboxId(),
                new SandboxProviderInstanceReference(provider.providerSessionId()),
                context.preparedBinding().providerScopeTag(),
                status(provider.state()),
                Optional.ofNullable(logicalExpiresAt),
                physicalExpiresAt,
                attempt);
    }

    private SandboxProviderOperationResult completed(
            SandboxProviderRequestContext context,
            SandboxProviderResultPayload payload
    ) {
        return new SandboxProviderOperationResult.Completed(
                payload,
                new SandboxProviderReceipt("cloud-session-" + context.operationIdentity().operationId(), clock.instant()),
                new SandboxProviderSessionUpdate.Unchanged());
    }

    private static SandboxProviderResourceAttempt initialAttempt(SandboxProviderRequestContext context) {
        return new SandboxProviderResourceAttempt(
                SandboxProviderResourceAttemptKind.INITIAL_CREATE,
                context.operationIdentity().operationId(),
                SandboxOperationType.SANDBOX_CREATE,
                context.operationIdentity().canonicalRequestDigest());
    }

    private static SandboxProviderResourceAttempt replacementAttempt(SandboxProviderRequestContext context) {
        return new SandboxProviderResourceAttempt(
                SandboxProviderResourceAttemptKind.SESSION_REPLACEMENT,
                context.operationIdentity().operationId(),
                SandboxOperationType.SANDBOX_RENEW,
                context.operationIdentity().canonicalRequestDigest());
    }

    private static ManagedFunctionSessionState providerState(CloudFunctionSessionMaterial material) {
        try {
            ManagedFunctionSessionState state = ManagedFunctionSessionState.valueOf(material.providerState());
            if (!activeOrPaused(state)) {
                throw new SandboxLeaseLostException("cloud-function session material has no resumable provider state");
            }
            return state == ManagedFunctionSessionState.IDLE ? ManagedFunctionSessionState.ACTIVE : state;
        } catch (IllegalArgumentException exception) {
            throw new SandboxLeaseLostException("cloud-function session material provider state is invalid");
        }
    }

    private static ManagedFunctionSessionSelector selector(ManagedFunctionSessionCommand command) {
        return new ManagedFunctionSessionSelector(
                command.target(), command.bindingDigest(), command.providerSessionId(), command.deadline(),
                command.generation(), command.fencingToken(), command.authority());
    }

    private Instant physicalExpiry(Instant logical, ManagedFunctionSessionCapabilities capabilities) {
        Instant maximum = clock.instant().plus(capabilities.maximumSessionTtl());
        return logical.isBefore(maximum) ? logical : maximum;
    }

    public static void requireCapabilities(ManagedFunctionSessionCapabilities capabilities) {
        if (!capabilities.clientDefinedSessionId()
                || !capabilities.nativePauseResume()
                || !capabilities.dynamicWorkspaceMount()) {
            throw new IllegalArgumentException(
                    "cloud sandbox target requires client session IDs, native pause/resume and persistent workspace");
        }
    }

    private static boolean active(ManagedFunctionSessionState state) {
        return state == ManagedFunctionSessionState.ACTIVE || state == ManagedFunctionSessionState.IDLE;
    }

    private static boolean activeOrPaused(ManagedFunctionSessionState state) {
        return active(state) || state == ManagedFunctionSessionState.PAUSED;
    }

    private static boolean terminal(ManagedFunctionSessionState state) {
        return state == ManagedFunctionSessionState.TERMINATED || state == ManagedFunctionSessionState.EXPIRED;
    }

    private static boolean matches(ManagedFunctionSessionState expected, ManagedFunctionSessionState actual) {
        if (expected == ManagedFunctionSessionState.ACTIVE) {
            return active(actual);
        }
        if (expected == ManagedFunctionSessionState.TERMINATED) {
            return terminal(actual);
        }
        return expected == actual;
    }

    private static ManagedFunctionSessionView unknownView(String sessionId) {
        return new ManagedFunctionSessionView(
                sessionId, ManagedFunctionSessionState.UNKNOWN, null, null, null, null, null, null);
    }

    private static String physicalSessionBinding(ManagedFunctionSessionView provider) {
        String physicalInstanceId = provider.physicalInstanceId();
        if (physicalInstanceId == null || physicalInstanceId.isBlank()) {
            throw new SandboxProtocolException(
                    "cloud-function control plane did not provide the bound physical instance identity");
        }
        return SandboxContentDigests.sha256(physicalInstanceId.getBytes(StandardCharsets.UTF_8));
    }

    private static SandboxInstanceStatus status(ManagedFunctionSessionState state) {
        return switch (state) {
            case CREATING -> SandboxInstanceStatus.PROVISIONING;
            case ACTIVE, IDLE -> SandboxInstanceStatus.RUNNING;
            case PAUSED -> SandboxInstanceStatus.PAUSED;
            case TERMINATING -> SandboxInstanceStatus.TERMINATING;
            case TERMINATED, EXPIRED -> SandboxInstanceStatus.TERMINATED;
            case UNKNOWN -> SandboxInstanceStatus.FAILED;
        };
    }

    private static SandboxProviderOperationResult unknown(String code) {
        return new SandboxProviderOperationResult.AcceptanceUnknown(new SandboxError(
                code,
                SandboxErrorCategory.ACCEPTANCE_UNKNOWN,
                "cloud-function session outcome requires reconciliation",
                false));
    }

    private static SandboxProviderOperationResult rejected(String code, String message) {
        return new SandboxProviderOperationResult.Rejected(new SandboxError(
                code, SandboxErrorCategory.PERMANENT, message, false));
    }

    private static RuntimeException failure(SandboxProviderOperationResult result) {
        if (result instanceof SandboxProviderOperationResult.Rejected rejected) {
            return new SandboxException(rejected.error());
        }
        if (result instanceof SandboxProviderOperationResult.AcceptanceUnknown unknown) {
            return new SandboxException(unknown.error());
        }
        return new SandboxProtocolException("cloud-function runtime operation did not complete synchronously");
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
            throw new SandboxProtocolException("cloud-function provider operation type does not match method");
        }
    }

    private static String digest(String value) {
        return SandboxContentDigests.sha256(value.getBytes(StandardCharsets.UTF_8));
    }
}
