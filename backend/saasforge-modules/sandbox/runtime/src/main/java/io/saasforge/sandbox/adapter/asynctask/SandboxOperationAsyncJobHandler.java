package io.saasforge.sandbox.adapter.asynctask;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobResult;
import io.saasforge.asynctask.port.AsyncJobHandler;
import io.saasforge.sandbox.application.PersistentSandboxProviderEffectRecorder;
import io.saasforge.sandbox.application.SandboxAsyncJobSubmission;
import io.saasforge.sandbox.application.SandboxOperationAcceptanceService;
import io.saasforge.sandbox.application.SandboxOperationView;
import io.saasforge.sandbox.application.SandboxProviderBindingPreparationService;
import io.saasforge.sandbox.application.SandboxProviderOperationCompletion;
import io.saasforge.sandbox.application.SandboxProviderRequestCodec;
import io.saasforge.sandbox.core.runtime.SandboxError;
import io.saasforge.sandbox.core.runtime.SandboxErrorCategory;
import io.saasforge.sandbox.core.runtime.SandboxInstance;
import io.saasforge.sandbox.core.runtime.SandboxInstanceStatus;
import io.saasforge.sandbox.core.runtime.SandboxLeaseLostException;
import io.saasforge.sandbox.core.runtime.SandboxOperation;
import io.saasforge.sandbox.core.runtime.SandboxOperationNotFoundException;
import io.saasforge.sandbox.core.runtime.SandboxOperationStatus;
import io.saasforge.sandbox.core.runtime.SandboxOperationType;
import io.saasforge.sandbox.core.runtime.SandboxProtocolException;
import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;
import io.saasforge.sandbox.port.SandboxInstanceRepository;
import io.saasforge.sandbox.port.SandboxOperationRepository;
import io.saasforge.sandbox.port.SandboxNativeDispatchGuard;
import io.saasforge.sandbox.port.SandboxInlineInputAdmission;
import io.saasforge.sandbox.port.SandboxInlineInputOrigin;
import io.saasforge.sandbox.core.runtime.SandboxProviderEffectPhase;
import io.saasforge.sandbox.port.SandboxProtectedProviderBinding;
import io.saasforge.sandbox.port.SandboxProtectedProviderSession;
import io.saasforge.sandbox.port.SandboxProviderBindingProtector;
import io.saasforge.sandbox.port.SandboxProviderSessionProtector;
import io.saasforge.sandbox.provider.SandboxPreparedProviderBinding;
import io.saasforge.sandbox.provider.SandboxProviderBinding;
import io.saasforge.sandbox.provider.SandboxProviderOperationIdentity;
import io.saasforge.sandbox.provider.SandboxProviderOperationResult;
import io.saasforge.sandbox.provider.SandboxProviderReceipt;
import io.saasforge.sandbox.provider.SandboxProviderRegistry;
import io.saasforge.sandbox.provider.SandboxProviderRequestContext;
import io.saasforge.sandbox.provider.SandboxProviderRequests;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProviderInstanceSelector;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProviderListRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProviderRequest;
import io.saasforge.sandbox.provider.SandboxProviderResourceAttempt;
import io.saasforge.sandbox.provider.SandboxProviderResourceAttemptKind;
import io.saasforge.sandbox.provider.SandboxProviderResultPayload;
import io.saasforge.sandbox.provider.SandboxProviderSessionMaterial;
import io.saasforge.sandbox.provider.SandboxProviderSessionUpdate;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProviderInstanceReference;
import io.saasforge.sandbox.provider.SandboxProviderViews.SandboxProviderInstanceView;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

public class SandboxOperationAsyncJobHandler implements AsyncJobHandler {

    private static final Logger log = LoggerFactory.getLogger(SandboxOperationAsyncJobHandler.class);
    public static final String JOB_TYPE = SandboxAsyncJobSubmission.JOB_TYPE;

    private final SandboxOperationDeliveryCoordinator deliveryCoordinator;
    private final SandboxOperationRepository operations;
    private final SandboxProviderRegistry providerRegistry;
    private final SandboxProviderBindingPreparationService bindingPreparationService;
    private final SandboxOperationAcceptanceService acceptanceService;
    private final SandboxProviderRequestCodec requestCodec;
    private final SandboxProviderBindingProtector bindingProtector;
    private final SandboxProviderSessionProtector sessionProtector;
    private final Clock clock;
    private final SandboxNativeDispatchGuard nativeDispatchGuard;
    private final SandboxInlineInputAdmission inlineInputs;

    public SandboxOperationAsyncJobHandler(
            SandboxOperationRepository operations,SandboxInstanceRepository instances,SandboxProviderRegistry providerRegistry,
            SandboxProviderBindingPreparationService bindingPreparationService,SandboxOperationAcceptanceService acceptanceService,
            SandboxProviderRequestCodec requestCodec,SandboxProviderBindingProtector bindingProtector,SandboxProviderSessionProtector sessionProtector,
            Clock clock,SandboxNativeDispatchGuard nativeDispatchGuard) {
        this(new SandboxOperationDeliveryCoordinator(operations,instances,clock),operations,providerRegistry,bindingPreparationService,
                acceptanceService,requestCodec,bindingProtector,sessionProtector,clock,nativeDispatchGuard);
    }

    public SandboxOperationAsyncJobHandler(
            SandboxOperationRepository operations,
            SandboxInstanceRepository instances,
            SandboxProviderRegistry providerRegistry,
            SandboxProviderBindingPreparationService bindingPreparationService,
            SandboxOperationAcceptanceService acceptanceService,
            SandboxProviderRequestCodec requestCodec,
            SandboxProviderBindingProtector bindingProtector,
            SandboxProviderSessionProtector sessionProtector,
            Clock clock
    ) {
        this(
                new SandboxOperationDeliveryCoordinator(operations, instances, clock),
                operations,
                providerRegistry,
                bindingPreparationService,
                acceptanceService,
                requestCodec,
                bindingProtector,
                sessionProtector,
                clock
        );
    }

    public SandboxOperationAsyncJobHandler(
            SandboxOperationDeliveryCoordinator deliveryCoordinator,
            SandboxOperationRepository operations,
            SandboxProviderRegistry providerRegistry,
            SandboxProviderBindingPreparationService bindingPreparationService,
            SandboxOperationAcceptanceService acceptanceService,
            SandboxProviderRequestCodec requestCodec,
            SandboxProviderBindingProtector bindingProtector,
            SandboxProviderSessionProtector sessionProtector,
            Clock clock
    ) {
        this(deliveryCoordinator,operations,providerRegistry,bindingPreparationService,acceptanceService,requestCodec,bindingProtector,sessionProtector,clock,null);
    }

    public SandboxOperationAsyncJobHandler(
            SandboxOperationDeliveryCoordinator deliveryCoordinator,
            SandboxOperationRepository operations,
            SandboxProviderRegistry providerRegistry,
            SandboxProviderBindingPreparationService bindingPreparationService,
            SandboxOperationAcceptanceService acceptanceService,
            SandboxProviderRequestCodec requestCodec,
            SandboxProviderBindingProtector bindingProtector,
            SandboxProviderSessionProtector sessionProtector,
            Clock clock,
            SandboxNativeDispatchGuard nativeDispatchGuard
    ) {
        this(deliveryCoordinator, operations, providerRegistry, bindingPreparationService, acceptanceService,
                requestCodec, bindingProtector, sessionProtector, clock, nativeDispatchGuard, null);
    }

    public SandboxOperationAsyncJobHandler(
            SandboxOperationDeliveryCoordinator deliveryCoordinator,
            SandboxOperationRepository operations,
            SandboxProviderRegistry providerRegistry,
            SandboxProviderBindingPreparationService bindingPreparationService,
            SandboxOperationAcceptanceService acceptanceService,
            SandboxProviderRequestCodec requestCodec,
            SandboxProviderBindingProtector bindingProtector,
            SandboxProviderSessionProtector sessionProtector,
            Clock clock,
            SandboxNativeDispatchGuard nativeDispatchGuard,
            SandboxInlineInputAdmission inlineInputs
    ) {
        this.deliveryCoordinator = Objects.requireNonNull(
                deliveryCoordinator,
                "deliveryCoordinator must not be null"
        );
        this.operations = Objects.requireNonNull(operations, "operations must not be null");
        this.providerRegistry = Objects.requireNonNull(providerRegistry, "providerRegistry must not be null");
        this.bindingPreparationService = Objects.requireNonNull(
                bindingPreparationService,
                "bindingPreparationService must not be null"
        );
        this.acceptanceService = Objects.requireNonNull(acceptanceService, "acceptanceService must not be null");
        this.requestCodec = Objects.requireNonNull(requestCodec, "requestCodec must not be null");
        this.bindingProtector = Objects.requireNonNull(bindingProtector, "bindingProtector must not be null");
        this.sessionProtector = Objects.requireNonNull(sessionProtector, "sessionProtector must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
        this.nativeDispatchGuard=nativeDispatchGuard;
        this.inlineInputs = inlineInputs;
    }

    @Override
    public String jobType() {
        return JOB_TYPE;
    }

    @Override
    public AsyncJobResult handle(AsyncJob job) {
        AsyncJob requiredJob = Objects.requireNonNull(job, "job must not be null");
        if (!JOB_TYPE.equals(requiredJob.jobType())) {
            return AsyncJobResult.permanentFailure("SANDBOX_JOB_TYPE_MISMATCH");
        }
        Long operationId;
        try {
            if (requiredJob.executionScope() != io.saasforge.security.ExecutionScope.APP) {
                throw new IllegalArgumentException("sandbox operation requires APP execution scope");
            }
            operationId = SandboxAsyncJobSubmission.parseOnlyOperationId(requiredJob.payload());
        } catch (IllegalArgumentException exception) {
            return AsyncJobResult.permanentFailure("SANDBOX_JOB_PAYLOAD_INVALID");
        }
        if (!SandboxAsyncJobSubmission.BIZ_TYPE.equals(requiredJob.bizType())
                || !operationId.toString().equals(requiredJob.bizId())) {
            return AsyncJobResult.permanentFailure("SANDBOX_JOB_BIZ_SCOPE_MISMATCH");
        }
        SandboxRuntimeScope scope = new SandboxRuntimeScope(requiredJob.tenantId(), requiredJob.sourceAppId());
        AtomicReference<SandboxOperationDeliveryCoordinator.DeliveryEvidence> evidence = new AtomicReference<>();
        try {
            return deliver(scope, operationId, requiredJob, Boolean.TRUE.equals(requiredJob.payload().get("reconcile")), evidence);
        } catch (SandboxLeaseLostException exception) {
            recordDeliveryFailure(scope, operationId, evidence.get());
            return AsyncJobResult.failure("SANDBOX_OPERATION_LEASE_LOST");
        } catch (RuntimeException exception) {
            recordDeliveryFailure(scope, operationId, evidence.get());
            log.warn(
                    "sandbox operation delivery failed: tenantId={} sourceAppId={} operationId={} exceptionType={}",
                    scope.tenantId(),
                    scope.sourceAppId(),
                    operationId,
                    exception.getClass().getName()
            );
            return AsyncJobResult.failure("SANDBOX_OPERATION_DELIVERY_FAILED");
        }
    }

    private void recordDeliveryFailure(SandboxRuntimeScope scope, Long operationId,
            SandboxOperationDeliveryCoordinator.DeliveryEvidence evidence) {
        if (evidence == null) {
            return;
        }
        try {
            deliveryCoordinator.markDeliveryUnknown(scope, operationId, evidence);
        } catch (RuntimeException persistenceFailure) {
            log.warn("sandbox delivery outcome persistence failed: tenantId={} sourceAppId={} operationId={} exceptionType={}",
                    scope.tenantId(), scope.sourceAppId(), operationId, persistenceFailure.getClass().getName());
        }
    }

    private AsyncJobResult deliver(SandboxRuntimeScope scope, Long operationId, AsyncJob job, boolean reconciliation,
            AtomicReference<SandboxOperationDeliveryCoordinator.DeliveryEvidence> evidence) {
        boolean bindingPrepared = false;
        while (true) {
            SandboxOperationDeliveryCoordinator.SandboxOperationDeliveryStart start =
                    deliveryCoordinator.begin(scope, operationId);
            switch (start) {
                case SandboxOperationDeliveryCoordinator.SandboxOperationDeliveryStart.AlreadyResolved resolved -> {
                    return AsyncJobResult.success(safePayload(resolved.operation()));
                }
                case SandboxOperationDeliveryCoordinator.SandboxOperationDeliveryStart.BindingRequired required -> {
                    evidence.set(required.evidence());
                    if (bindingPrepared) {
                        throw new SandboxProtocolException("sandbox provider binding preparation did not persist");
                    }
                    SandboxOperation bindingOperation = operations.findById(scope, required.operationId())
                            .orElseThrow(() -> new io.saasforge.sandbox.core.runtime.SandboxOperationNotFoundException(required.operationId()));
                    SandboxNativeDispatchGuard.requireOwned(nativeDispatchGuard, scope, bindingOperation,
                            io.saasforge.sandbox.core.runtime.SandboxProviderEffectPhase.NOT_STARTED);
                    bindingPreparationService.prepareOnce(
                            required.scope(),
                            required.sandboxId(),
                            required.operationId(),
                            required.expectedVersionNo()
                    );
                    bindingPrepared = true;
                }
                case SandboxOperationDeliveryCoordinator.SandboxOperationDeliveryStart.Dispatch dispatch -> {
                    SandboxInstance instance = dispatch.instance();
                    SandboxOperation operation = dispatch.operation();
                    evidence.set(SandboxOperationDeliveryCoordinator.DeliveryEvidence.of(instance, operation));
                    SandboxProviderBinding provider =
                            providerRegistry.require(instance.providerCode(), instance.protocolVersion());
                    SandboxProviderOperationResult result;
                    boolean prewireDenied = false;
                    try {
                        result = invokeProvider(scope, instance, operation, provider, job, reconciliation);
                    } catch (SandboxInlineInputAdmission.Denied denied) {
                        if (!isManagedInlineWrite(operation)) throw denied;
                        result = new SandboxProviderOperationResult.Rejected(denied.error());
                        prewireDenied = true;
                    }
                    var completion = new SandboxProviderOperationCompletion(
                            scope,
                            instance.providerCode(),
                            instance.providerBindingDigest(),
                            instance.id(),
                            operation.id(),
                            operation.operationType(),
                            operation.canonicalRequestDigest(),
                            instance.fencingToken(),
                            result,
                            clock.instant(),
                            operation.operationType() == SandboxOperationType.SNAPSHOT_RESTORE
                                    || operation.operationType() == SandboxOperationType.SANDBOX_RENEW
                    );
                    var accepted = prewireDenied ? acceptanceService.acceptManagedInlinePrewireDenial(completion)
                            : acceptanceService.accept(completion);
                    return AsyncJobResult.success(safePayload(operation, accepted));
                }
            }
        }
    }

    private SandboxProviderOperationResult invokeProvider(
            SandboxRuntimeScope scope,
            SandboxInstance instance,
            SandboxOperation operation,
            SandboxProviderBinding provider,
            AsyncJob job,
            boolean reconciliation
    ) {
        if (isManagedInlineWrite(operation)) {
            var phase = operation.providerEffect().phase();
            if (reconciliation || phase != SandboxProviderEffectPhase.NOT_STARTED) {
                return recoverManagedInlineWrite(scope, operation, provider, phase);
            }
            if (inlineInputs == null) throw SandboxInlineInputAdmission.denied();
            inlineInputs.withinDispatch(scope, operation, () -> Boolean.TRUE);
        }
        boolean ownsActiveRotation = operation.operationType() == SandboxOperationType.SANDBOX_RENEW
                && instance.status() == SandboxInstanceStatus.ROTATING;
        instance.requireOperationAllowed(operation.operationType(), reconciliation || ownsActiveRotation);
        SandboxProviderRequest request = restoreProviderRequest(scope, operation);
        AtomicReference<SandboxProviderOperationResult> result = new AtomicReference<>();
        SandboxProtectedProviderBinding protectedBinding = protectedBinding(instance);
        bindingProtector.use(
                scope,
                instance.id(),
                instance.providerRouteDigest(),
                protectedBinding,
                preparedBinding -> invokeWithSession(scope, instance, operation, provider, preparedBinding, request, result, job, reconciliation)
        );
        SandboxProviderOperationResult providerResult = result.get();
        if (providerResult == null) {
            throw new SandboxProtocolException("sandbox provider did not return an operation result");
        }
        return providerResult;
    }

    private static boolean isManagedInlineWrite(SandboxOperation operation) {
        return operation.operationType() == SandboxOperationType.FILE_WRITE && SandboxInlineInputOrigin.isManaged(operation.origin());
    }

    private SandboxProviderOperationResult recoverManagedInlineWrite(SandboxRuntimeScope scope, SandboxOperation operation,
            SandboxProviderBinding provider, SandboxProviderEffectPhase phase) {
        if (phase == SandboxProviderEffectPhase.DATA_PLANE_CONFIRMED || phase == SandboxProviderEffectPhase.COMPLETE) {
            var request = typed(restoreProviderRequest(scope, operation), SandboxProviderRequests.SandboxFileWriteRequest.class);
            var recovered = provider.filesystem().recoverConfirmedWrite(operationIdentity(operation), request, effectRecorder(scope, operation));
            if (recovered.isPresent()) return recovered.orElseThrow();
        }
        return new SandboxProviderOperationResult.AcceptanceUnknown(new SandboxError(
                "SANDBOX_INLINE_WRITE_RECONCILIATION_REQUIRED", SandboxErrorCategory.ACCEPTANCE_UNKNOWN,
                "The original Sandbox inline write requires reconciliation", false));
    }

    private SandboxProviderRequest restoreProviderRequest(SandboxRuntimeScope scope, SandboxOperation operation) {
        String requestJson = operations.findTypedRequestJson(scope, operation.id())
                .orElseThrow(() -> new SandboxProtocolException("sandbox operation request cannot be restored"));
        try {
            return requestCodec.decode(operation.operationType(), requestJson);
        } catch (IllegalArgumentException exception) {
            throw new SandboxProtocolException("sandbox operation request cannot be restored");
        }
    }

    private void invokeWithSession(
            SandboxRuntimeScope scope,
            SandboxInstance instance,
            SandboxOperation operation,
            SandboxProviderBinding provider,
            SandboxPreparedProviderBinding preparedBinding,
            SandboxProviderRequest request,
            AtomicReference<SandboxProviderOperationResult> result,
            AsyncJob job,
            boolean reconciliation
    ) {
        Optional<SandboxProtectedProviderSession> protectedSession = protectedSession(instance);
        if (protectedSession.isEmpty()) {
            result.set(dispatchProvider(scope, instance, operation, provider, preparedBinding, request, Optional.empty(), job, reconciliation));
            return;
        }
        sessionProtector.use(
                scope,
                instance.id(),
                instance.providerBindingDigest(),
                protectedSession.get().fencingToken(),
                protectedSession.get(),
                sessionMaterial -> result.set(dispatchProvider(
                        scope,
                        instance,
                        operation,
                        provider,
                        preparedBinding,
                        request,
                        Optional.of(sessionMaterial),
                        job, reconciliation
                ))
        );
    }

    private SandboxProviderOperationResult dispatchProvider(
            SandboxRuntimeScope scope,
            SandboxInstance instance,
            SandboxOperation operation,
            SandboxProviderBinding provider,
            SandboxPreparedProviderBinding preparedBinding,
            SandboxProviderRequest request,
            Optional<SandboxProviderSessionMaterial> sessionMaterial,
            AsyncJob job,
            boolean reconciliation
    ) {
        SandboxNativeDispatchGuard.requireOwned(nativeDispatchGuard,scope,operation,io.saasforge.sandbox.core.runtime.SandboxProviderEffectPhase.NOT_STARTED);
        SandboxProviderRequestContext context = requestContext(scope, instance, operation, preparedBinding, sessionMaterial, job, reconciliation);
        if ((reconciliation || operation.status() == SandboxOperationStatus.UNKNOWN)
                && operation.operationType() == SandboxOperationType.SANDBOX_CREATE) {
            SandboxProviderOperationResult recovered = provider.lifecycle().reconcileCreate(context,
                    typed(request, SandboxProviderRequests.SandboxCreateProviderRequest.class));
            if (recovered instanceof SandboxProviderOperationResult.Completed completed
                    && !(completed.sessionUpdate() instanceof SandboxProviderSessionUpdate.Replace)) {
                return new SandboxProviderOperationResult.AcceptanceUnknown(new SandboxError(
                        "SANDBOX_CREATE_SESSION_RECOVERY_UNCONFIRMED", SandboxErrorCategory.ACCEPTANCE_UNKNOWN,
                        "provider create recovery did not restore usable session material", false));
            }
            return recovered;
        }
        if ((reconciliation || operation.status() == SandboxOperationStatus.UNKNOWN)
                && operation.operationType() == SandboxOperationType.SNAPSHOT_RESTORE) {
            var readback = provider.lifecycle().reconcileControl(context, request, operation.createdAt());
            if (readback.isPresent()) return readback.orElseThrow();
            return listProviderInstance(instance, operation, provider, context);
        }
        if (reconciliation) {
            var readback = provider.lifecycle().reconcileControl(context, request, operation.createdAt());
            if (readback.isPresent()) return readback.get();
        }
        return switch (operation.operationType()) {
            case SANDBOX_CREATE -> provider.lifecycle().create(
                    context,
                    typed(request, SandboxProviderRequests.SandboxCreateProviderRequest.class)
            );
            case SANDBOX_INSPECT -> provider.lifecycle().inspect(
                    context,
                    typed(request, SandboxProviderRequests.SandboxInspectProviderRequest.class)
            );
            case SANDBOX_CONNECT -> provider.lifecycle().connect(
                    context,
                    typed(request, SandboxProviderRequests.SandboxConnectProviderRequest.class)
            );
            case SANDBOX_RENEW -> provider.lifecycle().renew(
                    context,
                    typed(request, SandboxProviderRequests.SandboxRenewProviderRequest.class)
            );
            case SANDBOX_PAUSE -> provider.lifecycle().pause(
                    context,
                    typed(request, SandboxProviderRequests.SandboxPauseProviderRequest.class)
            );
            case SANDBOX_RESUME -> provider.lifecycle().resume(
                    context,
                    typed(request, SandboxProviderRequests.SandboxResumeProviderRequest.class)
            );
            case SANDBOX_KILL -> provider.lifecycle().kill(
                    context,
                    typed(request, SandboxProviderRequests.SandboxKillProviderRequest.class)
            );
            case SANDBOX_LIST -> {
                SandboxProviderListRequest listRequest =
                        typed(request, SandboxProviderRequests.SandboxProviderListRequest.class);
                yield completedDirect(operation, new SandboxProviderResultPayload.ListResult(
                        "SANDBOX_INSTANCE",
                        resultList(listRequest.validateResult(provider.lifecycle().list(context, listRequest)))
                ));
            }
            case PROCESS_START -> provider.process().start(
                    context,
                    typed(request, SandboxProviderRequests.SandboxProcessStartRequest.class)
            );
            case PROCESS_LIST -> {
                SandboxProviderRequests.SandboxProcessListRequest listRequest =
                        typed(request, SandboxProviderRequests.SandboxProcessListRequest.class);
                yield completedDirect(operation, new SandboxProviderResultPayload.ListResult(
                        "PROCESS",
                        resultList(listRequest.validateResult(provider.process().list(context, listRequest)))
                ));
            }
            case PROCESS_INSPECT -> completedDirect(
                    operation,
                    provider.process().inspect(
                            context,
                            typed(request, SandboxProviderRequests.SandboxProcessInspectRequest.class)
                    )
            );
            case PROCESS_ATTACH -> {
                var attachment = typed(request, SandboxProviderRequests.SandboxProcessAttachRequest.class);
                yield completedDirect(operation, attachment.validateResult(provider.process().attach(context, attachment)));
            }
            case PROCESS_INPUT -> provider.process().input(
                    context,
                    typed(request, SandboxProviderRequests.SandboxProcessInputRequest.class)
            );
            case PROCESS_CLOSE_INPUT -> provider.process().closeInput(
                    context,
                    typed(request, SandboxProviderRequests.SandboxProcessCloseInputRequest.class)
            );
            case PROCESS_SIGNAL -> provider.process().signal(
                    context,
                    typed(request, SandboxProviderRequests.SandboxProcessSignalRequest.class)
            );
            case PROCESS_RESIZE -> provider.process().resize(
                    context,
                    typed(request, SandboxProviderRequests.SandboxProcessResizeRequest.class)
            );
            case PROCESS_WAIT -> provider.process().waitForExit(
                    context,
                    typed(request, SandboxProviderRequests.SandboxProcessWaitRequest.class)
            );
            case PROCESS_KILL -> provider.process().kill(
                    context,
                    typed(request, SandboxProviderRequests.SandboxProcessKillRequest.class)
            );
            case FILE_STAT -> completedDirect(
                    operation,
                    provider.filesystem().stat(
                            context,
                            typed(request, SandboxProviderRequests.SandboxFileStatRequest.class)
                    )
            );
            case FILE_READ -> completedDirect(
                    operation,
                    provider.filesystem().read(
                            context,
                            typed(request, SandboxProviderRequests.SandboxFileReadRequest.class)
                    )
            );
            case FILE_WRITE -> provider.filesystem().write(
                    context,
                    typed(request, SandboxProviderRequests.SandboxFileWriteRequest.class)
            );
            case FILE_LIST -> {
                SandboxProviderRequests.SandboxFileListRequest listRequest =
                        typed(request, SandboxProviderRequests.SandboxFileListRequest.class);
                yield completedDirect(operation, new SandboxProviderResultPayload.ListResult(
                        "FILE_ENTRY",
                        resultList(listRequest.validateResult(provider.filesystem().list(context, listRequest)))
                ));
            }
            case FILE_MKDIR -> provider.filesystem().mkdir(
                    context,
                    typed(request, SandboxProviderRequests.SandboxFileMkdirRequest.class)
            );
            case FILE_MOVE -> provider.filesystem().move(
                    context,
                    typed(request, SandboxProviderRequests.SandboxFileMoveRequest.class)
            );
            case FILE_REMOVE -> provider.filesystem().remove(
                    context,
                    typed(request, SandboxProviderRequests.SandboxFileRemoveRequest.class)
            );
            case FILE_WATCH -> provider.filesystem().watch(
                    context,
                    typed(request, SandboxProviderRequests.SandboxFileWatchRequest.class)
            );
            case PORT_EXPOSE -> provider.network().expose(
                    context,
                    typed(request, SandboxProviderRequests.SandboxPortExposeRequest.class)
            );
            case PORT_RESOLVE -> completedDirect(
                    operation,
                    provider.network().resolve(
                            context,
                            typed(request, SandboxProviderRequests.SandboxPortResolveRequest.class)
                    )
            );
            case PORT_REVOKE -> provider.network().revoke(
                    context,
                    typed(request, SandboxProviderRequests.SandboxPortRevokeRequest.class)
            );
            case PORT_REQUEST -> {
                var http = typed(request, io.saasforge.sandbox.provider.SandboxPortHttpRequest.class);
                var result = provider.network().request(context, http);
                if (result instanceof SandboxProviderOperationResult.Completed completed) {
                    if (!(completed.result() instanceof io.saasforge.sandbox.provider.SandboxPortHttpResponse response)) {
                        throw new SandboxProtocolException("port HTTP response type is invalid");
                    }
                    response.validateFor(http);
                }
                yield result;
            }
            case SNAPSHOT_CREATE -> provider.snapshot().create(
                    context,
                    typed(request, SandboxProviderRequests.SandboxSnapshotCreateRequest.class)
            );
            case SNAPSHOT_RESTORE -> provider.snapshot().restore(
                    context,
                    typed(request, SandboxProviderRequests.SandboxSnapshotRestoreRequest.class)
            );
            case USAGE_READ -> provider.provider().usage(
                    context,
                    typed(request, SandboxProviderRequests.SandboxUsageReadRequest.class)
            );
        };
    }

    private SandboxProviderOperationResult listProviderInstance(
            SandboxInstance instance,
            SandboxOperation operation,
            SandboxProviderBinding provider,
            SandboxProviderRequestContext context
    ) {
        SandboxProviderListRequest request = listRequest(instance, operation);
        // A recovery read must neither call the side-effect method nor reuse its cached receipt.
        var queryIdentity = new SandboxProviderOperationIdentity(operation.id(), SandboxOperationType.SANDBOX_LIST,
                operation.sandboxId(), "sandbox-recovery-query-" + java.util.UUID.randomUUID(),
                io.saasforge.sandbox.provider.SandboxContentDigests.sha256(
                        requestCodec.encode(SandboxOperationType.SANDBOX_LIST, request)
                                .getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        var queryContext = new SandboxProviderRequestContext(context.scope(), queryIdentity,
                context.templateDigest(), context.profileDigest(), context.preparedBinding(),
                context.effectRecorder(), context.sessionMaterial(), context.traceParent(), context.leaseId(), context.fencingToken(),
                context.issuedAt(), context.deadline(), context.jobProof());
        List<SandboxProviderInstanceView> views = provider.lifecycle().list(queryContext, request);
        if (operation.operationType() == SandboxOperationType.SNAPSHOT_RESTORE) {
            // Same-reference in-place restores require positive evidence too; existence proves nothing.
            views = views.stream().filter(view -> recoveryAttempt(operation).equals(view.resourceAttempt())).toList();
        }
        views = request.validateResult(views);
        Optional<String> expectedScopeTag = instance.providerScopeTag();
        Optional<SandboxProviderInstanceReference> expectedReference = instance.providerInstanceReference();
        for (SandboxProviderInstanceView view : views) {
            if (!view.logicalSandboxId().equals(instance.id())) {
                continue;
            }
            if (expectedScopeTag.isPresent() && !expectedScopeTag.get().equals(view.providerScopeTag())) {
                throw new SandboxLeaseLostException("provider list returned a different sandbox scope tag");
            }
            if (expectedReference.isPresent() && !expectedReference.get().equals(view.reference())) {
                throw new SandboxProtocolException("provider list returned a different sandbox provider reference");
            }
            return new SandboxProviderOperationResult.Completed(
                    view,
                    receipt(operation),
                    new SandboxProviderSessionUpdate.Unchanged()
            );
        }
        if (operation.operationType() == SandboxOperationType.SNAPSHOT_RESTORE) {
            return new SandboxProviderOperationResult.AcceptanceUnknown(new SandboxError(
                    "SANDBOX_RESTORE_COMPLETION_UNCONFIRMED", SandboxErrorCategory.ACCEPTANCE_UNKNOWN,
                    "sandbox restore completion has not been proven", false));
        }
        return rejected("SANDBOX_PROVIDER_INSTANCE_NOT_FOUND", "sandbox provider instance is not visible");
    }

    private SandboxProviderListRequest listRequest(SandboxInstance instance, SandboxOperation operation) {
        Optional<SandboxProviderInstanceReference> reference = instance.providerInstanceReference();
        Optional<SandboxProviderResourceAttempt> attempt = recoveryAttempt(operation);
        if (reference.isEmpty() && attempt.isEmpty()) {
            throw new SandboxProtocolException("sandbox provider list requires a provider reference or resource attempt");
        }
        return new SandboxProviderListRequest(List.of(new SandboxProviderInstanceSelector(
                instance.id(),
                reference,
                instance.providerScopeTag().orElseThrow(() ->
                        new SandboxProtocolException("sandbox provider scope tag is missing")),
                attempt
        )));
    }

    private static Optional<SandboxProviderResourceAttempt> recoveryAttempt(SandboxOperation operation) {
        if (operation.operationType() == SandboxOperationType.SANDBOX_CREATE) {
            return Optional.of(new SandboxProviderResourceAttempt(
                    SandboxProviderResourceAttemptKind.INITIAL_CREATE,
                    operation.id(),
                    operation.operationType(),
                    operation.canonicalRequestDigest()
            ));
        }
        if (operation.operationType() == SandboxOperationType.SNAPSHOT_RESTORE) {
            return Optional.of(new SandboxProviderResourceAttempt(
                    SandboxProviderResourceAttemptKind.SNAPSHOT_REPLACEMENT,
                    operation.id(),
                    operation.operationType(),
                    operation.canonicalRequestDigest()
            ));
        }
        return Optional.empty();
    }

    private SandboxProviderRequestContext requestContext(
            SandboxRuntimeScope scope,
            SandboxInstance instance,
            SandboxOperation operation,
            SandboxPreparedProviderBinding preparedBinding,
            Optional<SandboxProviderSessionMaterial> sessionMaterial,
            AsyncJob job,
            boolean reconciliation
    ) {
        Instant issuedAt = clock.instant();
        var identity = operationIdentity(operation);
        var proof = job.status() == io.saasforge.asynctask.core.AsyncJobStatus.RUNNING
                ? new io.saasforge.sandbox.provider.SandboxProviderJobProof(job.jobId(), job.attempts(), job.startedAt(),
                        identity, operation.fencingToken(), operation.versionNo(), instance.providerRouteDigest(), reconciliation)
                : null;
        Instant deadline = issuedAt.plusSeconds(30);
        if (proof != null && job.timeoutAt() != null && job.timeoutAt().isBefore(deadline)) {
            deadline = job.timeoutAt();
        }
        return new SandboxProviderRequestContext(
                scope,
                identity,
                instance.templateDigest(),
                instance.profileDigest(),
                preparedBinding,
                effectRecorder(scope, operation),
                sessionMaterial,
                Optional.empty(),
                "sandbox-operation-" + operation.id(),
                instance.fencingToken(),
                issuedAt,
                deadline,
                proof
        );
    }

    private static SandboxProviderOperationIdentity operationIdentity(SandboxOperation operation) {
        return new SandboxProviderOperationIdentity(operation.id(), operation.operationType(), operation.sandboxId(),
                operation.idempotencyKey(), operation.canonicalRequestDigest());
    }

    private PersistentSandboxProviderEffectRecorder effectRecorder(SandboxRuntimeScope scope, SandboxOperation operation) {
        return new PersistentSandboxProviderEffectRecorder(operations, scope, operation.id(), clock, nativeDispatchGuard, inlineInputs);
    }

    private static SandboxProtectedProviderBinding protectedBinding(SandboxInstance instance) {
        return new SandboxProtectedProviderBinding(
                instance.providerBindingPayload().orElseThrow(),
                instance.providerRouteDigest(),
                instance.providerBindingDigest()
        );
    }

    private static Optional<SandboxProtectedProviderSession> protectedSession(SandboxInstance instance) {
        if (!instance.hasProtectedProviderSession()) {
            return Optional.empty();
        }
        return Optional.of(new SandboxProtectedProviderSession(
                instance.providerSessionPayload().orElseThrow(),
                instance.providerBindingDigest(),
                instance.providerSessionFormat().orElseThrow(),
                instance.providerSessionDigest().orElseThrow(),
                instance.providerSessionFencingToken().orElseThrow()
        ));
    }

    private static boolean hasProviderRequest(SandboxOperation operation) {
        if (operation.status() == SandboxOperationStatus.UNKNOWN) {
            return operation.operationType() == SandboxOperationType.SANDBOX_CREATE
                    || operation.operationType() == SandboxOperationType.SNAPSHOT_RESTORE;
        }
        return switch (operation.operationType()) {
            case SANDBOX_CREATE,
                    SANDBOX_INSPECT,
                    SANDBOX_CONNECT,
                    SANDBOX_RENEW,
                    SANDBOX_PAUSE,
                    SANDBOX_RESUME,
                    SANDBOX_KILL,
                    SANDBOX_LIST,
                    USAGE_READ -> true;
            default -> false;
        };
    }

    private static SandboxProviderOperationResult rejected(String code, String message) {
        return new SandboxProviderOperationResult.Rejected(new SandboxError(
                code,
                SandboxErrorCategory.PERMANENT,
                message,
                false
        ));
    }

    private SandboxProviderReceipt receipt(SandboxOperation operation) {
        return new SandboxProviderReceipt("sandbox-operation-" + operation.id(), clock.instant());
    }

    private SandboxProviderOperationResult.Completed completedDirect(
            SandboxOperation operation,
            SandboxProviderResultPayload payload
    ) {
        return new SandboxProviderOperationResult.Completed(
                payload,
                receipt(operation),
                new SandboxProviderSessionUpdate.Unchanged()
        );
    }

    private static List<SandboxProviderResultPayload> resultList(List<? extends SandboxProviderResultPayload> items) {
        return List.copyOf(items);
    }

    private static <T extends SandboxProviderRequest> T typed(SandboxProviderRequest request, Class<T> type) {
        return type.cast(request);
    }

    private static Map<String, Object> safePayload(SandboxOperation operation) {
        return Map.of(
                "operationId", operation.id().toString(),
                "operationStatus", operation.status().name()
        );
    }

    private static Map<String, Object> safePayload(SandboxOperation operation, SandboxOperationView accepted) {
        if (accepted == null) {
            return safePayload(operation);
        }
        return Map.of(
                "operationId", accepted.operationId().toString(),
                "operationStatus", accepted.status().name()
        );
    }
}
