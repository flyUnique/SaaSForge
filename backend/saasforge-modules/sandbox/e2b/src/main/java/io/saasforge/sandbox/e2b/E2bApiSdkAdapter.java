package io.saasforge.sandbox.e2b;

import io.saasforge.sandbox.core.runtime.SandboxInstanceStatus;
import io.saasforge.sandbox.core.runtime.SandboxLeaseLostException;
import io.saasforge.sandbox.core.runtime.SandboxOperationType;
import io.saasforge.sandbox.core.runtime.SandboxProtocolException;
import io.saasforge.sandbox.core.runtime.SandboxProviderEffectPhase;
import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;
import io.saasforge.sandbox.e2b.E2bControlModels.E2bBoundedSelector;
import io.saasforge.sandbox.e2b.E2bControlModels.E2bControlSession;
import io.saasforge.sandbox.e2b.E2bControlModels.E2bCreateCommand;
import io.saasforge.sandbox.e2b.E2bControlModels.E2bRestoreCommand;
import io.saasforge.sandbox.e2b.E2bProviderBindingCodec.ValidatedBinding;
import io.saasforge.sandbox.port.SandboxPortLeaseAuthority;
import io.saasforge.sandbox.port.SandboxProviderCredentialPort;
import io.saasforge.sandbox.port.SandboxProviderCredentialReference;
import io.saasforge.sandbox.provider.SandboxContentDigests;
import io.saasforge.sandbox.provider.SandboxPortHttpRequest;
import io.saasforge.sandbox.provider.SandboxPreparedProviderBinding;
import io.saasforge.sandbox.provider.SandboxProviderEffectState;
import io.saasforge.sandbox.provider.SandboxProviderHealth;
import io.saasforge.sandbox.provider.SandboxProviderOperationResult;
import io.saasforge.sandbox.provider.SandboxProviderEffectRecorder;
import io.saasforge.sandbox.provider.SandboxProviderOperationIdentity;
import io.saasforge.sandbox.provider.SandboxProviderPreparationContext;
import io.saasforge.sandbox.provider.SandboxProviderReceipt;
import io.saasforge.sandbox.provider.SandboxProviderRequestContext;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxConnectProviderRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxCreateProviderRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxFileListRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxFileMkdirRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxFileMoveRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxFileReadRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxFileRemoveRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxFileStatRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxFileWatchAction;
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
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProviderRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxRenewProviderRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxResumeProviderRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxSnapshotCreateRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxSnapshotRestoreRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxUsageReadRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxWorkspacePath;
import io.saasforge.sandbox.provider.SandboxProviderResourceAttempt;
import io.saasforge.sandbox.provider.SandboxProviderResourceAttemptKind;
import io.saasforge.sandbox.provider.SandboxProviderResultPayload;
import io.saasforge.sandbox.provider.SandboxProviderSessionMaterial;
import io.saasforge.sandbox.provider.SandboxProviderSessionUpdate;
import io.saasforge.sandbox.provider.SandboxProviderUsage;
import io.saasforge.sandbox.provider.SandboxProviderViews.SandboxFileEntry;
import io.saasforge.sandbox.provider.SandboxProviderViews.SandboxFileReadResult;
import io.saasforge.sandbox.provider.SandboxProviderViews.SandboxFileStat;
import io.saasforge.sandbox.provider.SandboxProviderViews.SandboxFileWatch;
import io.saasforge.sandbox.provider.SandboxProviderViews.SandboxFileWatchEvent;
import io.saasforge.sandbox.provider.SandboxProviderViews.SandboxPortLeaseView;
import io.saasforge.sandbox.provider.SandboxProviderViews.SandboxProcessAttachment;
import io.saasforge.sandbox.provider.SandboxProviderViews.SandboxProviderInstanceView;
import io.saasforge.sandbox.provider.SandboxProviderViews.SandboxProviderProcessView;
import io.saasforge.sandbox.provider.SandboxProviderViews.SandboxProviderSnapshotView;
import filesystem.FilesystemOuterClass;
import process.ProcessOuterClass;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;

public final class E2bApiSdkAdapter implements E2bSandboxClient {

    private static final Duration MAX_PHYSICAL_TTL = Duration.ofHours(24);
    private static final String CONTROL_CREDENTIAL_PURPOSE = "e2b-control";

    private final E2bProviderBindingCodec bindingCodec;
    private final E2bSessionMaterialCodec sessionCodec;
    private final E2bControlPlaneClient fixedControl;
    private final E2bProcessConnectClient process;
    private final E2bFilesystemConnectClient filesystem;
    private final E2bEnvdRestClient envd;
    private final E2bFileCommandClient fileCommands;
    private final E2bGuardedProcessClient guardedProcesses;
    private final E2bPortHttpTransport portHttp;
    private final SandboxProviderCredentialPort credentialPort;
    private final SandboxPortLeaseAuthority portLeases;
    private final E2bSandboxProperties properties;
    private final E2bEndpointResolver endpointResolver;
    private final E2bErrorMapper errorMapper;
    private final Clock clock;

    public E2bApiSdkAdapter(
            E2bProviderBindingCodec bindingCodec,
            E2bSessionMaterialCodec sessionCodec,
            E2bProcessConnectClient process,
            E2bFilesystemConnectClient filesystem,
            E2bEnvdRestClient envd,
            SandboxProviderCredentialPort credentialPort,
            SandboxPortLeaseAuthority portLeases,
            E2bSandboxProperties properties,
            Clock clock
    ) {
        this(bindingCodec, sessionCodec, null, process, filesystem, envd, credentialPort, portLeases, properties, clock);
    }

    E2bApiSdkAdapter(
            E2bProviderBindingCodec bindingCodec,
            E2bSessionMaterialCodec sessionCodec,
            E2bControlPlaneClient fixedControl,
            E2bProcessConnectClient process,
            E2bFilesystemConnectClient filesystem,
            E2bEnvdRestClient envd,
            SandboxProviderCredentialPort credentialPort,
            SandboxPortLeaseAuthority portLeases,
            E2bSandboxProperties properties,
            Clock clock
    ) {
        this(bindingCodec, sessionCodec, fixedControl, process, filesystem, envd, credentialPort, portLeases,
                properties, clock, new E2bPortHttpTransport(properties.getRequestTimeout(), clock, false));
    }

    E2bApiSdkAdapter(
            E2bProviderBindingCodec bindingCodec, E2bSessionMaterialCodec sessionCodec,
            E2bControlPlaneClient fixedControl, E2bProcessConnectClient process,
            E2bFilesystemConnectClient filesystem, E2bEnvdRestClient envd, SandboxProviderCredentialPort credentialPort,
            SandboxPortLeaseAuthority portLeases, E2bSandboxProperties properties, Clock clock,
            E2bPortHttpTransport portHttp
    ) {
        this.bindingCodec = Objects.requireNonNull(bindingCodec, "bindingCodec must not be null");
        this.sessionCodec = Objects.requireNonNull(sessionCodec, "sessionCodec must not be null");
        this.fixedControl = fixedControl;
        this.process = Objects.requireNonNull(process, "process must not be null");
        this.filesystem = Objects.requireNonNull(filesystem, "filesystem must not be null");
        this.envd = Objects.requireNonNull(envd, "envd must not be null");
        this.fileCommands = new E2bFileCommandClient(process);
        this.guardedProcesses = new E2bGuardedProcessClient(process, clock);
        this.portHttp = Objects.requireNonNull(portHttp, "portHttp must not be null");
        this.credentialPort = Objects.requireNonNull(credentialPort, "credentialPort must not be null");
        this.portLeases = Objects.requireNonNull(portLeases, "portLeases must not be null");
        this.properties = Objects.requireNonNull(properties, "properties must not be null");
        this.properties.validate();
        this.endpointResolver = new E2bEndpointResolver(URI.create("https://api.e2b.app"));
        this.errorMapper = new E2bErrorMapper();
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    @Override
    public SandboxPreparedProviderBinding prepareCreateBinding(
            SandboxProviderPreparationContext context,
            SandboxCreateProviderRequest request
    ) {
        return bindingCodec.prepareCreateBinding(context, request);
    }

    @Override
    public SandboxProviderHealth health(SandboxProviderRequestContext context) {
        try {
            ValidatedBinding binding = binding(context);
            return withSession(context, null, binding, session -> {
                E2bControlSession remote = control(context, binding, "e2b-health-control",
                        client -> client.inspect(session.view().sandboxId(), context.deadline()));
                boolean ready = remote.state() != E2bControlModels.State.UNKNOWN
                        && envd.health(session.endpoint(), context.deadline());
                return new SandboxProviderHealth(ready, ready
                        ? "E2B control and envd endpoints are healthy"
                        : "E2B sandbox is not ready");
            });
        } catch (RuntimeException exception) {
            return new SandboxProviderHealth(false, "E2B control or envd endpoint is unavailable");
        }
    }

    @Override
    public void validateRouteConfiguration(String snapshot) {
        bindingCodec.validateRoute(snapshot);
    }

    @Override
    public String initialRouteSnapshot() {
        return "{}";
    }

    @Override
    public SandboxProviderHealth testConnection(SandboxRuntimeScope scope, String snapshot) {
        try {
            bindingCodec.validateRoute(snapshot);
            E2bBoundedSelector selector = new E2bBoundedSelector(Map.of("saasforge.probe", "connection"), 1);
            E2bProviderBindingCodec.ValidatedRoute route = bindingCodec.validatedRoute(snapshot);
            control(null, null, scope, route.controlBaseUri(), route.apiKeyReference(), route.templateId(),
                    client -> client.list(selector, clock.instant().plusSeconds(10)));
            return new SandboxProviderHealth(true, "E2B control API is reachable");
        } catch (RuntimeException exception) {
            return new SandboxProviderHealth(false, "E2B control API is unavailable");
        }
    }

    @Override
    public SandboxProviderHealth testConnection(SandboxProviderCredentialPort.Candidate candidate) {
        try {
            var route = bindingCodec.validatedRoute(candidate.snapshot());
            var selector = new E2bBoundedSelector(Map.of("saasforge.probe", "connection"), 1);
            control(null, candidate, null, route.controlBaseUri(), route.apiKeyReference(), route.templateId(),
                    client -> client.list(selector, candidate.deadline()));
            return new SandboxProviderHealth(true, "E2B control API is reachable");
        } catch (RuntimeException exception) {
            return new SandboxProviderHealth(false, "E2B control API is unavailable");
        }
    }

    @Override
    public SandboxProviderOperationResult usage(
            SandboxProviderRequestContext context,
            SandboxUsageReadRequest request
    ) {
        requireOperation(context, SandboxOperationType.USAGE_READ);
        ValidatedBinding binding = binding(context);
        return withSession(context, request.instance(), binding, session -> {
            E2bControlModels.E2bControlMetrics metrics = control(
                    context, binding, "e2b-metrics",
                    client -> client.metrics(session.view().sandboxId(), context.deadline()));
            Map<String, String> dimensions = new LinkedHashMap<>(metrics.dimensions());
            dimensions.put("sandboxId", session.view().sandboxId());
            dimensions.put("generation", Long.toString(session.view().generation()));
            return completed(context, new SandboxProviderUsage(metrics.counters(), dimensions), unchanged());
        });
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
        ValidatedBinding binding = binding(context);
        SandboxProviderResourceAttempt attempt = attempt(context, SandboxProviderResourceAttemptKind.INITIAL_CREATE);
        Map<String, String> metadata = metadata(context, attempt);
        E2bControlSession remote;
        SandboxProviderEffectState effect = context.effectRecorder().current();
        if (recoveryOnly || effect.phase() != SandboxProviderEffectPhase.NOT_STARTED) {
            if (effect.phase() == SandboxProviderEffectPhase.CLEANUP_PENDING) {
                return failure(new E2bControlPlaneException(0, true), true);
            }
            try {
                List<E2bControlSession> matches = control(context, binding, "e2b-create-reconcile",
                        client -> client.list(new E2bBoundedSelector(metadata, 2), context.deadline()));
                if (matches.size() != 1) {
                    return failure(new E2bControlPlaneException(0, true), true);
                }
                E2bControlSession listed = matches.getFirst();
                String reference = effect.providerReferenceDigest();
                boolean pendingCreate = digest(context.preparedBinding().digest()).equals(reference);
                if (!binding.templateId().equals(listed.templateId())
                        || !listed.metadata().entrySet().containsAll(metadata.entrySet())
                        || listed.state() != E2bControlModels.State.RUNNING
                        || listed.expiresAt().filter(expiry -> !expiry.isAfter(clock.instant())).isPresent()
                        || reference != null && !pendingCreate && !digest(listed.sandboxId()).equals(reference)) {
                    return failure(new E2bControlPlaneException(0, true), true);
                }
                if (effect.phase() != SandboxProviderEffectPhase.COMPLETE) {
                    if (effect.phase() == SandboxProviderEffectPhase.NOT_STARTED) {
                        context.effectRecorder().advance(effect.version(), SandboxProviderEffectPhase.RECONCILING, null);
                    }
                    confirm(context, SandboxProviderEffectPhase.CONTROL_PLANE_CONFIRMED, listed.sandboxId());
                }
                remote = control(context, binding, "e2b-create-reconnect",
                        client -> client.connect(listed.sandboxId(), context.deadline()));
                if (!listed.sandboxId().equals(remote.sandboxId())
                        || !listed.templateId().equals(remote.templateId())
                        || remote.state() != E2bControlModels.State.RUNNING) {
                    return failure(new E2bControlPlaneException(0, true), true);
                }

            } catch (RuntimeException exception) {
                // A failed recovery read cannot prove that the earlier create failed.
                return failure(new E2bControlPlaneException(0, true), true);
            }
        } else {
            begin(context, SandboxProviderEffectPhase.CONTROL_PLANE_PENDING, context.preparedBinding().digest());
            try {
                remote = control(context, binding, "e2b-create", client -> client.create(
                        new E2bCreateCommand(binding.templateId(), request.ttl(), metadata, context.deadline(),
                                binding.canonicalPayload().executionPolicy().networkAllowed())));
            } catch (RuntimeException exception) {
                return failure(exception, true);
            }
        }
        if (effect.phase() != SandboxProviderEffectPhase.COMPLETE) {
            SandboxProviderEffectState current = context.effectRecorder().current();
            if (current.phase() != SandboxProviderEffectPhase.CONTROL_PLANE_PENDING
                    && current.phase() != SandboxProviderEffectPhase.CONTROL_PLANE_CONFIRMED
                    && current.phase() != SandboxProviderEffectPhase.RECONCILING) {
                context.effectRecorder().advance(current.version(), SandboxProviderEffectPhase.RECONCILING,
                        current.providerReferenceDigest());
            }
            confirm(context, SandboxProviderEffectPhase.CONTROL_PLANE_CONFIRMED, remote.sandboxId());
        }
        SandboxProviderSessionUpdate.Replace update = newSession(context, remote, request.ttl(), 1L, null);
        completeEffect(context, remote.sandboxId());
        return completed(context, instance(
                context, remote, Optional.of(context.issuedAt().plus(request.ttl())), Optional.of(attempt)), update);
    }

    @Override
    public Optional<SandboxProviderOperationResult> reconcileControl(SandboxProviderRequestContext context,
            SandboxProviderRequest request, Instant originalRequestedAt) {
        if (request instanceof SandboxSnapshotRestoreRequest) {
            // E2B restores create a new physical sandbox. The active reference cannot prove the replacement.
            return Optional.of(failure(new E2bControlPlaneException(0, true), true));
        }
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
        SandboxProviderOperationResult unknown = failure(new E2bControlPlaneException(0, true), true);
        String effectReference = context.effectRecorder().current().providerReferenceDigest();
        if (request instanceof SandboxSnapshotCreateRequest snapshot) {
            if (effectReference == null || digest(instance.value()).equals(effectReference)) return Optional.of(unknown);
            ValidatedBinding binding = binding(context);
            return Optional.of(withSession(context, instance, binding,
                    session -> recoverSnapshot(context, binding, snapshot, effectReference, unknown)));
        }
        if (!digest(instance.value()).equals(effectReference)) {
            return Optional.of(unknown);
        }
        ValidatedBinding binding = binding(context);
        return Optional.of(withSession(context, instance, binding, session -> {
            E2bControlSession remote;
            try {
                remote = control(context, binding, "e2b-control-readback",
                        client -> client.inspect(instance.value(), context.deadline()));
            } catch (RuntimeException exception) {
                if (request instanceof SandboxKillProviderRequest
                        && exception instanceof E2bControlPlaneException api && api.statusCode() == 404) {
                    completeControlReadback(context, instance.value());
                    return terminated(context, instance);
                }
                return unknown;
            }
            if (!instance.value().equals(remote.sandboxId())
                    || !context.preparedBinding().providerScopeTag().equals(remote.metadata().get("saasforge.scope"))) {
                return unknown;
            }
            if (request instanceof SandboxPauseProviderRequest && remote.state() == E2bControlModels.State.PAUSED) {
                completeControlReadback(context, instance.value());
                return completed(context, instance(context, remote, Optional.empty()), unchanged());
            }
            if (request instanceof SandboxRenewProviderRequest renew) {
                return recoverRenewal(context, renew, originalRequestedAt, session.view(), remote, unknown);
            }
            // Inspect does not return the traffic token needed to prove a fresh connect or resume session.
            return unknown;
        }));
    }

    private SandboxProviderOperationResult recoverSnapshot(SandboxProviderRequestContext context, ValidatedBinding binding,
            SandboxSnapshotCreateRequest request, String effectReference, SandboxProviderOperationResult unknown) {
        List<E2bControlModels.E2bSnapshot> matches;
        try {
            matches = control(context, binding, "e2b-snapshot-readback",
                    client -> client.findSnapshots(request.instance().value(), request.name(), context.deadline())).stream()
                    // The list may also return a mutable team/name alias. Only the raw template ID is durable.
                    .filter(snapshot -> snapshot.id().matches("[A-Za-z0-9_-]+:default"))
                    .filter(snapshot -> effectReference.equals(digest(snapshot.id()))).toList();
        } catch (RuntimeException exception) {
            return unknown;
        }
        if (matches.size() != 1) return unknown;
        String snapshotId = matches.getFirst().id();
        completeControlReadback(context, snapshotId);
        return completed(context, new SandboxProviderSnapshotView(
                context.operationIdentity().operationId(), snapshotId, effectReference), unchanged());
    }

    private SandboxProviderOperationResult recoverRenewal(SandboxProviderRequestContext context,
            SandboxRenewProviderRequest renew, Instant originalRequestedAt, E2bSessionCredentials.View old,
            E2bControlSession remote, SandboxProviderOperationResult unknown) {
        Instant expiry = remote.expiresAt().orElse(null);
        Instant cap = originalRequestedAt.plus(MAX_PHYSICAL_TTL);
        Instant minimum = renew.expiresAt().isBefore(cap) ? renew.expiresAt() : cap;
        if (expiry == null || !expiry.isAfter(context.deadline()) || expiry.equals(old.physicalExpiresAt())
                || expiry.isBefore(minimum.minusSeconds(1)) || expiry.isAfter(renew.expiresAt().plusSeconds(1))
                || remote.state() != E2bControlModels.State.RUNNING && remote.state() != E2bControlModels.State.PAUSED) {
            return unknown;
        }
        var update = newSession(context, remote, Duration.between(clock.instant(), expiry), old.generation(), old);
        completeControlReadback(context, remote.sandboxId());
        return completed(context, instance(context, remote, Optional.of(renew.expiresAt()), Optional.empty()), update);
    }

    private void completeControlReadback(SandboxProviderRequestContext context, String physicalId) {
        if (context.effectRecorder().current().phase() != SandboxProviderEffectPhase.COMPLETE) {
            confirm(context, SandboxProviderEffectPhase.CONTROL_PLANE_CONFIRMED, physicalId);
            completeEffect(context, physicalId);
        }
    }

    private SandboxProviderOperationResult terminated(SandboxProviderRequestContext context,
            SandboxProviderInstanceReference instance) {
        return completed(context, new SandboxProviderInstanceView(
                context.operationIdentity().sandboxId(), instance,
                context.preparedBinding().providerScopeTag(), SandboxInstanceStatus.TERMINATED),
                new SandboxProviderSessionUpdate.Clear());
    }

    @Override
    public SandboxProviderOperationResult inspect(
            SandboxProviderRequestContext context,
            SandboxInspectProviderRequest request
    ) {
        requireOperation(context, SandboxOperationType.SANDBOX_INSPECT);
        ValidatedBinding binding = binding(context);
        return withSession(context, request.instance(), binding, session -> {
            E2bControlSession remote = control(context, binding, "e2b-inspect",
                    client -> client.inspect(session.view().sandboxId(), context.deadline()));
            return completed(context, instance(context, remote, Optional.empty()), unchanged());
        });
    }

    @Override
    public SandboxProviderOperationResult connect(
            SandboxProviderRequestContext context,
            SandboxConnectProviderRequest request
    ) {
        requireOperation(context, SandboxOperationType.SANDBOX_CONNECT);
        ValidatedBinding binding = binding(context);
        return withSession(context, request.instance(), binding, old -> {
            begin(context, SandboxProviderEffectPhase.CONTROL_PLANE_PENDING, old.view().sandboxId());
            E2bControlSession remote;
            try {
                remote = control(context, binding, "e2b-connect",
                        client -> client.connect(old.view().sandboxId(), context.deadline()));
            } catch (RuntimeException exception) {
                return failure(exception, true);
            }
            confirm(context, SandboxProviderEffectPhase.CONTROL_PLANE_CONFIRMED, remote.sandboxId());
            SandboxProviderSessionUpdate.Replace update = newSession(
                    context, remote, remaining(old.view().physicalExpiresAt()), old.view().generation(), old.view());
            completeEffect(context, remote.sandboxId());
            return completed(context, instance(context, merge(remote, old.view()), Optional.empty()), update);
        });
    }

    @Override
    public SandboxProviderOperationResult renew(
            SandboxProviderRequestContext context,
            SandboxRenewProviderRequest request
    ) {
        requireOperation(context, SandboxOperationType.SANDBOX_RENEW);
        ValidatedBinding binding = binding(context);
        return withSession(context, request.instance(), binding, old -> {
            begin(context, SandboxProviderEffectPhase.CONTROL_PLANE_PENDING, old.view().sandboxId());
            E2bControlSession remote;
            try {
                remote = control(context, binding, "e2b-renew",
                        client -> client.renew(old.view().sandboxId(), request.expiresAt(), context.deadline()));
            } catch (RuntimeException exception) {
                return failure(exception, true);
            }
            confirm(context, SandboxProviderEffectPhase.CONTROL_PLANE_CONFIRMED, remote.sandboxId());
            E2bControlSession merged = merge(remote, old.view());
            SandboxProviderSessionUpdate.Replace update = newSession(
                    context, merged, Duration.between(clock.instant(), request.expiresAt()),
                    old.view().generation(), old.view());
            completeEffect(context, remote.sandboxId());
            return completed(context, instance(context, merged, Optional.of(request.expiresAt()), Optional.empty()), update);
        });
    }

    @Override
    public SandboxProviderOperationResult pause(
            SandboxProviderRequestContext context,
            SandboxPauseProviderRequest request
    ) {
        requireOperation(context, SandboxOperationType.SANDBOX_PAUSE);
        ValidatedBinding binding = binding(context);
        return withSession(context, request.instance(), binding, session -> lifecycleMutation(
                context, session.view().sandboxId(), () -> control(context, binding, "e2b-pause",
                        client -> client.pause(session.view().sandboxId(), context.deadline())), unchanged()));
    }

    @Override
    public SandboxProviderOperationResult resume(
            SandboxProviderRequestContext context,
            SandboxResumeProviderRequest request
    ) {
        requireOperation(context, SandboxOperationType.SANDBOX_RESUME);
        ValidatedBinding binding = binding(context);
        return withSession(context, request.instance(), binding, old -> {
            begin(context, SandboxProviderEffectPhase.CONTROL_PLANE_PENDING, old.view().sandboxId());
            E2bControlSession remote;
            try {
                remote = control(context, binding, "e2b-resume",
                        client -> client.resume(old.view().sandboxId(), context.deadline()));
            } catch (RuntimeException exception) {
                return failure(exception, true);
            }
            confirm(context, SandboxProviderEffectPhase.CONTROL_PLANE_CONFIRMED, remote.sandboxId());
            E2bControlSession merged = merge(remote, old.view());
            SandboxProviderSessionUpdate.Replace update = newSession(
                    context, merged, MAX_PHYSICAL_TTL, old.view().generation(), old.view());
            completeEffect(context, remote.sandboxId());
            return completed(context, instance(context, merged, Optional.empty()), update);
        });
    }

    @Override
    public SandboxProviderOperationResult kill(
            SandboxProviderRequestContext context,
            SandboxKillProviderRequest request
    ) {
        requireOperation(context, SandboxOperationType.SANDBOX_KILL);
        ValidatedBinding binding = binding(context);
        return withSession(context, request.instance(), binding, session -> {
            begin(context, SandboxProviderEffectPhase.CONTROL_PLANE_PENDING, session.view().sandboxId());
            try {
                control(context, binding, "e2b-kill", client -> {
                    client.kill(session.view().sandboxId(), context.deadline());
                    return null;
                });
            } catch (RuntimeException exception) {
                if (!(exception instanceof E2bControlPlaneException controlFailure)
                        || controlFailure.statusCode() != 404) {
                    return failure(exception, true);
                }
            }
            confirm(context, SandboxProviderEffectPhase.CONTROL_PLANE_CONFIRMED, session.view().sandboxId());
            completeEffect(context, session.view().sandboxId());
            return terminated(context, request.instance());
        });
    }

    @Override
    public List<SandboxProviderInstanceView> list(
            SandboxProviderRequestContext context,
            SandboxProviderListRequest request
    ) {
        requireOperation(context, SandboxOperationType.SANDBOX_LIST);
        ValidatedBinding binding = binding(context);
        List<SandboxProviderInstanceView> result = new ArrayList<>();
        for (SandboxProviderInstanceSelector selector : request.selectors()) {
            if (result.size() >= request.limit()) {
                break;
            }
            Map<String, String> metadata = selector.resourceAttempt()
                    .map(value -> bindingCodec.recoveryMetadata(
                            context.scope(), selector.logicalSandboxId(), context.preparedBinding().digest(), value))
                    .orElseGet(() -> Map.of("saasforge.scope", selector.providerScopeTag()));
            List<E2bControlSession> candidates = control(context, binding, "e2b-list",
                    client -> client.list(new E2bBoundedSelector(metadata, Math.min(100, request.limit())),
                            context.deadline()));
            candidates.stream()
                    .filter(candidate -> candidate.metadata().entrySet().containsAll(metadata.entrySet()))
                    .filter(candidate -> selector.expectedReference()
                            .map(reference -> reference.value().equals(candidate.sandboxId())).orElse(true))
                    .findFirst()
                    .ifPresent(candidate -> result.add(new SandboxProviderInstanceView(
                            selector.logicalSandboxId(), new SandboxProviderInstanceReference(candidate.sandboxId()),
                            selector.providerScopeTag(), status(candidate.state()), Optional.empty(),
                            candidate.expiresAt(),
                            selector.resourceAttempt())));
        }
        return request.validateResult(result);
    }

    @Override
    public SandboxProviderOperationResult start(
            SandboxProviderRequestContext context,
            SandboxProcessStartRequest request
    ) {
        requireOperation(context, SandboxOperationType.PROCESS_START);
        ValidatedBinding binding = binding(context);
        return withSession(context, request.instance(), binding, session -> {
            Map<String, String> environment = new LinkedHashMap<>();
            SandboxProviderProcessView state;
            SandboxProviderEffectPhase effect = context.effectRecorder().current().phase();
            try {
                if (effect != SandboxProviderEffectPhase.NOT_STARTED) {
                    if (effect == SandboxProviderEffectPhase.RECONCILING) {
                        begin(context, SandboxProviderEffectPhase.DATA_PLANE_PENDING, session.view().sandboxId());
                    }
                    state = guardedProcesses.recover(session.endpoint(), request.logicalProcessId(), context.deadline());
                    if (state.status().equals("STARTING")) {
                        state = guardedProcesses.awaitReady(session.endpoint(), request.logicalProcessId(),
                                pid(state.providerProcessId()), context.deadline());
                    }
                } else {
                    environment.putAll(request.environmentLiterals());
                    begin(context, SandboxProviderEffectPhase.DATA_PLANE_PENDING, session.view().sandboxId());
                    state = guardedProcesses.start(session.endpoint(), request,
                            binding.canonicalPayload().executionPolicy(), environment, context.deadline());
                }
            } catch (RuntimeException exception) {
                return failure(exception, true);
            } finally {
                environment.replaceAll((key, value) -> "");
                environment.clear();
            }
            if (context.effectRecorder().current().phase() != SandboxProviderEffectPhase.COMPLETE) {
                confirm(context, SandboxProviderEffectPhase.DATA_PLANE_CONFIRMED, state.providerProcessId());
                completeEffect(context, session.view().sandboxId());
            }
            return completed(context, state, unchanged());
        });
    }

    @Override
    public List<SandboxProviderProcessView> list(
            SandboxProviderRequestContext context,
            SandboxProcessListRequest request
    ) {
        requireOperation(context, SandboxOperationType.PROCESS_LIST);
        ValidatedBinding binding = binding(context);
        return withSession(context, request.instance(), binding, session -> request.validateResult(
                process.list(session.endpoint().asRoot(), context.deadline()).getProcessesList().stream()
                        .filter(E2bApiSdkAdapter::hasLogicalProcessTag)
                        .limit(request.limit())
                        .map(info -> guardedProcesses.inspect(session.endpoint(), logicalProcessId(info),
                                info.getPid(), context.deadline()))
                        .toList()));
    }

    @Override
    public SandboxProviderProcessView inspect(
            SandboxProviderRequestContext context,
            SandboxProcessInspectRequest request
    ) {
        requireOperation(context, SandboxOperationType.PROCESS_INSPECT);
        return findProcess(context, request.instance(), request.logicalProcessId(), request.process().value());
    }

    @Override
    public SandboxProcessAttachment attach(
            SandboxProviderRequestContext context,
            SandboxProcessAttachRequest request
    ) {
        requireOperation(context, SandboxOperationType.PROCESS_ATTACH);
        ValidatedBinding binding = binding(context);
        return withSession(context, request.instance(), binding, session -> guardedProcesses.output(
                session.endpoint(), request, pid(request.process().value()), context.deadline()));
    }

    @Override
    public SandboxProviderOperationResult input(
            SandboxProviderRequestContext context,
            SandboxProcessInputRequest request
    ) {
        requireOperation(context, SandboxOperationType.PROCESS_INPUT);
        if (!SandboxContentDigests.sha256(request.bytes()).equals(request.chunkDigest())) {
            throw new SandboxProtocolException("process input chunk digest is invalid");
        }
        if (context.effectRecorder().current().phase() == SandboxProviderEffectPhase.RECONCILING) {
            return failure(new E2bDataPlaneException(
                    "E2B process input acceptance could not be confirmed",
                    0, "acceptance_unknown", true), true);
        }
        return dataMutation(context, request.instance(), session -> guardedProcesses.control(session.endpoint(),
                request.logicalProcessId(), pid(request.process().value()), "input",
                Map.of("operationId", context.operationIdentity().operationId().toString(),
                        "deadlineEpochMillis", context.deadline().toEpochMilli(),
                        "dataBase64", Base64.getEncoder().encodeToString(request.bytes())), context.deadline(), true));
    }

    @Override
    public SandboxProviderOperationResult closeInput(
            SandboxProviderRequestContext context,
            SandboxProcessCloseInputRequest request
    ) {
        requireOperation(context, SandboxOperationType.PROCESS_CLOSE_INPUT);
        return dataMutation(context, request.instance(), session -> guardedProcesses.control(session.endpoint(),
                request.logicalProcessId(), pid(request.process().value()), "close_input",
                Map.of("operationId", context.operationIdentity().operationId().toString(),
                        "deadlineEpochMillis", context.deadline().toEpochMilli()), context.deadline(), true));
    }

    @Override
    public SandboxProviderOperationResult signal(
            SandboxProviderRequestContext context,
            SandboxProcessSignalRequest request
    ) {
        requireOperation(context, SandboxOperationType.PROCESS_SIGNAL);
        String signal = signal(request.signal());
        return dataMutation(context, request.instance(), session -> guardedProcesses.control(session.endpoint(),
                request.logicalProcessId(), pid(request.process().value()), "signal",
                Map.of("signal", signal),
                context.deadline(), true));
    }

    @Override
    public SandboxProviderOperationResult resize(
            SandboxProviderRequestContext context,
            SandboxProcessResizeRequest request
    ) {
        requireOperation(context, SandboxOperationType.PROCESS_RESIZE);
        return dataMutation(context, request.instance(), session -> guardedProcesses.control(session.endpoint(),
                request.logicalProcessId(), pid(request.process().value()), "resize",
                Map.of("columns", request.columns(), "rows", request.rows()), context.deadline(), true));
    }

    @Override
    public SandboxProviderOperationResult waitForExit(
            SandboxProviderRequestContext context,
            SandboxProcessWaitRequest request
    ) {
        requireOperation(context, SandboxOperationType.PROCESS_WAIT);
        ValidatedBinding binding = binding(context);
        return withSession(context, request.instance(), binding, session -> {
            Instant deadline = min(context.deadline(), clock.instant().plus(request.timeout()));
            return completed(context, guardedProcesses.awaitExit(session.endpoint(), request.logicalProcessId(),
                    pid(request.process().value()), deadline), unchanged());
        });
    }

    @Override
    public SandboxProviderOperationResult kill(
            SandboxProviderRequestContext context,
            SandboxProcessKillRequest request
    ) {
        requireOperation(context, SandboxOperationType.PROCESS_KILL);
        ValidatedBinding binding = binding(context);
        return withSession(context, request.instance(), binding, session -> {
            try {
                if (context.effectRecorder().current().phase() == SandboxProviderEffectPhase.NOT_STARTED) {
                    begin(context, SandboxProviderEffectPhase.DATA_PLANE_PENDING, session.view().sandboxId());
                    guardedProcesses.control(session.endpoint(), request.logicalProcessId(), pid(request.process().value()),
                            "kill", Map.of(), context.deadline(), true);
                }
                var view = guardedProcesses.awaitExit(session.endpoint(), request.logicalProcessId(),
                        pid(request.process().value()), context.deadline());
                if (context.effectRecorder().current().phase() != SandboxProviderEffectPhase.COMPLETE) {
                    confirm(context, SandboxProviderEffectPhase.DATA_PLANE_CONFIRMED, session.view().sandboxId());
                    completeEffect(context, session.view().sandboxId());
                }
                return completed(context, view, unchanged());
            } catch (RuntimeException exception) { return failure(exception, true); }
        });
    }

    @Override
    public SandboxFileStat stat(SandboxProviderRequestContext context, SandboxFileStatRequest request) {
        requireOperation(context, SandboxOperationType.FILE_STAT);
        ValidatedBinding binding = binding(context);
        return withSession(context, request.instance(), binding, session ->
                fileCommands.stat(session.endpoint(), request.path(), context.deadline()));
    }

    @Override
    public SandboxFileReadResult read(SandboxProviderRequestContext context, SandboxFileReadRequest request) {
        requireOperation(context, SandboxOperationType.FILE_READ);
        ValidatedBinding binding = binding(context);
        return withSession(context, request.instance(), binding, session -> fileCommands.read(
                session.endpoint(), request.path(), request.offset(), request.maximumBytes(), context.deadline()));
    }

    @Override
    public SandboxProviderOperationResult write(SandboxProviderRequestContext context, SandboxFileWriteRequest request) {
        requireOperation(context, SandboxOperationType.FILE_WRITE);
        if (!SandboxContentDigests.sha256(request.bytes()).equals(request.chunkDigest())) {
            throw new SandboxProtocolException("file write chunk digest is invalid");
        }
        ValidatedBinding binding = binding(context);
        return withSession(context, request.instance(), binding, session -> dataMutation(context, session, ignored -> {
            fileCommands.write(session.endpoint(), request.path(), request.bytes(), request.offset(),
                    request.finalChunk(), request.wholeFileDigest(), context.deadline());
            return null;
        }));
    }

    @Override
    public Optional<SandboxProviderOperationResult.Completed> recoverConfirmedWrite(SandboxProviderOperationIdentity operation,
            SandboxFileWriteRequest request, SandboxProviderEffectRecorder effects) {
        var effect = effects.current();
        String referenceDigest = digest(request.instance().value());
        if (operation.operationType() != SandboxOperationType.FILE_WRITE || !referenceDigest.equals(effect.providerReferenceDigest())
                || (effect.phase() != SandboxProviderEffectPhase.DATA_PLANE_CONFIRMED && effect.phase() != SandboxProviderEffectPhase.COMPLETE)) {
            return Optional.empty();
        }
        if (effect.phase() == SandboxProviderEffectPhase.DATA_PLANE_CONFIRMED) {
            effects.advance(effect.version(), SandboxProviderEffectPhase.COMPLETE, referenceDigest);
        }
        return Optional.of(new SandboxProviderOperationResult.Completed(
                new SandboxProviderResultPayload.Empty(), receipt(operation.operationId()), unchanged()));
    }

    @Override
    public SandboxProviderOperationResult mkdir(SandboxProviderRequestContext context, SandboxFileMkdirRequest request) {
        requireOperation(context, SandboxOperationType.FILE_MKDIR);
        return dataMutation(context, request.instance(), session -> {
            fileCommands.mkdir(session.endpoint(), request.path(), request.createParents(), context.deadline());
            return null;
        });
    }

    @Override
    public List<SandboxFileEntry> list(SandboxProviderRequestContext context, SandboxFileListRequest request) {
        requireOperation(context, SandboxOperationType.FILE_LIST);
        ValidatedBinding binding = binding(context);
        return withSession(context, request.instance(), binding, session -> request.validateResult(
                filesystem.list(session.endpoint(), absolute(request.path()), 1, context.deadline())
                        .getEntriesList().stream().limit(request.limit()).map(E2bApiSdkAdapter::fileEntry).toList()));
    }

    @Override
    public SandboxProviderOperationResult move(SandboxProviderRequestContext context, SandboxFileMoveRequest request) {
        requireOperation(context, SandboxOperationType.FILE_MOVE);
        return dataMutation(context, request.instance(), session -> {
            fileCommands.move(session.endpoint(), request.source(), request.target(), request.replaceExisting(), context.deadline());
            return null;
        });
    }

    @Override
    public SandboxProviderOperationResult remove(SandboxProviderRequestContext context, SandboxFileRemoveRequest request) {
        requireOperation(context, SandboxOperationType.FILE_REMOVE);
        return dataMutation(context, request.instance(), session -> {
            fileCommands.remove(session.endpoint(), request.path(), request.recursive(), context.deadline());
            return null;
        });
    }

    @Override
    public SandboxProviderOperationResult watch(SandboxProviderRequestContext context, SandboxFileWatchRequest request) {
        requireOperation(context, SandboxOperationType.FILE_WATCH);
        ValidatedBinding binding = binding(context);
        return withSession(context, request.instance(), binding, session -> {
            if (request.action() == SandboxFileWatchAction.CREATE) {
                var watcher = filesystem.createWatcher(
                        session.endpoint(), absolute(request.path()), request.recursive(), context.deadline());
                return completed(context, new SandboxFileWatch(
                        request.path(), watcher.getWatcherId(), 0L, true, false, List.of()), unchanged());
            }
            if (request.action() == SandboxFileWatchAction.CLOSE) {
                filesystem.removeWatcher(session.endpoint(), request.watchId().orElseThrow(), context.deadline());
                return completed(context, new SandboxFileWatch(
                        request.path(), request.watchId().orElseThrow(), 0L, false, false, List.of()), unchanged());
            }
            List<FilesystemOuterClass.FilesystemEvent> raw = filesystem.watcherEvents(
                    session.endpoint(), request.watchId().orElseThrow(), context.deadline()).getEventsList();
            long sequence = request.afterSequence();
            List<SandboxFileWatchEvent> events = new ArrayList<>();
            for (FilesystemOuterClass.FilesystemEvent event : raw) {
                sequence++;
                events.add(watchEvent(sequence, event, request.path()));
            }
            return completed(context, new SandboxFileWatch(
                    request.path(), request.watchId().orElseThrow(), sequence, true, false, events), unchanged());
        });
    }

    @Override
    public SandboxProviderOperationResult expose(SandboxProviderRequestContext context, SandboxPortExposeRequest request) {
        requireOperation(context, SandboxOperationType.PORT_EXPOSE);
        ValidatedBinding binding = binding(context);
        return withSession(context, request.target().instance(), binding, session -> completed(
                context, portLeases.expose(context, request.target(), request.policy()), unchanged()));
    }

    @Override
    public SandboxPortLeaseView resolve(SandboxProviderRequestContext context, SandboxPortResolveRequest request) {
        requireOperation(context, SandboxOperationType.PORT_RESOLVE);
        binding(context);
        return portLeases.resolve(context, request.lease());
    }

    @Override
    public SandboxProviderOperationResult revoke(SandboxProviderRequestContext context, SandboxPortRevokeRequest request) {
        requireOperation(context, SandboxOperationType.PORT_REVOKE);
        binding(context);
        return portLeases.revoke(context, request.lease());
    }

    @Override
    public SandboxProviderOperationResult request(SandboxProviderRequestContext context, SandboxPortHttpRequest request) {
        requireOperation(context, SandboxOperationType.PORT_REQUEST);
        ValidatedBinding binding = binding(context);
        SandboxPortLeaseView lease = portLeases.resolve(context, request.lease());
        return withSession(context, null, binding, session -> {
            if (context.effectRecorder().current().phase() != SandboxProviderEffectPhase.NOT_STARTED) {
                return failure(new E2bDataPlaneException("E2B port request acceptance cannot be reconciled",
                        0, "acceptance_unknown", true), true);
            }
            URI endpoint = endpointResolver.traffic(session.view().sandboxId(), session.view().domain(),
                    lease.port(), request.pathWithQuery());
            begin(context, SandboxProviderEffectPhase.DATA_PLANE_PENDING, session.view().sandboxId());
            try {
                var response = portHttp.request(endpoint, session.view().sandboxId(), lease.port(),
                        session.view().trafficToken(), request, context.deadline());
                // The lease may have been revoked, rotated or fenced while the upstream request was in flight.
                portLeases.resolve(context, request.lease());
                confirm(context, SandboxProviderEffectPhase.DATA_PLANE_CONFIRMED, session.view().sandboxId());
                completeEffect(context, session.view().sandboxId());
                return completed(context, response, unchanged());
            } catch (SandboxLeaseLostException exception) {
                return failure(new E2bDataPlaneException("E2B port lease changed after dispatch",
                        0, "lease_changed_after_dispatch", true), true);
            } catch (RuntimeException exception) {
                return failure(exception, true);
            }
        });
    }

    @Override
    public SandboxProviderOperationResult create(
            SandboxProviderRequestContext context,
            SandboxSnapshotCreateRequest request
    ) {
        requireOperation(context, SandboxOperationType.SNAPSHOT_CREATE);
        ValidatedBinding binding = binding(context);
        return withSession(context, request.instance(), binding, session -> {
            if (context.effectRecorder().current().phase() == SandboxProviderEffectPhase.RECONCILING) {
                return failure(new E2bControlPlaneException(0, true), true);
            }
            begin(context, SandboxProviderEffectPhase.CONTROL_PLANE_PENDING, session.view().sandboxId());
            E2bControlModels.E2bSnapshot snapshot;
            try {
                snapshot = control(context, binding, "e2b-snapshot-create", client -> client.createSnapshot(
                        session.view().sandboxId(), request.name(), context.deadline()));
            } catch (RuntimeException exception) {
                return failure(exception, true);
            }
            confirm(context, SandboxProviderEffectPhase.CONTROL_PLANE_CONFIRMED, snapshot.id());
            completeEffect(context, snapshot.id());
            return completed(context, new SandboxProviderSnapshotView(
                    context.operationIdentity().operationId(), snapshot.id(),
                    SandboxContentDigests.sha256(snapshot.id().getBytes(StandardCharsets.UTF_8))), unchanged());
        });
    }

    @Override
    public SandboxProviderOperationResult restore(
            SandboxProviderRequestContext context,
            SandboxSnapshotRestoreRequest request
    ) {
        requireOperation(context, SandboxOperationType.SNAPSHOT_RESTORE);
        ValidatedBinding binding = binding(context);
        return withSession(context, request.instance(), binding, old -> {
            SandboxProviderResourceAttempt attempt = attempt(
                    context, SandboxProviderResourceAttemptKind.SNAPSHOT_REPLACEMENT);
            Map<String, String> metadata = metadata(context, attempt);
            E2bControlSession replacement;
            SandboxProviderEffectState effect = context.effectRecorder().current();
            if (effect.phase() == SandboxProviderEffectPhase.RECONCILING
                    || effect.phase() == SandboxProviderEffectPhase.CONTROL_PLANE_CONFIRMED
                    || effect.phase() == SandboxProviderEffectPhase.CLEANUP_PENDING) {
                if (effect.phase() == SandboxProviderEffectPhase.RECONCILING) {
                    begin(context, SandboxProviderEffectPhase.CONTROL_PLANE_PENDING, old.view().sandboxId());
                }
                try {
                    replacement = reconcileCreated(context, binding, metadata, "e2b-snapshot-restore-reconcile");
                } catch (RuntimeException exception) {
                    return failure(exception, true);
                }
            } else {
                begin(context, SandboxProviderEffectPhase.CONTROL_PLANE_PENDING, old.view().sandboxId());
                try {
                    replacement = control(context, binding, "e2b-snapshot-restore", client ->
                            client.restoreSnapshot(new E2bRestoreCommand(
                                    request.snapshot().value(), MAX_PHYSICAL_TTL, metadata, context.deadline(),
                                    binding.canonicalPayload().executionPolicy().networkAllowed())));
                } catch (RuntimeException exception) {
                    return failure(exception, true);
                }
            }
            if (context.effectRecorder().current().phase() != SandboxProviderEffectPhase.CLEANUP_PENDING) {
                confirm(context, SandboxProviderEffectPhase.CONTROL_PLANE_CONFIRMED, replacement.sandboxId());
            }
            if (request.replaceInstance()) {
                if (context.effectRecorder().current().phase() != SandboxProviderEffectPhase.CLEANUP_PENDING) {
                    begin(context, SandboxProviderEffectPhase.CLEANUP_PENDING, old.view().sandboxId());
                }
                try {
                    control(context, binding, "e2b-replacement-cleanup", client -> {
                        client.kill(old.view().sandboxId(), context.deadline());
                        return null;
                    });
                } catch (RuntimeException exception) {
                    if (!(exception instanceof E2bControlPlaneException controlFailure)
                            || controlFailure.statusCode() != 404) {
                        return failure(exception, true);
                    }
                }
            }
            SandboxProviderSessionUpdate.Replace update = newSession(
                    context, replacement, MAX_PHYSICAL_TTL, old.view().generation() + 1L, null);
            completeEffect(context, replacement.sandboxId());
            return completed(context, instance(context, replacement, Optional.of(attempt)), update);
        });
    }

    private SandboxProviderOperationResult dataMutation(
            SandboxProviderRequestContext context,
            SandboxProviderInstanceReference instance,
            Function<SessionAccess, Object> action
    ) {
        ValidatedBinding binding = binding(context);
        return withSession(context, instance, binding, session -> dataMutation(context, session, action));
    }

    private SandboxProviderOperationResult dataMutation(
            SandboxProviderRequestContext context,
            SessionAccess session,
            Function<SessionAccess, Object> action
    ) {
        SandboxProviderEffectPhase phase = context.effectRecorder().current().phase();
        if (phase == SandboxProviderEffectPhase.DATA_PLANE_CONFIRMED || phase == SandboxProviderEffectPhase.COMPLETE) {
            if (phase != SandboxProviderEffectPhase.COMPLETE) { completeEffect(context, session.view().sandboxId()); }
            return completed(context, new SandboxProviderResultPayload.Empty(), unchanged());
        }
        if (phase != SandboxProviderEffectPhase.NOT_STARTED) {
            return failure(new E2bDataPlaneException("E2B mutation acceptance cannot be confirmed without replay",
                    0, "acceptance_unknown", true), true);
        }
        begin(context, SandboxProviderEffectPhase.DATA_PLANE_PENDING, session.view().sandboxId());
        try {
            action.apply(session);
        } catch (RuntimeException exception) {
            return failure(exception, true);
        }
        confirm(context, SandboxProviderEffectPhase.DATA_PLANE_CONFIRMED, session.view().sandboxId());
        completeEffect(context, session.view().sandboxId());
        return completed(context, new SandboxProviderResultPayload.Empty(), unchanged());
    }

    private SandboxProviderOperationResult lifecycleMutation(
            SandboxProviderRequestContext context,
            String sandboxId,
            java.util.function.Supplier<E2bControlSession> action,
            SandboxProviderSessionUpdate update
    ) {
        begin(context, SandboxProviderEffectPhase.CONTROL_PLANE_PENDING, sandboxId);
        E2bControlSession remote;
        try {
            remote = action.get();
        } catch (RuntimeException exception) {
            return failure(exception, true);
        }
        confirm(context, SandboxProviderEffectPhase.CONTROL_PLANE_CONFIRMED, sandboxId);
        completeEffect(context, sandboxId);
        return completed(context, instance(context, remote, Optional.empty()), update);
    }

    private SandboxProviderProcessView findProcess(
            SandboxProviderRequestContext context,
            SandboxProviderInstanceReference instance,
            Long logicalProcessId,
            String providerProcessId
    ) {
        ValidatedBinding binding = binding(context);
        return withSession(context, instance, binding, session -> guardedProcesses.inspect(
                session.endpoint(), logicalProcessId, pid(providerProcessId), context.deadline()));
    }

    private <T> T withSession(
            SandboxProviderRequestContext context,
            SandboxProviderInstanceReference expectedInstance,
            ValidatedBinding binding,
            Function<SessionAccess, T> action
    ) {
        SandboxProviderSessionMaterial encoded = context.sessionMaterial()
                .orElseThrow(() -> new SandboxLeaseLostException("E2B session material is missing"));
        try (E2bSessionCredentials credentials = sessionCodec.decode(encoded)) {
            boolean requireDataPlaneLease = switch (context.operationIdentity().operationType()) {
                case SANDBOX_INSPECT, SANDBOX_CONNECT, SANDBOX_RENEW, SANDBOX_PAUSE,
                     SANDBOX_RESUME, SANDBOX_KILL, SNAPSHOT_CREATE, SNAPSHOT_RESTORE, USAGE_READ -> false;
                default -> true;
            };
            credentials.requireBinding(binding, context.scope(), context.operationIdentity().sandboxId(),
                    context.deadline(), requireDataPlaneLease);
            return credentials.use(view -> {
                if (expectedInstance != null && !expectedInstance.value().equals(view.sandboxId())) {
                    throw new SandboxLeaseLostException("E2B request targets a stale physical sandbox");
                }
                URI endpoint = endpointResolver.envd(view.sandboxId(), view.domain(), "/");
                return action.apply(new SessionAccess(
                        view, new E2bConnectRpcTransport.Endpoint(
                                endpoint, view.sandboxId(), view.envdAccessToken(), view.trafficToken())));
            });
        }
    }

    private <T> T control(
            SandboxProviderRequestContext context,
            ValidatedBinding binding,
            String purpose,
            Function<E2bControlPlaneClient, T> action
    ) {
        return control(context, null, context.scope(), binding.controlBaseUri(), binding.apiKeyReference(),
                binding.templateId(), action);
    }

    private <T> T control(
            SandboxProviderRequestContext context,
            SandboxProviderCredentialPort.Candidate candidate,
            SandboxRuntimeScope scope,
            URI controlBaseUri,
            String apiKeyReference,
            String templateId,
            Function<E2bControlPlaneClient, T> action
    ) {
        if (fixedControl != null) {
            return action.apply(fixedControl);
        }
        var reference = new SandboxProviderCredentialReference(apiKeyReference);
        var target = E2bProviderBindingCodec.controlTarget(controlBaseUri, templateId);
        var authorization = new GeneratedE2bControlPlaneClient.Authorization() {
            @Override
            public <R> R use(Instant deadline, SandboxProviderCredentialPort.WireRequest wire, Function<String, R> send) {
                Function<byte[], R> call = bytes -> send.apply(new String(bytes, StandardCharsets.UTF_8));
                String provider = properties.getProviderCode();
                if (candidate != null) {
                    return credentialPort.probeControl(candidate, provider, reference, CONTROL_CREDENTIAL_PURPOSE, target, wire, call);
                }
                if (context != null) {
                    return credentialPort.useControl(context, provider, reference, CONTROL_CREDENTIAL_PURPOSE, target, wire, deadline, call);
                }
                return credentialPort.use(scope, provider, reference, CONTROL_CREDENTIAL_PURPOSE, call);
            }
        };
        return action.apply(new GeneratedE2bControlPlaneClient(controlBaseUri, authorization,
                properties.getRequestTimeout(), properties.getMaxMessageBytes(), clock));
    }

    private E2bControlSession reconcileCreated(
            SandboxProviderRequestContext context,
            ValidatedBinding binding,
            Map<String, String> metadata,
            String purpose
    ) {
        List<E2bControlSession> matches = control(context, binding, purpose,
                client -> client.list(new E2bBoundedSelector(metadata, 2), context.deadline()));
        if (matches.size() > 1) {
            throw new SandboxProtocolException("E2B reconciliation found duplicate physical sandboxes");
        }
        if (matches.isEmpty()) {
            throw new E2bControlPlaneException(0, true);
        }
        E2bControlSession listed = matches.getFirst();
        return control(context, binding, purpose + "-connect",
                client -> client.connect(listed.sandboxId(), context.deadline()));
    }

    private ValidatedBinding binding(SandboxProviderRequestContext context) {
        Objects.requireNonNull(context, "context must not be null");
        return bindingCodec.validate(context);
    }

    private Map<String, String> metadata(
            SandboxProviderRequestContext context,
            SandboxProviderResourceAttempt attempt
    ) {
        return bindingCodec.recoveryMetadata(
                context.scope(),
                context.operationIdentity().sandboxId(),
                context.preparedBinding().digest(),
                attempt);
    }

    private SandboxProviderSessionUpdate.Replace newSession(
            SandboxProviderRequestContext context,
            E2bControlSession remote,
            Duration requestedTtl,
            long generation,
            E2bSessionCredentials.View fallback
    ) {
        String domain = remote.domain().orElseGet(() -> fallback == null ? null : fallback.domain());
        String envdToken = remote.envdAccessToken().orElseGet(
                () -> fallback == null ? null : fallback.envdAccessToken());
        String trafficToken = remote.trafficAccessToken().orElseGet(
                () -> fallback == null ? null : fallback.trafficToken());
        Instant expiry = remote.expiresAt().orElseGet(() -> clock.instant().plus(physicalTtl(requestedTtl)));
        return sessionCodec.replace(
                remote.sandboxId(), requireText(domain, "domain"), requireText(envdToken, "envdAccessToken"),
                requireText(trafficToken, "trafficAccessToken"), expiry, generation,
                context.preparedBinding().digest(), context.scope(), context.operationIdentity().sandboxId());
    }

    private E2bControlSession merge(E2bControlSession remote, E2bSessionCredentials.View old) {
        return new E2bControlSession(
                remote.sandboxId(), "unknown".equals(remote.templateId()) ? "unknown" : remote.templateId(),
                remote.domain().or(() -> Optional.of(old.domain())),
                remote.envdAccessToken().or(() -> Optional.of(old.envdAccessToken())),
                remote.trafficAccessToken().or(() -> Optional.of(old.trafficToken())),
                remote.state(), remote.expiresAt().or(() -> Optional.of(old.physicalExpiresAt())), remote.metadata());
    }

    private SandboxProviderInstanceView instance(
            SandboxProviderRequestContext context,
            E2bControlSession remote,
            Optional<SandboxProviderResourceAttempt> attempt
    ) {
        return instance(context, remote, Optional.empty(), attempt);
    }

    private SandboxProviderInstanceView instance(
            SandboxProviderRequestContext context,
            E2bControlSession remote,
            Optional<Instant> logicalExpiresAt,
            Optional<SandboxProviderResourceAttempt> attempt
    ) {
        Optional<Instant> physicalExpiresAt = remote.state() == E2bControlModels.State.RUNNING
                || remote.state() == E2bControlModels.State.PAUSED
                ? remote.expiresAt()
                : Optional.empty();
        return new SandboxProviderInstanceView(
                context.operationIdentity().sandboxId(),
                new SandboxProviderInstanceReference(remote.sandboxId()),
                context.preparedBinding().providerScopeTag(),
                status(remote.state()), logicalExpiresAt, physicalExpiresAt, attempt);
    }

    private SandboxFileWatchEvent watchEvent(long sequence, FilesystemOuterClass.FilesystemEvent event,
                                             SandboxWorkspacePath watchedPath) {
        String absolute = event.hasEntry() ? event.getEntry().getPath() : event.getName();
        if (!absolute.startsWith("/")) { absolute = absolute(watchedPath) + "/" + absolute; }
        byte[] digestBytes = event.hasEntry() ? event.getEntry().toByteArray()
                : (event.getType().name() + ":" + absolute).getBytes(StandardCharsets.UTF_8);
        Instant occurredAt = event.hasEntry() && event.getEntry().hasModifiedTime()
                ? Instant.ofEpochSecond(
                        event.getEntry().getModifiedTime().getSeconds(), event.getEntry().getModifiedTime().getNanos())
                : clock.instant();
        return new SandboxFileWatchEvent(
                sequence, E2bWorkspacePaths.relative(absolute), event.getType().name(),
                SandboxContentDigests.sha256(digestBytes), false, occurredAt);
    }

    private static SandboxFileEntry fileEntry(FilesystemOuterClass.EntryInfo entry) {
        return new SandboxFileEntry(E2bWorkspacePaths.relative(entry.getPath()), directory(entry), entry.getSize());
    }

    private static boolean directory(FilesystemOuterClass.EntryInfo entry) {
        return entry.getType() == FilesystemOuterClass.FileType.FILE_TYPE_DIRECTORY;
    }

    private static Long logicalProcessId(ProcessOuterClass.ProcessInfo info) {
        return Long.parseLong(info.getTag());
    }

    private static boolean hasLogicalProcessTag(ProcessOuterClass.ProcessInfo info) {
        if (!info.hasTag() || !info.getTag().matches("[1-9][0-9]{0,18}")) {
            return false;
        }
        try {
            return Long.parseLong(info.getTag()) > 0;
        } catch (NumberFormatException exception) {
            return false;
        }
    }

    private static void requireOperation(SandboxProviderRequestContext context, SandboxOperationType expected) {
        Objects.requireNonNull(context, "context must not be null");
        if (context.operationIdentity().operationType() != expected) {
            throw new SandboxProtocolException("E2B provider operation type does not match method");
        }
    }

    private static String signal(String value) {
        String normalized = value.toUpperCase(java.util.Locale.ROOT).replaceFirst("^SIG", "");
        if (!List.of("TERM", "KILL", "INT", "HUP", "QUIT", "USR1", "USR2", "STOP", "CONT").contains(normalized)) {
            throw new IllegalArgumentException("E2B process signal is unsupported");
        }
        return normalized;
    }

    private static int pid(String value) {
        try {
            int pid = Integer.parseInt(value);
            if (pid <= 0) {
                throw new IllegalArgumentException("process reference must be a positive pid");
            }
            return pid;
        } catch (NumberFormatException exception) {
            throw new IllegalArgumentException("process reference must be a positive pid", exception);
        }
    }

    private static String absolute(SandboxWorkspacePath path) {
        return E2bWorkspacePaths.absolute(path);
    }

    private SandboxProviderOperationResult failure(RuntimeException exception, boolean mutating) {
        return errorMapper.failure(exception, mutating);
    }

    private void begin(
            SandboxProviderRequestContext context,
            SandboxProviderEffectPhase phase,
            String reference
    ) {
        SandboxProviderEffectState current = context.effectRecorder().current();
        if (current.phase() == phase) {
            return;
        }
        context.effectRecorder().advance(current.version(), phase, digest(reference));
    }

    private void confirm(
            SandboxProviderRequestContext context,
            SandboxProviderEffectPhase phase,
            String reference
    ) {
        SandboxProviderEffectState current = context.effectRecorder().current();
        if (current.phase() == phase) {
            return;
        }
        context.effectRecorder().advance(current.version(), phase, digest(reference));
    }

    private void completeEffect(SandboxProviderRequestContext context, String reference) {
        SandboxProviderEffectState current = context.effectRecorder().current();
        if (current.phase() != SandboxProviderEffectPhase.COMPLETE) {
            context.effectRecorder().advance(
                    current.version(), SandboxProviderEffectPhase.COMPLETE, digest(reference));
        }
    }

    private SandboxProviderOperationResult.Completed completed(
            SandboxProviderRequestContext context,
            SandboxProviderResultPayload payload,
            SandboxProviderSessionUpdate update
    ) {
        return new SandboxProviderOperationResult.Completed(payload, receipt(context), update);
    }

    private SandboxProviderReceipt receipt(SandboxProviderRequestContext context) {
        return receipt(context.operationIdentity().operationId());
    }

    private SandboxProviderReceipt receipt(Long operationId) {
        return new SandboxProviderReceipt("e2b-" + operationId, clock.instant());
    }

    private static SandboxProviderSessionUpdate.Unchanged unchanged() {
        return new SandboxProviderSessionUpdate.Unchanged();
    }

    private static SandboxProviderResourceAttempt attempt(
            SandboxProviderRequestContext context,
            SandboxProviderResourceAttemptKind kind
    ) {
        return new SandboxProviderResourceAttempt(
                kind, context.operationIdentity().operationId(), context.operationIdentity().operationType(),
                context.operationIdentity().canonicalRequestDigest());
    }

    private static SandboxInstanceStatus status(E2bControlModels.State state) {
        return switch (state) {
            case RUNNING -> SandboxInstanceStatus.RUNNING;
            case PAUSED -> SandboxInstanceStatus.PAUSED;
            case UNKNOWN -> SandboxInstanceStatus.FAILED;
        };
    }

    private static String digest(String value) {
        return SandboxContentDigests.sha256(value.getBytes(StandardCharsets.UTF_8));
    }

    private static Duration physicalTtl(Duration requested) {
        Objects.requireNonNull(requested, "requested must not be null");
        if (requested.isZero() || requested.isNegative()) {
            throw new IllegalArgumentException("requested ttl must be positive");
        }
        return requested.compareTo(MAX_PHYSICAL_TTL) > 0 ? MAX_PHYSICAL_TTL : requested;
    }

    private Duration remaining(Instant expiry) {
        Duration remaining = Duration.between(clock.instant(), expiry);
        return remaining.isNegative() || remaining.isZero() ? Duration.ofSeconds(1) : remaining;
    }

    private static Instant min(Instant left, Instant right) {
        return left.isBefore(right) ? left : right;
    }

    private static String requireText(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new SandboxProtocolException("E2B " + name + " is missing from the official response");
        }
        return value;
    }

    private record SessionAccess(
            E2bSessionCredentials.View view,
            E2bConnectRpcTransport.Endpoint endpoint
    ) {
    }

}
