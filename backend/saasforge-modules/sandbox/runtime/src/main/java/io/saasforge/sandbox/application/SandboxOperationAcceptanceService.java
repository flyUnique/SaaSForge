package io.saasforge.sandbox.application;

import io.saasforge.sandbox.core.runtime.SandboxError;
import io.saasforge.sandbox.core.runtime.SandboxErrorCategory;
import io.saasforge.sandbox.core.runtime.SandboxInstance;
import io.saasforge.sandbox.core.runtime.SandboxInstanceStatus;
import io.saasforge.sandbox.core.runtime.SandboxLeaseLostException;
import io.saasforge.sandbox.core.runtime.SandboxOperation;
import io.saasforge.sandbox.core.runtime.SandboxOperationNotFoundException;
import io.saasforge.sandbox.core.runtime.SandboxOperationStatus;
import io.saasforge.sandbox.core.runtime.SandboxOperationType;
import io.saasforge.sandbox.core.runtime.SandboxProcess;
import io.saasforge.sandbox.core.runtime.SandboxProcessStatus;
import io.saasforge.sandbox.core.runtime.SandboxProtocolException;
import io.saasforge.sandbox.core.runtime.SandboxProviderEffectPhase;
import io.saasforge.sandbox.core.runtime.SandboxProviderUnavailableException;
import io.saasforge.sandbox.port.SandboxEventRepository;
import io.saasforge.sandbox.port.SandboxEventRepository.SandboxEventRecord;
import io.saasforge.sandbox.port.SandboxInstanceRepository;
import io.saasforge.sandbox.port.SandboxInlineInputOrigin;
import io.saasforge.sandbox.port.SandboxMetrics;
import io.saasforge.usage.port.UsageRecorder;
import io.saasforge.sandbox.port.SandboxOperationResultRecord;
import io.saasforge.sandbox.port.SandboxOperationResultRepository;
import io.saasforge.sandbox.port.SandboxOperationRepository;
import io.saasforge.sandbox.port.SandboxPortLeaseRepository;
import io.saasforge.sandbox.port.SandboxProcessRepository;
import io.saasforge.sandbox.port.SandboxProtectedProviderSession;
import io.saasforge.sandbox.port.SandboxProviderEventAcceptance;
import io.saasforge.sandbox.port.SandboxProviderEventEnvelope;
import io.saasforge.sandbox.port.SandboxProviderEventIngress;
import io.saasforge.sandbox.port.SandboxProviderSessionProtector;
import io.saasforge.sandbox.provider.SandboxProviderOperationResult;
import io.saasforge.sandbox.provider.SandboxProviderResultPayload;
import io.saasforge.sandbox.provider.SandboxProviderSessionMaterial;
import io.saasforge.sandbox.provider.SandboxProviderSessionUpdate;
import io.saasforge.sandbox.provider.SandboxProviderUsage;
import io.saasforge.sandbox.provider.SandboxProviderViews.SandboxFileReadResult;
import io.saasforge.sandbox.provider.SandboxProviderViews.SandboxProviderInstanceView;
import io.saasforge.sandbox.provider.SandboxProviderViews.SandboxProviderProcessView;

import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;

public class SandboxOperationAcceptanceService implements SandboxProviderEventIngress {

    private final SandboxInstanceRepository instances;
    private final SandboxProcessRepository processes;
    private final SandboxOperationRepository operations;
    private final SandboxOperationResultRepository operationResults;
    private final SandboxEventRepository events;
    private final SandboxPortLeaseRepository portLeases;
    private final SandboxProviderSessionProtector sessionProtector;
    private final SandboxOperationResultCodec resultCodec;
    private final Supplier<Long> idSupplier;
    private final Clock clock;
    private final SandboxMetrics metrics;
    private final UsageRecorder usage;

    public SandboxOperationAcceptanceService(
            SandboxInstanceRepository instances,
            SandboxProcessRepository processes,
            SandboxOperationRepository operations,
            SandboxOperationResultRepository operationResults,
            SandboxEventRepository events,
            SandboxPortLeaseRepository portLeases,
            SandboxProviderSessionProtector sessionProtector,
            SandboxOperationResultCodec resultCodec,
            Supplier<Long> idSupplier,
            Clock clock,
            SandboxMetrics metrics,
            UsageRecorder usage
    ) {
        this.instances = Objects.requireNonNull(instances, "instances must not be null");
        this.processes = Objects.requireNonNull(processes, "processes must not be null");
        this.operations = Objects.requireNonNull(operations, "operations must not be null");
        this.operationResults = Objects.requireNonNull(operationResults, "operationResults must not be null");
        this.events = Objects.requireNonNull(events, "events must not be null");
        this.portLeases = Objects.requireNonNull(portLeases, "portLeases must not be null");
        this.sessionProtector = Objects.requireNonNull(sessionProtector, "sessionProtector must not be null");
        this.resultCodec = Objects.requireNonNull(resultCodec, "resultCodec must not be null");
        this.idSupplier = Objects.requireNonNull(idSupplier, "idSupplier must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
        this.metrics = Objects.requireNonNull(metrics, "metrics must not be null");
        this.usage = Objects.requireNonNull(usage, "usage must not be null");
    }

    @Transactional
    public SandboxOperationView accept(SandboxProviderOperationCompletion completion) {
        return accept(completion, false);
    }

    @Transactional
    public SandboxOperationView acceptManagedInlinePrewireDenial(SandboxProviderOperationCompletion completion) {
        return accept(completion, true);
    }

    private SandboxOperationView accept(SandboxProviderOperationCompletion completion, boolean managedInlinePrewireDenial) {
        SandboxProviderOperationCompletion requiredCompletion =
                Objects.requireNonNull(completion, "completion must not be null");
        SandboxInstance instance = instances.findByIdForUpdate(requiredCompletion.scope(), requiredCompletion.sandboxId())
                .orElseThrow(() -> new SandboxOperationNotFoundException(requiredCompletion.sandboxId()));
        validateInstance(requiredCompletion, instance);
        SandboxOperation operation = operations.findByIdForUpdate(requiredCompletion.scope(), requiredCompletion.operationId())
                .orElseThrow(() -> new SandboxOperationNotFoundException(requiredCompletion.operationId()));
        validateOperation(requiredCompletion, operation);
        if (isTerminal(operation.status())) {
            closeUnusedSessionUpdate(requiredCompletion.result());
            return SandboxQueryService.toView(operation);
        }
        if (managedInlinePrewireDenial) {
            if (operation.operationType() != SandboxOperationType.FILE_WRITE || !SandboxInlineInputOrigin.isManaged(operation.origin())
                    || !(requiredCompletion.result() instanceof SandboxProviderOperationResult.Rejected)) {
                throw new SandboxProtocolException("managed inline write rejection requires the original operation");
            }
            if (operation.providerEffect().phase() != SandboxProviderEffectPhase.NOT_STARTED) {
                // A concurrent worker already owns the provider effect. Leave its result to that worker.
                return SandboxQueryService.toView(operation);
            }
        }
        Instant acceptedAt = requiredCompletion.receivedAt();
        long expectedInstanceVersion = instance.versionNo();
        long expectedInstanceFence = instance.fencingToken();
        long previousSessionVersion = instance.providerSessionVersion();
        String previousSessionDigest = instance.providerSessionDigest().orElse(null);
        InstanceMutation instanceMutation = applyProviderResultToInstance(requiredCompletion, instance, acceptedAt);
        applyProviderResultToProcess(requiredCompletion, acceptedAt);
        SandboxOperationResultRecord resultRecord = completedResultRecord(requiredCompletion.result(), operation, acceptedAt);
        boolean operationChanged = applyProviderResultToOperation(requiredCompletion.result(), operation, acceptedAt);
        if (instanceMutation.changed()) {
            boolean instanceUpdated = instanceMutation.sessionChanged()
                    ? instances.updateProviderSessionIfMatches(
                            instance,
                            expectedInstanceVersion,
                            expectedInstanceFence,
                            previousSessionVersion,
                            previousSessionDigest
                    )
                    : instances.updateIfVersionMatches(instance, expectedInstanceVersion);
            if (!instanceUpdated) {
                throw new SandboxLeaseLostException("sandbox instance acceptance lost the persistence race");
            }
            if (instanceMutation.sessionChanged()) {
                portLeases.revokeActiveBySessionVersion(
                        instance.scope(),
                        instance.id(),
                        previousSessionVersion,
                        acceptedAt
                );
            }
        }
        if (operationChanged && !operations.updateIfVersionMatches(operation, operation.versionNo())) {
            throw new SandboxLeaseLostException("sandbox operation acceptance lost the persistence race");
        }
        if (operationChanged && resultRecord != null) {
            operationResults.insertIfAbsent(resultRecord);
        }
        if (operationChanged) {
            recordOutcome(requiredCompletion, instance, operation, acceptedAt);
        }
        return SandboxQueryService.toView(operation);
    }

    private void recordOutcome(SandboxProviderOperationCompletion completion, SandboxInstance instance,
            SandboxOperation operation, Instant acceptedAt) {
        Duration elapsed = Duration.between(operation.createdAt(), acceptedAt);
        if (completion.result() instanceof SandboxProviderOperationResult.Completed completed) {
            if (completed.result() instanceof SandboxProviderUsage providerUsage) {
                if (!providerUsage.counters().isEmpty()) {
                    usage.append(SandboxUsageRecording.record(nextId(), operation, "PROVIDER_MEASUREMENT",
                            providerUsage.counters(), providerUsage.dimensions(), acceptedAt));
                }
            } else {
                Map<String, Long> measured = new LinkedHashMap<>();
                if (!elapsed.isNegative()) {
                    measured.put("elapsedMillis", elapsed.toMillis());
                }
                if (completed.result() instanceof SandboxFileReadResult read) {
                    measured.put("fileReadBytes", (long) read.bytes().length);
                }
                if (!measured.isEmpty()) {
                    usage.append(SandboxUsageRecording.record(nextId(), operation, "OPERATION_MEASUREMENT", measured,
                            Map.of("source", "runtime"), acceptedAt));
                }
            }
        }
        // Metrics must not count rolled-back state; the locked terminal operation also suppresses duplicate outcomes.
        Runnable publish = () -> {
            try {
                metrics.recordOperation(instance.providerCode(), operation.operationType(), operation.status().name(),
                        operation.error() == null ? null : operation.error().category().name(), elapsed);
                var counts = instances.countPlatformInstances(instance.providerCode());
                for (SandboxInstanceStatus status : SandboxInstanceStatus.values()) {
                    if (status != SandboxInstanceStatus.TERMINATED && status != SandboxInstanceStatus.EXPIRED
                            && status != SandboxInstanceStatus.FAILED) {
                        metrics.recordActiveInstances(instance.providerCode(), status,
                                counts.getOrDefault(status, 0L));
                    }
                }
            } catch (RuntimeException exception) {
                org.slf4j.LoggerFactory.getLogger(SandboxOperationAcceptanceService.class)
                        .warn("Sandbox telemetry publication failed errorType={}", exception.getClass().getSimpleName());
            }
        };
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(
                    new TransactionSynchronization() {
                        @Override
                        public void afterCommit() { publish.run(); }
                    });
        } else {
            publish.run();
        }
    }

    private static void closeUnusedSessionUpdate(SandboxProviderOperationResult result) {
        SandboxProviderSessionUpdate update = result instanceof SandboxProviderOperationResult.Completed completed
                ? completed.sessionUpdate()
                : result instanceof SandboxProviderOperationResult.Accepted accepted ? accepted.sessionUpdate() : null;
        if (update instanceof SandboxProviderSessionUpdate.Replace replace) {
            replace.close();
        } else if (update instanceof SandboxProviderSessionUpdate.Clear clear) {
            clear.close();
        }
    }

    @Override
    @Transactional
    public SandboxProviderEventAcceptance accept(SandboxProviderEventEnvelope event) {
        SandboxProviderEventEnvelope requiredEvent = Objects.requireNonNull(event, "event must not be null");
        return events.findBySequence(requiredEvent.scope(), requiredEvent.sandboxId(), requiredEvent.sequence())
                .map(existing -> acceptExistingEvent(requiredEvent, existing))
                .orElseGet(() -> acceptNewEvent(requiredEvent));
    }

    private SandboxProviderEventAcceptance acceptNewEvent(SandboxProviderEventEnvelope event) {
        SandboxInstance instance = instances.findByIdForUpdate(event.scope(), event.sandboxId())
                .orElseThrow(() -> new SandboxOperationNotFoundException(event.sandboxId()));
        if (!instance.providerCode().equals(event.providerCode())
                || !Objects.equals(instance.providerBindingDigest(), event.providerBindingDigest())) {
            throw new SandboxProtocolException("provider event does not match sandbox provider binding");
        }
        if (instance.fencingToken() != event.fencingToken()) {
            throw new SandboxLeaseLostException("provider event has a stale sandbox fence");
        }
        SandboxOperation operation = operations.findByIdForUpdate(event.scope(), event.operationId())
                .orElseThrow(() -> new SandboxOperationNotFoundException(event.operationId()));
        if (!operation.sandboxId().equals(event.sandboxId())
                || operation.operationType() != event.operationType()
                || !operation.canonicalRequestDigest().equals(event.canonicalRequestDigest())) {
            throw new SandboxProtocolException("provider event does not match sandbox operation");
        }
        events.insert(new SandboxEventRecord(
                nextId(),
                event.scope(),
                event.sandboxId(),
                event.sequence(),
                event.providerEventId(),
                event.canonicalEventDigest(),
                event.operationId(),
                event.operationType(),
                event.providerBindingDigest(),
                event.capabilityNonceDigest(),
                event.fencingToken(),
                "{}",
                event.receivedAt()
        ));
        return SandboxProviderEventAcceptance.acceptedNew();
    }

    private SandboxProviderEventAcceptance acceptExistingEvent(
            SandboxProviderEventEnvelope incoming,
            SandboxEventRecord existing
    ) {
        if (existing.providerEventId().equals(incoming.providerEventId())
                && existing.canonicalEventDigest().equals(incoming.canonicalEventDigest())) {
            return SandboxProviderEventAcceptance.acceptedDuplicate();
        }
        return SandboxProviderEventAcceptance.rejected(new SandboxError(
                "SANDBOX_EVENT_SEQUENCE_CONFLICT",
                SandboxErrorCategory.PERMANENT,
                "sandbox provider event sequence is already occupied",
                false
        ));
    }

    private InstanceMutation applyProviderResultToInstance(
            SandboxProviderOperationCompletion completion,
            SandboxInstance instance,
        Instant acceptedAt
    ) {
        if (completion.result() instanceof SandboxProviderOperationResult.Completed completed) {
            validatePhysicalExpirySessionInvariant(instance, completed);
            boolean referenceChanged = applyCompletedPayload(completion, instance, completed.result(), acceptedAt);
            boolean sessionChanged = applySessionUpdate(instance, completed.sessionUpdate(), acceptedAt);
            return new InstanceMutation(referenceChanged || sessionChanged, sessionChanged);
        }
        if (completion.result() instanceof SandboxProviderOperationResult.Accepted accepted) {
            boolean sessionChanged = applySessionUpdate(instance, accepted.sessionUpdate(), acceptedAt);
            return new InstanceMutation(sessionChanged, sessionChanged);
        }
        if (completion.result() instanceof SandboxProviderOperationResult.Rejected) {
            return new InstanceMutation(instance.rejectLifecycleOperation(
                    completion.operationType(), acceptedAt, instance.fencingToken()), false);
        }
        return InstanceMutation.unchanged();
    }

    private void validatePhysicalExpirySessionInvariant(
            SandboxInstance instance,
            SandboxProviderOperationResult.Completed completed
    ) {
        if (!(completed.result() instanceof SandboxProviderInstanceView providerView)
                || providerView.physicalExpiresAt().isEmpty()) {
            return;
        }
        boolean retainsExistingSession = instance.hasProtectedProviderSession()
                && !(completed.sessionUpdate() instanceof SandboxProviderSessionUpdate.Clear);
        boolean replacesSession = completed.sessionUpdate() instanceof SandboxProviderSessionUpdate.Replace;
        if (!retainsExistingSession && !replacesSession) {
            throw new SandboxProtocolException("provider physical expiry requires protected session material");
        }
    }

    private boolean applyCompletedPayload(
            SandboxProviderOperationCompletion completion,
            SandboxInstance instance,
            SandboxProviderResultPayload payload,
            Instant acceptedAt
    ) {
        if (completion.operationType() == SandboxOperationType.SANDBOX_KILL
                && payload instanceof SandboxProviderResultPayload.Empty) {
            return applyLifecycleStatus(completion.operationType(), instance, SandboxInstanceStatus.TERMINATED, acceptedAt);
        }
        if (!(payload instanceof SandboxProviderInstanceView providerView)) {
            return false;
        }
        if (!providerView.logicalSandboxId().equals(instance.id())) {
            throw new SandboxProviderUnavailableException(instance.providerCode());
        }
        boolean changed = false;
        boolean replacement = completion.replacesProviderInstance()
                || completion.operationType() == SandboxOperationType.SANDBOX_CREATE
                || completion.operationType() == SandboxOperationType.SNAPSHOT_RESTORE;
        if (replacement) {
            String nextReference = providerView.reference().value();
            if (!instance.acceptsProviderReference(nextReference)) {
                instance.acceptProviderInstanceReference(nextReference, instance.fencingToken(), acceptedAt);
                changed = true;
            }
        } else if (!instance.acceptsProviderReference(providerView.reference().value())) {
            throw new SandboxProtocolException("provider completion has a different provider instance reference");
        }
        if (completion.operationType() == SandboxOperationType.SANDBOX_RENEW && providerView.expiresAt().isPresent()) {
            changed |= instance.extendExpiresAt(providerView.expiresAt().orElseThrow(), instance.fencingToken(), acceptedAt);
        }
        if (providerView.physicalExpiresAt().isPresent()) {
            changed |= instance.recordProviderSessionExpiresAt(
                    providerView.physicalExpiresAt().orElseThrow(),
                    instance.fencingToken(),
                    acceptedAt);
        }
        changed |= applyLifecycleStatus(completion.operationType(), instance, providerView.status(), acceptedAt);
        return changed;
    }

    private boolean applyLifecycleStatus(
            SandboxOperationType operationType,
            SandboxInstance instance,
            SandboxInstanceStatus providerStatus,
            Instant acceptedAt
    ) {
        SandboxInstanceStatus target = lifecycleTarget(operationType, providerStatus);
        if (target == null || instance.status() == target) {
            return false;
        }
        if (operationType == SandboxOperationType.SANDBOX_RENEW
                && providerStatus != SandboxInstanceStatus.RUNNING
                && providerStatus != SandboxInstanceStatus.PAUSED) {
            throw new SandboxProtocolException("renew completion returned an invalid sandbox status");
        }
        if (operationType == SandboxOperationType.SANDBOX_RENEW
                && instance.status() == SandboxInstanceStatus.ROTATING) {
            SandboxInstanceStatus returnStatus = instance.rotationReturnStatus().orElseThrow(
                    () -> new SandboxProtocolException("renew rotation return status is missing"));
            if (providerStatus != returnStatus) {
                throw new SandboxProtocolException("renew completion changed sandbox runtime status");
            }
            instance.completeSessionRotation(acceptedAt, instance.fencingToken());
            return true;
        }
        return transitionToReachableStatus(instance, target, acceptedAt);
    }

    private SandboxInstanceStatus lifecycleTarget(
            SandboxOperationType operationType,
            SandboxInstanceStatus providerStatus
    ) {
        return switch (operationType) {
            case SANDBOX_CREATE -> requireProviderStatus(
                    providerStatus,
                    SandboxInstanceStatus.RUNNING,
                    "create completion returned an invalid sandbox status");
            case SANDBOX_PAUSE -> requireProviderStatus(
                    providerStatus,
                    SandboxInstanceStatus.PAUSED,
                    "pause completion returned an invalid sandbox status");
            case SANDBOX_RESUME -> requireProviderStatus(
                    providerStatus,
                    SandboxInstanceStatus.RUNNING,
                    "resume completion returned an invalid sandbox status");
            case SANDBOX_KILL -> requireProviderStatus(
                    providerStatus,
                    SandboxInstanceStatus.TERMINATED,
                    "kill completion returned an invalid sandbox status");
            case SANDBOX_RENEW -> providerStatus;
            default -> null;
        };
    }

    private boolean transitionToReachableStatus(
            SandboxInstance instance,
            SandboxInstanceStatus target,
            Instant acceptedAt
    ) {
        SandboxInstanceStatus current = instance.status();
        if (current == target) {
            return false;
        }
        if (current == SandboxInstanceStatus.REQUESTED && target == SandboxInstanceStatus.RUNNING) {
            instance.transitionTo(SandboxInstanceStatus.PROVISIONING, acceptedAt, instance.fencingToken());
            instance.transitionTo(SandboxInstanceStatus.RUNNING, acceptedAt, instance.fencingToken());
            return true;
        }
        if (current == SandboxInstanceStatus.RUNNING && target == SandboxInstanceStatus.PAUSED) {
            instance.transitionTo(SandboxInstanceStatus.PAUSING, acceptedAt, instance.fencingToken());
            instance.transitionTo(SandboxInstanceStatus.PAUSED, acceptedAt, instance.fencingToken());
            return true;
        }
        if (current == SandboxInstanceStatus.PAUSED && target == SandboxInstanceStatus.RUNNING) {
            instance.transitionTo(SandboxInstanceStatus.RESUMING, acceptedAt, instance.fencingToken());
            instance.transitionTo(SandboxInstanceStatus.RUNNING, acceptedAt, instance.fencingToken());
            return true;
        }
        if (target == SandboxInstanceStatus.TERMINATED
                && current != SandboxInstanceStatus.TERMINATING) {
            instance.transitionTo(SandboxInstanceStatus.TERMINATING, acceptedAt, instance.fencingToken());
            instance.transitionTo(SandboxInstanceStatus.TERMINATED, acceptedAt, instance.fencingToken());
            return true;
        }
        instance.transitionTo(target, acceptedAt, instance.fencingToken());
        return true;
    }

    private static SandboxInstanceStatus requireProviderStatus(
            SandboxInstanceStatus actual,
            SandboxInstanceStatus expected,
            String message
    ) {
        if (actual != expected) {
            throw new SandboxProtocolException(message);
        }
        return expected;
    }

    private void applyProviderResultToProcess(
            SandboxProviderOperationCompletion completion,
            Instant acceptedAt
    ) {
        if (!(completion.result() instanceof SandboxProviderOperationResult.Completed completed)
                || !(completed.result() instanceof SandboxProviderProcessView providerView)) {
            return;
        }
        SandboxProcess process = processes.findByIdForUpdate(completion.scope(), providerView.processId())
                .orElseThrow(() -> new SandboxOperationNotFoundException(providerView.processId()));
        if (!process.sandboxId().equals(completion.sandboxId())) {
            throw new SandboxProtocolException("provider completion has a different process sandbox id");
        }
        SandboxProcessStatus status = parseProcessStatus(providerView.status());
        long expectedVersion = process.versionNo();
        boolean changed = process.acceptProviderState(
                providerView.providerProcessId(),
                status,
                providerView.exitCode(),
                acceptedAt
        );
        if (changed && !processes.updateIfVersionMatches(process, expectedVersion)) {
            throw new SandboxLeaseLostException("sandbox process acceptance lost the persistence race");
        }
    }

    private boolean applySessionUpdate(
            SandboxInstance instance,
            SandboxProviderSessionUpdate sessionUpdate,
            Instant acceptedAt
    ) {
        SandboxProviderSessionUpdate update = Objects.requireNonNull(sessionUpdate, "sessionUpdate must not be null");
        if (update instanceof SandboxProviderSessionUpdate.Unchanged) {
            return false;
        }
        if (update instanceof SandboxProviderSessionUpdate.Clear clear) {
            try (clear) {
                if (!instance.hasProtectedProviderSession()) {
                    return false;
                }
                instance.clearProtectedProviderSession(instance.fencingToken(), acceptedAt);
                return true;
            }
        }
        if (update instanceof SandboxProviderSessionUpdate.Replace replace) {
            try (replace) {
                SandboxProviderSessionMaterial material = replace.material();
                if (instance.providerSessionDigest().filter(material.digest()::equals).isPresent()) {
                    return false;
                }
                SandboxProtectedProviderSession protectedSession = sessionProtector.protect(
                        instance.scope(),
                        instance.id(),
                        instance.providerBindingDigest(),
                        instance.fencingToken(),
                        material
                );
                instance.replaceProtectedProviderSession(
                        protectedSession.materialFormat(),
                        protectedSession.payload(),
                        protectedSession.sessionDigest(),
                        instance.fencingToken(),
                        acceptedAt
                );
                return true;
            }
        }
        return false;
    }

    private record InstanceMutation(boolean changed, boolean sessionChanged) {

        private static InstanceMutation unchanged() {
            return new InstanceMutation(false, false);
        }
    }

    private boolean applyProviderResultToOperation(
            SandboxProviderOperationResult result,
            SandboxOperation operation,
            Instant acceptedAt
    ) {
        if (isTerminal(operation.status())) {
            return false;
        }
        if (result instanceof SandboxProviderOperationResult.Completed) {
            markInFlightIfPending(operation, acceptedAt);
            operation.complete(acceptedAt, operation.fencingToken());
            return true;
        }
        if (result instanceof SandboxProviderOperationResult.Accepted) {
            markInFlightIfPending(operation, acceptedAt);
            if (operation.status() == SandboxOperationStatus.IN_FLIGHT) {
                operation.accept(acceptedAt, operation.fencingToken());
                return true;
            }
            return false;
        }
        if (result instanceof SandboxProviderOperationResult.Rejected rejected) {
            operation.fail(acceptedAt, operation.fencingToken(), rejected.error());
            return true;
        }
        if (result instanceof SandboxProviderOperationResult.AcceptanceUnknown unknown) {
            markInFlightIfPending(operation, acceptedAt);
            operation.markUnknown(acceptedAt, operation.fencingToken(), unknown.error());
            return true;
        }
        return false;
    }

    private SandboxOperationResultRecord completedResultRecord(
            SandboxProviderOperationResult result,
            SandboxOperation operation,
            Instant acceptedAt
    ) {
        if (result instanceof SandboxProviderOperationResult.Completed completed && !isTerminal(operation.status())) {
            return resultCodec.record(operation, completed.result(), acceptedAt);
        }
        return null;
    }

    private static void markInFlightIfPending(SandboxOperation operation, Instant acceptedAt) {
        if (operation.status() == SandboxOperationStatus.PENDING) {
            operation.markInFlight(acceptedAt, operation.fencingToken());
        }
    }

    private static boolean isTerminal(SandboxOperationStatus status) {
        return status == SandboxOperationStatus.SUCCEEDED
                || status == SandboxOperationStatus.FAILED
                || status == SandboxOperationStatus.CANCELLED
                || status == SandboxOperationStatus.UNKNOWN;
    }

    private static SandboxProcessStatus parseProcessStatus(String status) {
        try {
            return SandboxProcessStatus.valueOf(status);
        } catch (IllegalArgumentException exception) {
            throw new SandboxProtocolException("provider completion has an unknown process status");
        }
    }

    private static void validateInstance(
            SandboxProviderOperationCompletion completion,
            SandboxInstance instance
    ) {
        if (!instance.scope().equals(completion.scope())) {
            throw new SandboxProtocolException("provider completion has a different sandbox scope");
        }
        if (!instance.providerCode().equals(completion.providerCode())) {
            throw new SandboxProtocolException("provider completion has a different provider");
        }
        if (!Objects.equals(instance.providerBindingDigest(), completion.providerBindingDigest())) {
            throw new SandboxProtocolException("provider completion has a different binding digest");
        }
        if (instance.fencingToken() != completion.fencingToken()) {
            throw new SandboxLeaseLostException("provider completion has a stale sandbox fence");
        }
    }

    private static void validateOperation(
            SandboxProviderOperationCompletion completion,
            SandboxOperation operation
    ) {
        if (!operation.sandboxId().equals(completion.sandboxId())) {
            throw new SandboxProtocolException("provider completion has a different sandbox id");
        }
        if (operation.operationType() != completion.operationType()) {
            throw new SandboxProtocolException("provider completion has a different operation type");
        }
        if (!operation.canonicalRequestDigest().equals(completion.canonicalRequestDigest())) {
            throw new SandboxProtocolException("provider completion has a different request digest");
        }
    }

    private Long nextId() {
        Long id = idSupplier.get();
        if (id == null || id <= 0) {
            throw new IllegalStateException("sandbox id supplier returned an invalid id");
        }
        return id;
    }
}
