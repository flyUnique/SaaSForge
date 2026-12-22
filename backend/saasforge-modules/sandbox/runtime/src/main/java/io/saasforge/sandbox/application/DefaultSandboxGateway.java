package io.saasforge.sandbox.application;

import io.saasforge.sandbox.application.reconcile.SandboxExpiryReconciler;

import io.saasforge.sandbox.core.runtime.SandboxInstance;
import io.saasforge.sandbox.core.runtime.SandboxError;
import io.saasforge.sandbox.core.runtime.SandboxErrorCategory;
import io.saasforge.sandbox.core.runtime.SandboxException;
import io.saasforge.sandbox.core.runtime.SandboxLeaseLostException;
import io.saasforge.sandbox.core.runtime.SandboxInstanceStatus;
import io.saasforge.sandbox.core.runtime.SandboxOperation;
import io.saasforge.sandbox.core.runtime.SandboxOperationOrigin;
import io.saasforge.sandbox.core.runtime.SandboxOperationNotFoundException;
import io.saasforge.sandbox.core.runtime.SandboxOperationType;
import io.saasforge.sandbox.core.runtime.SandboxOperationStatus;
import io.saasforge.sandbox.core.runtime.SandboxProcess;
import io.saasforge.sandbox.core.runtime.SandboxProcessStatus;
import io.saasforge.sandbox.core.runtime.SandboxProviderEffectPhase;
import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;
import io.saasforge.sandbox.port.SandboxEventRepository;
import io.saasforge.sandbox.port.SandboxEventRepository.SandboxEventRecord;
import io.saasforge.sandbox.port.SandboxInstanceRepository;
import io.saasforge.sandbox.port.SandboxOperationRepository;
import io.saasforge.sandbox.port.SandboxProcessRepository;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxKillProviderRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxPauseProviderRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProviderInstanceReference;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProviderRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProcessStartRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxRenewProviderRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxResumeProviderRequest;

import io.saasforge.sandbox.port.SandboxInlineInputAdmission;
import io.saasforge.sandbox.port.SandboxInlineInputOrigin;
import io.saasforge.sandbox.port.SandboxInlineInputWrite;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxFileWriteRequest;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.Objects;

public class DefaultSandboxGateway implements SandboxGateway {

    private final SandboxRouteResolver routeResolver;
    private final SandboxOperationFactory operationFactory;
    private final SandboxInstanceRepository instances;
    private final SandboxProcessRepository processes;
    private final SandboxOperationRepository operations;
    private final SandboxEventRepository events;
    private final SandboxAsyncJobSubmitter asyncJobSubmitter;
    private final SandboxQueryService queryService;
    private final Clock clock;
    private final SandboxInlineInputAdmission inlineInputs;

    public DefaultSandboxGateway(
            SandboxRouteResolver routeResolver,
            SandboxOperationFactory operationFactory,
            SandboxInstanceRepository instances,
            SandboxProcessRepository processes,
            SandboxOperationRepository operations,
            SandboxEventRepository events,
            SandboxQueryService queryService,
            SandboxAsyncJobSubmitter asyncJobSubmitter,
            Clock clock
    ) {
        this(routeResolver, operationFactory, instances, processes, operations, events, queryService, asyncJobSubmitter, clock, null);
    }

    public DefaultSandboxGateway(
            SandboxRouteResolver routeResolver,
            SandboxOperationFactory operationFactory,
            SandboxInstanceRepository instances,
            SandboxProcessRepository processes,
            SandboxOperationRepository operations,
            SandboxEventRepository events,
            SandboxQueryService queryService,
            SandboxAsyncJobSubmitter asyncJobSubmitter,
            Clock clock,
            SandboxInlineInputAdmission inlineInputs
    ) {
        this.routeResolver = Objects.requireNonNull(routeResolver, "routeResolver must not be null");
        this.operationFactory = Objects.requireNonNull(operationFactory, "operationFactory must not be null");
        this.instances = Objects.requireNonNull(instances, "instances must not be null");
        this.processes = Objects.requireNonNull(processes, "processes must not be null");
        this.operations = Objects.requireNonNull(operations, "operations must not be null");
        this.events = Objects.requireNonNull(events, "events must not be null");
        this.queryService = Objects.requireNonNull(queryService, "queryService must not be null");
        this.asyncJobSubmitter = Objects.requireNonNull(asyncJobSubmitter, "asyncJobSubmitter must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
        this.inlineInputs = inlineInputs;
    }

    @Override
    @Transactional
    public SandboxInstanceView create(CreateSandboxCommand command) {
        return create(command, null).sandbox();
    }

    @Override
    @Transactional
    public InlineExecutionCreation createForInlineExecution(CreateSandboxCommand command) {
        if (command.inlineInputDigest() == null) {
            throw new IllegalArgumentException("Sandbox inline execution requires a committed input manifest");
        }
        return create(command, null);
    }

    @Override
    public boolean supportsSelectedCreation() {
        return true;
    }

    @Override
    @Transactional
    public SandboxInstanceView createSelected(CreateSandboxCommand command, SandboxMetadataSelection selection) {
        return create(command, Objects.requireNonNull(selection, "selection must not be null")).sandbox();
    }

    private InlineExecutionCreation create(CreateSandboxCommand command, SandboxMetadataSelection selection) {
        CreateSandboxCommand requiredCommand = Objects.requireNonNull(command, "command must not be null");
        SandboxResolvedRoute selected = selection == null ? null : routeResolver.resolve(requiredCommand);
        if (selection != null) {
            selection.requireMatches(selected.templateDigest(), selected.profileDigest(), selected.providerRouteDigest());
        }
        Long sandboxId = operationFactory.nextId();
        Instant now = clock.instant();
        var actor = requiredCommand.actor();
        String requestDigest = operationFactory.creationRequestDigest(requiredCommand);
        var identity = instances.reserveCreation(new SandboxInstanceRepository.SandboxCreationIdentity(
                requiredCommand.scope(), requiredCommand.idempotencyKey(), requestDigest, sandboxId,
                actor.actorType(), actor.actorId(), actor.executionReference(), now));
        if (!requestDigest.equals(identity.requestDigest())) {
            throw new io.saasforge.sandbox.core.runtime.SandboxProtocolException(
                    "sandbox creation idempotency key has a different request digest");
        }
        if (!sandboxId.equals(identity.sandboxId())) {
            if (selection != null) {
                SandboxInstance original = instances.findById(requiredCommand.scope(), identity.sandboxId())
                        .orElseThrow(() -> new io.saasforge.sandbox.core.runtime.SandboxProtocolException("selected sandbox is unavailable"));
                selection.requireMatches(original.templateDigest(), original.profileDigest(), original.providerRouteDigest());
            }
            return new InlineExecutionCreation(queryService.inspect(requiredCommand.scope(), identity.sandboxId()), false);
        }
        SandboxResolvedRoute route = selected == null ? routeResolver.resolve(requiredCommand) : selected;
        SandboxInstance instance = SandboxInstance.requested(
                sandboxId,
                requiredCommand.scope(),
                requiredCommand.ownerType(),
                requiredCommand.ownerRef(),
                route.templateCode(),
                route.templateVersion(),
                route.templateDigest(),
                route.profileCode(),
                route.profileVersion(),
                route.profileDigest(),
                route.providerCode(),
                route.protocolVersion(),
                route.providerRouteDigest(),
                route.providerRouteSnapshot(),
                now.plus(route.ttl()),
                now
        );
        SandboxOperationDraft draft = operationFactory.createCreateOperation(requiredCommand, instance);
        instances.insert(instance);
        operations.insert(draft.operation(), draft.requestJson());
        events.insert(initialEvent(instance, draft.operation(), draft.requestJson(), now));
        submit(draft.operation());
        return new InlineExecutionCreation(SandboxQueryService.toView(instance), true);
    }

    @Override
    public SandboxInstanceView inspect(InspectSandboxCommand command) {
        InspectSandboxCommand requiredCommand = Objects.requireNonNull(command, "command must not be null");
        return queryService.inspect(requiredCommand.scope(), requiredCommand.sandboxId());
    }

    @Override
    @Transactional
    public SandboxInstanceView renew(RenewSandboxCommand command) {
        RenewSandboxCommand requiredCommand = Objects.requireNonNull(command, "command must not be null");
        SandboxActorRef actor = requiredCommand.actor();
        enqueueDirectOperation(
                requiredCommand.scope(),
                requiredCommand.sandboxId(),
                SandboxOperationType.SANDBOX_RENEW,
                (instance, requestedAt) -> new SandboxRenewProviderRequest(
                        requireProviderInstanceReference(instance),
                        requestedAt.plusSeconds(requiredCommand.ttlSeconds())
                ),
                requiredCommand.idempotencyKey(),
                new SandboxOperationOrigin(
                        actor.actorType(), actor.actorId(), actor.executionReference(), "SANDBOX_RENEW")
        );
        return queryService.inspect(requiredCommand.scope(), requiredCommand.sandboxId());
    }

    @Override
    @Transactional
    public SandboxInstanceView pause(PauseSandboxCommand command) {
        PauseSandboxCommand requiredCommand = Objects.requireNonNull(command, "command must not be null");
        enqueueDirectOperation(
                requiredCommand.scope(),
                requiredCommand.sandboxId(),
                SandboxOperationType.SANDBOX_PAUSE,
                (instance, requestedAt) -> new SandboxPauseProviderRequest(requireProviderInstanceReference(instance)),
                requiredCommand.idempotencyKey(),
                new SandboxOperationOrigin(requiredCommand.actor().actorType(), requiredCommand.actor().actorId(),
                        requiredCommand.actor().executionReference(), "SANDBOX_PAUSE")
        );
        return queryService.inspect(requiredCommand.scope(), requiredCommand.sandboxId());
    }

    @Override
    @Transactional
    public SandboxInstanceView resume(ResumeSandboxCommand command) {
        ResumeSandboxCommand requiredCommand = Objects.requireNonNull(command, "command must not be null");
        enqueueDirectOperation(
                requiredCommand.scope(),
                requiredCommand.sandboxId(),
                SandboxOperationType.SANDBOX_RESUME,
                (instance, requestedAt) -> new SandboxResumeProviderRequest(requireProviderInstanceReference(instance), java.util.Optional.empty()),
                requiredCommand.idempotencyKey(),
                new SandboxOperationOrigin(requiredCommand.actor().actorType(), requiredCommand.actor().actorId(),
                        requiredCommand.actor().executionReference(), "SANDBOX_RESUME")
        );
        return queryService.inspect(requiredCommand.scope(), requiredCommand.sandboxId());
    }

    @Override
    @Transactional
    public SandboxProcessView startProcess(StartSandboxProcessCommand command) {
        StartSandboxProcessCommand requiredCommand = Objects.requireNonNull(command, "command must not be null");
        SandboxInstance instance = requireInstanceForUpdate(requiredCommand.scope(), requiredCommand.sandboxId());
        var existing = operations.findByIdempotencyKey(requiredCommand.scope(), requiredCommand.sandboxId(), requiredCommand.idempotencyKey());
        if (existing.isPresent()) {
            return originalProcess(requiredCommand, existing.orElseThrow());
        }
        instance.requireOperationAllowed(SandboxOperationType.PROCESS_START, false);
        Long processId = operationFactory.nextId();
        SandboxProcessStartRequest request = new SandboxProcessStartRequest(
                requireProviderInstanceReference(instance),
                processId,
                requiredCommand.executable(),
                requiredCommand.args(),
                requiredCommand.cwd(),
                requiredCommand.environmentLiterals(),
                requiredCommand.limits(),
                requiredCommand.pty()
        );
        SandboxOperationDraft draft = operationFactory.createOperation(
                requiredCommand.scope(),
                requiredCommand.sandboxId(),
                SandboxOperationType.PROCESS_START,
                request,
                requiredCommand.idempotencyKey()
        );
        draft.operation().recordOrigin(origin(requiredCommand.actor(), "PROCESS_START"));
        SandboxProcess process = new SandboxProcess(
                processId,
                requiredCommand.scope(),
                requiredCommand.sandboxId(),
                draft.operation().id(),
                requireBindingDigest(instance),
                SandboxProcessStatus.QUEUED,
                clock.instant()
        );
        operations.insert(draft.operation(), draft.requestJson());
        processes.insert(process);
        submit(draft.operation());
        return SandboxQueryService.toView(process, requiredCommand.executable());
    }

    @Override
    public SandboxProcessView recoverAcceptedProcessStart(StartSandboxProcessCommand command) {
        var operation = operations.findByIdempotencyKey(command.scope(), command.sandboxId(), command.idempotencyKey())
                .orElseThrow(DefaultSandboxGateway::idempotencyConflict);
        if (operation.status() != SandboxOperationStatus.SUCCEEDED || operation.origin() == null
                || !command.actor().actorType().equals(operation.origin().actorType())
                || !Objects.equals(command.actor().actorId(), operation.origin().actorId())) throw idempotencyConflict();
        return originalProcess(command, operation);
    }

    private SandboxProcessView originalProcess(StartSandboxProcessCommand requiredCommand, SandboxOperation operation) {
        if (operation.operationType() != SandboxOperationType.PROCESS_START) {
            throw idempotencyConflict();
        }
        var original = (SandboxProcessStartRequest) storedRequest(operation);
        var candidate = new SandboxProcessStartRequest(original.instance(), original.logicalProcessId(),
                requiredCommand.executable(), requiredCommand.args(), requiredCommand.cwd(),
                requiredCommand.environmentLiterals(), requiredCommand.limits(), requiredCommand.pty());
        operationFactory.requireSameRequest(operation, SandboxOperationType.PROCESS_START, candidate);
        var process = processes.findById(requiredCommand.scope(), original.logicalProcessId())
                .orElseThrow(() -> new SandboxOperationNotFoundException(original.logicalProcessId()));
        if (!requiredCommand.sandboxId().equals(process.sandboxId()) || !operation.id().equals(process.operationId())) {
            throw idempotencyConflict();
        }
        return SandboxQueryService.toView(process, original.executable());
    }

    @Override
    @Transactional
    public SandboxOperationView operate(SandboxOperationCommand command) {
        SandboxOperationCommand requiredCommand = Objects.requireNonNull(command, "command must not be null");
        SandboxInstance instance = requireInstanceForUpdate(requiredCommand.scope(), requiredCommand.sandboxId());
        return operations.findByIdempotencyKey(
                        requiredCommand.scope(),
                        requiredCommand.sandboxId(),
                        requiredCommand.idempotencyKey())
                .map(existing -> {
                    operationFactory.requireSameRequest(existing, requiredCommand.operationType(), requiredCommand.request());
                    return SandboxQueryService.toView(existing);
                })
                .orElseGet(() -> {
                    instance.requireOperationAllowed(requiredCommand.operationType(), false);
                    return insertOperation(requiredCommand, instance, operationFactory.createOperation(requiredCommand));
                });
    }

    @Override
    @Transactional
    public SandboxOperationView writeInlineInput(SandboxOperationCommand command, SandboxInlineInputWrite input) {
        var instance = requireInstanceForUpdate(command.scope(), command.sandboxId());
        if (inlineInputs == null || command.operationType() != SandboxOperationType.FILE_WRITE
                || !(command.request() instanceof SandboxFileWriteRequest write)
                || !input.matches(command, write) || instance.fencingToken() != input.witness().fence()
                || instance.providerInstanceReference().filter(write.instance()::equals).isEmpty()) {
            throw SandboxInlineInputAdmission.denied();
        }
        var origin = inlineInputs.lockRegistration(instance, input);
        var existing = operations.findByIdempotencyKey(command.scope(), command.sandboxId(), command.idempotencyKey());
        if (existing.isPresent()) {
            var original = existing.orElseThrow();
            operationFactory.requireSameRequest(original, command.operationType(), command.request());
            if (!origin.equals(original.origin())) throw idempotencyConflict();
            return SandboxQueryService.toView(original);
        }
        instance.requireOperationAllowed(SandboxOperationType.FILE_WRITE, false);
        var draft = operationFactory.createOperation(command.scope(), command.sandboxId(), command.operationType(),
                command.request(), command.idempotencyKey());
        draft.operation().recordOrigin(origin);
        return insertOperation(command, instance, draft);
    }

    @Override
    public SandboxOperationResultView operationResult(QuerySandboxOperationResultCommand command) {
        QuerySandboxOperationResultCommand requiredCommand =
                Objects.requireNonNull(command, "command must not be null");
        return queryService.operationResult(requiredCommand.scope(), requiredCommand.operationId());
    }

    @Override
    @Transactional
    public SandboxInstanceView requestTerminate(RequestSandboxTerminateCommand command) {
        RequestSandboxTerminateCommand requiredCommand = Objects.requireNonNull(command, "command must not be null");
        SandboxActorRef actor = requiredCommand.actor();
        SandboxOperationOrigin origin = new SandboxOperationOrigin(
                actor.actorType(), actor.actorId(), actor.executionReference(), requiredCommand.reason());
        if ("SYSTEM".equals(actor.actorType()) && actor.actorId() == null
                && SandboxExpiryReconciler.EXECUTION_REFERENCE.equals(actor.executionReference())
                && "EXPIRED".equals(requiredCommand.reason())) {
            SandboxInstance current = requireInstanceForUpdate(requiredCommand.scope(), requiredCommand.sandboxId());
            // The expiry scan is only a candidate list; renewal may commit before this lock is acquired.
            if (current.expiresAt().isAfter(clock.instant())) {
                return queryService.inspect(requiredCommand.scope(), requiredCommand.sandboxId());
            }
        }
        enqueueDirectOperation(
                requiredCommand.scope(),
                requiredCommand.sandboxId(),
                SandboxOperationType.SANDBOX_KILL,
                (instance, requestedAt) -> new SandboxKillProviderRequest(requireProviderInstanceReference(instance)),
                requiredCommand.idempotencyKey(),
                origin
        );
        return queryService.inspect(requiredCommand.scope(), requiredCommand.sandboxId());
    }

    @Override
    @Transactional
    public SandboxOperationView reconcile(ReconcileSandboxOperationCommand command) {
        ReconcileSandboxOperationCommand requiredCommand = Objects.requireNonNull(command, "command must not be null");
        SandboxOperation operation = operations.findByIdForUpdate(requiredCommand.scope(), requiredCommand.operationId())
                .orElseThrow(() -> new SandboxOperationNotFoundException(requiredCommand.operationId()));
        if (operation.status() != SandboxOperationStatus.UNKNOWN) {
            throw new SandboxException(new SandboxError(
                    "SANDBOX_OPERATION_NOT_RECONCILABLE", SandboxErrorCategory.PERMANENT,
                    "Only UNKNOWN operations can be reconciled", false));
        }
        operation = markProviderEffectReconciling(operation);
        long expectedVersionNo = operation.versionNo();
        operation.requestReconciliation(clock.instant());
        if (!operations.updateIfVersionMatches(operation, expectedVersionNo)) {
            throw new SandboxLeaseLostException("operation reconciliation lost the persistence race");
        }
        submit(operation, "sandbox-reconcile-" + operation.id() + "-" + operation.versionNo(), true);
        return SandboxQueryService.toView(operation);
    }

    private SandboxOperation markProviderEffectReconciling(SandboxOperation operation) {
        if (operation.operationType() == SandboxOperationType.FILE_WRITE && SandboxInlineInputOrigin.isManaged(operation.origin())) {
            // The worker can adopt the original durable result or leave it unknown. Preserve the effect evidence.
            return operation;
        }
        if (operation.providerEffect().phase() == SandboxProviderEffectPhase.COMPLETE
                || operation.providerEffect().phase() == SandboxProviderEffectPhase.RECONCILING) {
            return operation;
        }
        if (!operations.advanceProviderEffect(
                operation.scope(),
                operation.id(),
                operation.providerEffect().version(),
                operation.providerEffect().phase(),
                SandboxProviderEffectPhase.RECONCILING,
                operation.providerEffect().providerReferenceDigest(),
                clock.instant())) {
            throw new SandboxLeaseLostException("stale provider effect version");
        }
        // Provider effects have their own persistence CAS and are excluded from ordinary status updates.
        return operations.findByIdForUpdate(operation.scope(), operation.id())
                .orElseThrow(() -> new SandboxLeaseLostException("reconciled operation disappeared"));
    }

    private SandboxOperationView insertOperation(SandboxOperationCommand command, SandboxInstance instance, SandboxOperationDraft draft) {
        String bindingDigest = command.request() instanceof SandboxProcessStartRequest
                ? requireBindingDigest(instance)
                : null;
        operations.insert(draft.operation(), draft.requestJson());
        if (command.request() instanceof SandboxProcessStartRequest request) {
            SandboxProcess process = new SandboxProcess(
                    request.logicalProcessId(),
                    command.scope(),
                    command.sandboxId(),
                    draft.operation().id(),
                    bindingDigest,
                    SandboxProcessStatus.QUEUED,
                    clock.instant()
            );
            processes.insert(process);
        }
        submit(draft.operation());
        return SandboxQueryService.toView(draft.operation());
    }

    private SandboxOperationView enqueueDirectOperation(
            SandboxRuntimeScope scope,
            Long sandboxId,
            SandboxOperationType type,
            java.util.function.BiFunction<SandboxInstance, Instant, SandboxProviderRequest> requestFactory,
            String idempotencyKey,
            SandboxOperationOrigin origin
    ) {
        SandboxInstance instance = requireInstanceForUpdate(scope, sandboxId);
        return operations.findByIdempotencyKey(scope, sandboxId, idempotencyKey)
                .map(existing -> {
                    if (existing.operationType() != type) {
                        throw idempotencyConflict();
                    }
                    if (type == SandboxOperationType.SANDBOX_RENEW) {
                        var original = (SandboxRenewProviderRequest) storedRequest(existing);
                        var candidate = (SandboxRenewProviderRequest) requestFactory.apply(instance, existing.createdAt());
                        operationFactory.requireSameRequest(existing, type,
                                new SandboxRenewProviderRequest(original.instance(), candidate.expiresAt()));
                    }
                    return SandboxQueryService.toView(existing);
                })
                .orElseGet(() -> {
                    SandboxInstanceStatus transition = switch (type) {
                        case SANDBOX_PAUSE -> SandboxInstanceStatus.PAUSING;
                        case SANDBOX_RESUME -> SandboxInstanceStatus.RESUMING;
                        case SANDBOX_KILL -> SandboxInstanceStatus.TERMINATING;
                        default -> null;
                    };
                    if (transition != null && (operations.existsUnresolvedByType(scope, sandboxId, type)
                            || (instance.status() == transition
                            && !operations.existsDefinitiveFailureByType(scope, sandboxId, type)))) {
                        throw new SandboxException(new SandboxError(type == SandboxOperationType.SANDBOX_KILL
                                ? "SANDBOX_TERMINATION_IN_PROGRESS" : "SANDBOX_LIFECYCLE_IN_PROGRESS",
                                SandboxErrorCategory.ACCEPTANCE_UNKNOWN,
                                "existing sandbox lifecycle operation must be reconciled before retry", false));
                    }
                    instance.requireOperationAllowed(type, false);
                    long expectedVersionNo = instance.versionNo();
                    boolean instanceChanged = transitionForLifecycleRequest(instance, type);
                    Instant requestedAt = clock.instant().truncatedTo(java.time.temporal.ChronoUnit.MICROS);
                    SandboxOperationDraft draft = operationFactory.createOperation(
                            scope,
                            sandboxId,
                            type,
                            requestFactory.apply(instance, requestedAt),
                            idempotencyKey,
                            requestedAt
                    );
                    if (origin != null) {
                        draft.operation().recordOrigin(origin);
                    }
                    if (instanceChanged && !instances.updateIfVersionMatches(instance, expectedVersionNo)) {
                        throw new SandboxLeaseLostException(
                                "sandbox lifecycle request lost the persistence race");
                    }
                    operations.insert(draft.operation(), draft.requestJson());
                    submit(draft.operation());
                    return SandboxQueryService.toView(draft.operation());
                });
    }

    private SandboxProviderRequest storedRequest(SandboxOperation operation) {
        return operationFactory.decodeRequest(operation.operationType(), operations.findTypedRequestJson(operation.scope(), operation.id())
                .orElseThrow(() -> new SandboxOperationNotFoundException(operation.id())));
    }

    private static SandboxOperationOrigin origin(SandboxActorRef actor, String reason) {
        return new SandboxOperationOrigin(actor.actorType(), actor.actorId(), actor.executionReference(), reason);
    }

    private static io.saasforge.sandbox.core.runtime.SandboxProtocolException idempotencyConflict() {
        return new io.saasforge.sandbox.core.runtime.SandboxProtocolException(
                "sandbox operation idempotency key has a different request");
    }

    private boolean transitionForLifecycleRequest(SandboxInstance instance, SandboxOperationType type) {
        if (type == SandboxOperationType.SANDBOX_RENEW) {
            if (instance.status() == SandboxInstanceStatus.ROTATING) {
                return false;
            }
            instance.beginSessionRotation(clock.instant(), instance.fencingToken());
            return true;
        }
        SandboxInstanceStatus next = switch (type) {
            case SANDBOX_PAUSE -> SandboxInstanceStatus.PAUSING;
            case SANDBOX_RESUME -> SandboxInstanceStatus.RESUMING;
            case SANDBOX_KILL -> SandboxInstanceStatus.TERMINATING;
            default -> null;
        };
        if (next == null || instance.status() == next) {
            return false;
        }
        instance.transitionTo(next, clock.instant(), instance.fencingToken());
        return true;
    }

    private SandboxInstance requireInstance(SandboxRuntimeScope scope, Long sandboxId) {
        return instances.findById(
                        Objects.requireNonNull(scope, "scope must not be null"),
                        requirePositive(sandboxId, "sandboxId"))
                .orElseThrow(() -> new SandboxOperationNotFoundException(sandboxId));
    }

    private SandboxInstance requireInstanceForUpdate(SandboxRuntimeScope scope, Long sandboxId) {
        return instances.findByIdForUpdate(
                        Objects.requireNonNull(scope, "scope must not be null"),
                        requirePositive(sandboxId, "sandboxId"))
                .orElseThrow(() -> new SandboxOperationNotFoundException(sandboxId));
    }

    private SandboxEventRecord initialEvent(
            SandboxInstance instance,
            SandboxOperation operation,
            String requestJson,
            Instant now
    ) {
        return new SandboxEventRecord(
                operationFactory.nextId(),
                instance.scope(),
                instance.id(),
                1L,
                "runtime-created-" + operation.id(),
                operation.canonicalRequestDigest(),
                operation.id(),
                operation.operationType(),
                instance.providerRouteDigest(),
                operation.canonicalRequestDigest(),
                instance.fencingToken(),
                requestJson,
                now
        );
    }

    private void submit(SandboxOperation operation) {
        submit(operation, "sandbox-delivery-" + operation.id(), false);
    }

    private void submit(SandboxOperation operation, String deliveryKey, boolean reconciliation) {
        asyncJobSubmitter.submit(new SandboxAsyncJobSubmission(
                operation.scope(),
                operation.sandboxId(),
                operation.id(),
                operation.operationType(),
                deliveryKey,
                reconciliation ? SandboxAsyncJobSubmission.reconciliationPayloadFor(operation.id())
                        : SandboxAsyncJobSubmission.payloadFor(operation.id())
        ));
    }

    private static String requireBindingDigest(SandboxInstance instance) {
        String digest = instance.providerBindingDigest();
        if (digest == null) {
            throw new IllegalStateException("sandbox provider binding is not prepared");
        }
        return digest;
    }

    private static SandboxProviderInstanceReference requireProviderInstanceReference(SandboxInstance instance) {
        return instance.providerInstanceReference()
                .orElseThrow(() -> new IllegalStateException("sandbox provider instance reference is not prepared"));
    }

    private static Long requirePositive(Long value, String name) {
        if (value == null || value <= 0) {
            throw new IllegalArgumentException(name + " must be positive");
        }
        return value;
    }
}
