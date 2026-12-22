package io.saasforge.esign.application;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobService;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.asynctask.core.SubmitAsyncJobCommand;
import io.saasforge.esign.adapter.messaging.EsignArchiveSignedFileJobHandler;
import io.saasforge.esign.adapter.messaging.EsignPrepareFlowJobHandler;
import io.saasforge.esign.application.command.HandleEsignCallbackCommand;
import io.saasforge.esign.domain.EsignCallbackEventType;
import io.saasforge.esign.domain.EsignCallbackProcessedResult;
import io.saasforge.esign.domain.EsignCallbackRecord;
import io.saasforge.esign.domain.EsignFlow;
import io.saasforge.esign.domain.EsignFlowCancelled;
import io.saasforge.esign.domain.EsignFlowCompleted;
import io.saasforge.esign.domain.EsignFlowExpired;
import io.saasforge.esign.domain.EsignFlowRejected;
import io.saasforge.esign.domain.EsignFlowStatus;
import io.saasforge.esign.domain.EsignProvider;
import io.saasforge.esign.domain.EsignSignMode;
import io.saasforge.esign.domain.EsignSigner;
import io.saasforge.esign.domain.EsignSignerSigned;
import io.saasforge.esign.domain.EsignSignerStatus;
import io.saasforge.esign.port.EsignCallbackRecordRepository;
import io.saasforge.esign.port.EsignFlowRepository;
import io.saasforge.esign.port.EsignProviderCallback;
import io.saasforge.esign.port.EsignProviderCallbackRequest;
import io.saasforge.esign.port.EsignProviderPort;
import io.saasforge.esign.port.EsignSignerRepository;
import io.saasforge.event.model.DomainEvent;
import io.saasforge.event.model.EventContext;
import io.saasforge.event.model.StandardEventContext;
import io.saasforge.event.publisher.EventPublisher;
import io.saasforge.security.AppContextResolver;
import io.saasforge.security.TenantIds;
import io.saasforge.security.TraceContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Supplier;
import java.util.stream.Collectors;

public class EsignCallbackApplicationService {

    private static final Logger log = LoggerFactory.getLogger(EsignCallbackApplicationService.class);
    private static final String ESIGN_FLOW_BIZ_TYPE = "esign_flow";
    private static final int ARCHIVE_JOB_MAX_ATTEMPTS = 10;
    private static final int SIGNER_AGGREGATION_MAX_ATTEMPTS = 2;

    private final EsignFlowRepository flowRepository;
    private final EsignSignerRepository signerRepository;
    private final EsignCallbackRecordRepository callbackRecordRepository;
    private final AsyncJobService asyncJobService;
    private final Map<EsignProvider, EsignProviderPort> providerPorts;
    private final EventPublisher eventPublisher;
    private final AppContextResolver appContextResolver;
    private final Supplier<Long> callbackRecordIdSupplier;
    private final Clock clock;

    public EsignCallbackApplicationService(
            EsignFlowRepository flowRepository,
            EsignSignerRepository signerRepository,
            EsignCallbackRecordRepository callbackRecordRepository,
            AsyncJobService asyncJobService,
            List<EsignProviderPort> providerPorts,
            EventPublisher eventPublisher,
            AppContextResolver appContextResolver,
            Supplier<Long> callbackRecordIdSupplier,
            Clock clock
    ) {
        this.flowRepository = Objects.requireNonNull(flowRepository, "flowRepository must not be null");
        this.signerRepository = Objects.requireNonNull(signerRepository, "signerRepository must not be null");
        this.callbackRecordRepository = Objects.requireNonNull(callbackRecordRepository,
                "callbackRecordRepository must not be null");
        this.asyncJobService = Objects.requireNonNull(asyncJobService, "asyncJobService must not be null");
        this.providerPorts = providerPortsByProvider(providerPorts);
        this.eventPublisher = Objects.requireNonNull(eventPublisher, "eventPublisher must not be null");
        this.appContextResolver = Objects.requireNonNull(appContextResolver, "appContextResolver must not be null");
        this.callbackRecordIdSupplier = Objects.requireNonNull(callbackRecordIdSupplier,
                "callbackRecordIdSupplier must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    @Transactional
    public EsignCallbackHandleResult handle(HandleEsignCallbackCommand command) {
        Objects.requireNonNull(command, "command must not be null");
        EsignProviderPort providerPort = providerPorts.get(command.provider());
        if (providerPort == null) {
            throw EsignException.providerUnavailable();
        }

        EsignProviderCallback callback;
        try {
            callback = providerPort.verifyAndParseCallback(new EsignProviderCallbackRequest(
                    command.headers(), command.queryParameters(), command.rawBody()));
        } catch (RuntimeException exception) {
            log.warn(
                    "esignCallbackVerifyFailed provider={} errorType={}",
                    command.provider(),
                    exception.getClass().getSimpleName()
            );
            throw exception;
        }
        EsignCallbackRecord existing = callbackRecordRepository
                .findByProviderEventId(command.provider(), callback.providerEventId())
                .orElse(null);
        if (existing != null) {
            EsignCallbackHandleResult result = new EsignCallbackHandleResult(
                    true,
                    EsignCallbackProcessedResult.DUPLICATE,
                    existing.flowId(),
                    null
            );
            logCallbackResult(command.provider(), callback, result);
            return result;
        }

        EsignFlow flow = flowRepository
                .findByProviderFlowId(command.provider(), callback.providerFlowId())
                .orElse(null);
        if (flow == null) {
            EsignCallbackHandleResult result = recordMissingFlowCallback(command.provider(), callback);
            logCallbackResult(command.provider(), callback, result);
            return result;
        }
        if (callback.eventType() == EsignCallbackEventType.IGNORED) {
            boolean inserted = callbackRecordRepository.insertIfAbsent(callbackRecord(
                    flow.tenantId(),
                    command.provider(),
                    callback,
                    flow.id(),
                    EsignCallbackProcessedResult.IGNORED,
                    null
            ));
            EsignCallbackHandleResult result = new EsignCallbackHandleResult(!inserted, inserted
                    ? EsignCallbackProcessedResult.IGNORED
                    : EsignCallbackProcessedResult.DUPLICATE, flow.id(), null);
            logCallbackResult(command.provider(), callback, result);
            return result;
        }

        EsignCallbackHandleResult result;
        if (isSignerCallback(callback)) {
            result = handleSignerCallback(flow, command.provider(), callback);
        } else {
            result = switch (callback.eventType()) {
                case FLOW_COMPLETED -> handleCompletedCallback(flow, command.provider(), callback);
                case FLOW_REJECTED -> handleRejectedCallback(flow, command.provider(), callback);
                case FLOW_EXPIRED -> handleExpiredCallback(flow, command.provider(), callback);
                case FLOW_CANCELLED -> handleCancelledCallback(flow, command.provider(), callback);
                case IGNORED -> throw new IllegalStateException("ignored callback should have been handled");
            };
        }
        logCallbackResult(command.provider(), callback, result);
        return result;
    }

    private static void logCallbackResult(
            EsignProvider provider,
            EsignProviderCallback callback,
            EsignCallbackHandleResult result
    ) {
        if (result.processedResult() == EsignCallbackProcessedResult.FAILED) {
            log.warn(
                    "esignCallbackProcessed provider={} providerEventId={} eventType={} providerFlowId={} flowId={} duplicate={} result={} archiveJobId={}",
                    provider,
                    callback.providerEventId(),
                    callback.eventType(),
                    callback.providerFlowId(),
                    result.flowId(),
                    result.duplicate(),
                    result.processedResult(),
                    result.archiveJobId()
            );
            return;
        }
        log.info(
                "esignCallbackProcessed provider={} providerEventId={} eventType={} providerFlowId={} flowId={} duplicate={} result={} archiveJobId={}",
                provider,
                callback.providerEventId(),
                callback.eventType(),
                callback.providerFlowId(),
                result.flowId(),
                result.duplicate(),
                result.processedResult(),
                result.archiveJobId()
        );
    }

    private EsignCallbackHandleResult handleSignerCallback(
            EsignFlow flow,
            EsignProvider provider,
            EsignProviderCallback callback
    ) {
        if (!isReadyForTerminalCallback(flow)) {
            if (flow.status() == EsignFlowStatus.REJECTED && callback.signerStatus() == EsignSignerStatus.REJECTED) {
                return handleRejectedSignerAfterFlowRejected(flow, provider, callback);
            }
            return recordInvalidStateCallback(flow, provider, callback);
        }
        List<EsignSigner> signers = signerRepository.findByFlowId(flow.tenantId(), flow.id());
        EsignSigner signer = findSigner(signers, callback);
        if (signer == null) {
            return recordSignerNotFoundCallback(flow, provider, callback);
        }

        EsignSigner updatedSigner;
        try {
            updatedSigner = updateSigner(signer, callback);
        } catch (IllegalStateException ex) {
            return recordInvalidStateCallback(flow, provider, callback);
        }
        if (updatedSigner != signer) {
            boolean saved = saveSignerOrConfirmConcurrentUpdate(flow, callback, updatedSigner);
            if (saved && updatedSigner.status() == EsignSignerStatus.SIGNED) {
                publish(EsignSignerSigned.from(flow, updatedSigner), flow, provider, callback);
            }
        }
        return aggregateSignerCallbackWithRetry(flow, provider, callback);
    }

    private EsignCallbackHandleResult handleRejectedSignerAfterFlowRejected(
            EsignFlow flow,
            EsignProvider provider,
            EsignProviderCallback callback
    ) {
        List<EsignSigner> signers = signerRepository.findByFlowId(flow.tenantId(), flow.id());
        EsignSigner signer = findSigner(signers, callback);
        if (signer == null) {
            return recordSignerNotFoundCallback(flow, provider, callback);
        }
        EsignSigner updatedSigner = updateSigner(signer, callback);
        if (updatedSigner != signer) {
            saveSignerOrConfirmConcurrentUpdate(flow, callback, updatedSigner);
        }
        boolean inserted = insertSucceededCallback(flow, provider, callback);
        if (!inserted) {
            return new EsignCallbackHandleResult(true, EsignCallbackProcessedResult.DUPLICATE, flow.id(), null);
        }
        publish(
                EsignFlowRejected.from(flow, updatedSigner.signerKey(), updatedSigner.rejectReason()),
                flow,
                provider,
                callback
        );
        return new EsignCallbackHandleResult(false, EsignCallbackProcessedResult.SUCCEEDED, flow.id(), null);
    }

    private boolean saveSignerOrConfirmConcurrentUpdate(
            EsignFlow flow,
            EsignProviderCallback callback,
            EsignSigner updatedSigner
    ) {
        try {
            signerRepository.saveAll(List.of(updatedSigner));
            return true;
        } catch (IllegalStateException ex) {
            if (!isConcurrentSignerModification(ex)) {
                throw ex;
            }
            EsignSigner latest = findSigner(signerRepository.findByFlowId(flow.tenantId(), flow.id()), callback);
            if (latest != null && latest.status() == updatedSigner.status()) {
                return false;
            }
            throw ex;
        }
    }

    private EsignSigner updateSigner(EsignSigner signer, EsignProviderCallback callback) {
        return switch (callback.signerStatus()) {
            case SIGNED -> signer.status() == EsignSignerStatus.SIGNED
                    ? signer
                    : signer.markSigned(callback.payloadSnapshot(), callback.occurredAt(), clock.instant());
            case REJECTED -> signer.status() == EsignSignerStatus.REJECTED
                    ? signer
                    : signer.markRejected(
                            callback.payloadSnapshot(),
                            callback.occurredAt(),
                            rejectReason(callback.payloadSnapshot()),
                            clock.instant()
                    );
            default -> throw new IllegalArgumentException("unsupported signer callback status: " + callback.signerStatus());
        };
    }

    private EsignCallbackHandleResult aggregateSignerCallback(
            EsignFlow flow,
            EsignProvider provider,
            EsignProviderCallback callback,
            List<EsignSigner> signers
    ) {
        List<EsignSigner> requiredSigners = signers.stream().filter(EsignSigner::required).toList();
        Optional<EsignSigner> rejectedSigner = requiredSigners.stream()
                .filter(signer -> signer.status() == EsignSignerStatus.REJECTED)
                .findFirst();
        if (rejectedSigner.isPresent()) {
            EsignSigner signer = rejectedSigner.get();
            return handleRejectedCallback(flow, provider, callback, true, signer.signerKey(), signer.rejectReason());
        }
        if (!requiredSigners.isEmpty()
                && requiredSigners.stream().allMatch(signer -> signer.status() == EsignSignerStatus.SIGNED)) {
            return handleCompletedCallback(flow, provider, callback, true);
        }
        if (requiredSigners.stream().anyMatch(signer -> signer.status() == EsignSignerStatus.SIGNED)) {
            EsignCallbackHandleResult result = handleSigningCallback(flow, provider, callback, true);
            if (!result.duplicate() && result.processedResult() == EsignCallbackProcessedResult.SUCCEEDED) {
                submitNextSequentialOrderIfReady(flow, signers);
            }
            return result;
        }
        return recordSucceededCallback(flow, provider, callback, null);
    }

    private EsignCallbackHandleResult aggregateSignerCallbackWithRetry(
            EsignFlow flow,
            EsignProvider provider,
            EsignProviderCallback callback
    ) {
        IllegalStateException lastConflict = null;
        for (int attempt = 0; attempt < SIGNER_AGGREGATION_MAX_ATTEMPTS; attempt++) {
            EsignFlow currentFlow = flowRepository.findById(flow.tenantId(), flow.id())
                    .orElseThrow(() -> new IllegalStateException("esign flow disappeared during signer aggregation"));
            List<EsignSigner> currentSigners = signerRepository.findByFlowId(currentFlow.tenantId(), currentFlow.id());
            try {
                return aggregateSignerCallback(currentFlow, provider, callback, currentSigners);
            } catch (IllegalStateException ex) {
                if (!isConcurrentFlowModification(ex)) {
                    throw ex;
                }
                lastConflict = ex;
            }
        }
        throw Objects.requireNonNull(lastConflict, "signer aggregation conflict must be present");
    }

    private EsignCallbackHandleResult handleSigningCallback(
            EsignFlow flow,
            EsignProvider provider,
            EsignProviderCallback callback,
            boolean retryOnConcurrentFlowModification
    ) {
        if (flow.status() == EsignFlowStatus.SIGNING) {
            return recordSucceededCallback(flow, provider, callback, null);
        }
        if (flow.status() != EsignFlowStatus.SIGN_URL_READY) {
            return recordInvalidStateCallback(flow, provider, callback);
        }
        EsignFlow signing;
        try {
            signing = flowRepository.save(flow.markSigning(clock.instant()));
        } catch (IllegalStateException ex) {
            if (retryOnConcurrentFlowModification && isConcurrentFlowModification(ex)) {
                throw ex;
            }
            return duplicateAfterConcurrentFlowModification(provider, callback, ex);
        }
        return recordSucceededCallback(signing, provider, callback, null);
    }

    private EsignCallbackHandleResult handleCompletedCallback(
            EsignFlow flow,
            EsignProvider provider,
            EsignProviderCallback callback
    ) {
        return handleCompletedCallback(flow, provider, callback, false);
    }

    private EsignCallbackHandleResult handleCompletedCallback(
            EsignFlow flow,
            EsignProvider provider,
            EsignProviderCallback callback,
            boolean retryOnConcurrentFlowModification
    ) {
        if (flow.status() == EsignFlowStatus.COMPLETED_PENDING_ARCHIVE || flow.status() == EsignFlowStatus.COMPLETED) {
            return recordSucceededCallback(flow, provider, callback, null);
        }
        if (!isReadyForTerminalCallback(flow)) {
            return recordInvalidStateCallback(flow, provider, callback);
        }
        Instant now = clock.instant();
        EsignFlow pendingArchive;
        try {
            pendingArchive = flowRepository.save(flow.markCompletedPendingArchive(
                    callback.payloadSnapshot(), callback.occurredAt(), now));
        } catch (IllegalStateException ex) {
            if (retryOnConcurrentFlowModification && isConcurrentFlowModification(ex)) {
                throw ex;
            }
            return duplicateAfterConcurrentFlowModification(provider, callback, ex);
        }
        reconcileCompletedSigners(pendingArchive, callback, now);
        boolean inserted = insertSucceededCallback(pendingArchive, provider, callback);
        if (!inserted) {
            return new EsignCallbackHandleResult(
                    true,
                    EsignCallbackProcessedResult.DUPLICATE,
                    pendingArchive.id(),
                    null
            );
        }
        publish(EsignFlowCompleted.from(pendingArchive), pendingArchive, provider, callback);
        AsyncJob archiveJob = asyncJobService.submit(new SubmitAsyncJobCommand(
                pendingArchive.tenantId(),
                pendingArchive.sourceAppId(),
                EsignArchiveSignedFileJobHandler.JOB_TYPE,
                ESIGN_FLOW_BIZ_TYPE,
                String.valueOf(pendingArchive.id()),
                Map.of("flowId", String.valueOf(pendingArchive.id())),
                ARCHIVE_JOB_MAX_ATTEMPTS,
                EsignArchiveSignedFileJobHandler.JOB_TYPE + ":" + pendingArchive.id(),
                AsyncJobTriggerMode.THREAD,
                0,
                null
        ));
        return new EsignCallbackHandleResult(false, EsignCallbackProcessedResult.SUCCEEDED,
                pendingArchive.id(), archiveJob.jobId());
    }

    private EsignCallbackHandleResult handleRejectedCallback(
            EsignFlow flow,
            EsignProvider provider,
            EsignProviderCallback callback
    ) {
        return handleRejectedCallback(flow, provider, callback, false);
    }

    private EsignCallbackHandleResult handleRejectedCallback(
            EsignFlow flow,
            EsignProvider provider,
            EsignProviderCallback callback,
            boolean retryOnConcurrentFlowModification
    ) {
        return handleRejectedCallback(
                flow,
                provider,
                callback,
                retryOnConcurrentFlowModification,
                callback.signerKey(),
                rejectReason(callback.payloadSnapshot())
        );
    }

    private EsignCallbackHandleResult handleRejectedCallback(
            EsignFlow flow,
            EsignProvider provider,
            EsignProviderCallback callback,
            boolean retryOnConcurrentFlowModification,
            String rejectedSignerKey,
            String resolvedRejectReason
    ) {
        if (flow.status() == EsignFlowStatus.REJECTED) {
            boolean inserted = insertSucceededCallback(flow, provider, callback);
            if (!inserted) {
                return new EsignCallbackHandleResult(true, EsignCallbackProcessedResult.DUPLICATE, flow.id(), null);
            }
            if (rejectedSignerKey != null) {
                publish(
                        EsignFlowRejected.from(flow, rejectedSignerKey, resolvedRejectReason),
                        flow,
                        provider,
                        callback
                );
            }
            return new EsignCallbackHandleResult(false, EsignCallbackProcessedResult.SUCCEEDED, flow.id(), null);
        }
        if (!isReadyForTerminalCallback(flow)) {
            return recordInvalidStateCallback(flow, provider, callback);
        }
        EsignFlow rejected;
        try {
            rejected = flowRepository.save(flow.markRejected(
                    callback.payloadSnapshot(),
                    callback.occurredAt(),
                    resolvedRejectReason,
                    clock.instant()
            ));
        } catch (IllegalStateException ex) {
            if (retryOnConcurrentFlowModification && isConcurrentFlowModification(ex)) {
                throw ex;
            }
            return duplicateAfterConcurrentFlowModification(provider, callback, ex);
        }
        boolean inserted = insertSucceededCallback(rejected, provider, callback);
        if (!inserted) {
            return new EsignCallbackHandleResult(true, EsignCallbackProcessedResult.DUPLICATE, rejected.id(), null);
        }
        publish(
                EsignFlowRejected.from(rejected, rejectedSignerKey, resolvedRejectReason),
                rejected,
                provider,
                callback
        );
        return new EsignCallbackHandleResult(false, EsignCallbackProcessedResult.SUCCEEDED, rejected.id(), null);
    }

    private EsignCallbackHandleResult handleExpiredCallback(
            EsignFlow flow,
            EsignProvider provider,
            EsignProviderCallback callback
    ) {
        if (flow.status() == EsignFlowStatus.EXPIRED) {
            return recordSucceededCallback(flow, provider, callback, null);
        }
        if (!isReadyForTerminalCallback(flow)) {
            return recordInvalidStateCallback(flow, provider, callback);
        }
        EsignFlow expired;
        try {
            expired = flowRepository.save(flow.markExpired(callback.payloadSnapshot(), clock.instant()));
        } catch (IllegalStateException ex) {
            return duplicateAfterConcurrentFlowModification(provider, callback, ex);
        }
        reconcileNonTerminalSigners(expired, callback, EsignSignerStatus.EXPIRED);
        boolean inserted = insertSucceededCallback(expired, provider, callback);
        if (!inserted) {
            return new EsignCallbackHandleResult(true, EsignCallbackProcessedResult.DUPLICATE, expired.id(), null);
        }
        publish(EsignFlowExpired.from(expired), expired, provider, callback);
        return new EsignCallbackHandleResult(false, EsignCallbackProcessedResult.SUCCEEDED, expired.id(), null);
    }

    private EsignCallbackHandleResult handleCancelledCallback(
            EsignFlow flow,
            EsignProvider provider,
            EsignProviderCallback callback
    ) {
        if (flow.status() == EsignFlowStatus.CANCELLED) {
            return recordSucceededCallback(flow, provider, callback, null);
        }
        if (!isReadyForTerminalCallback(flow)) {
            return recordInvalidStateCallback(flow, provider, callback);
        }
        EsignFlow cancelled;
        try {
            cancelled = flowRepository.save(flow.markCancelled(
                    callback.payloadSnapshot(), callback.occurredAt(), clock.instant()));
        } catch (IllegalStateException ex) {
            return duplicateAfterConcurrentFlowModification(provider, callback, ex);
        }
        reconcileNonTerminalSigners(cancelled, callback, EsignSignerStatus.CANCELLED);
        boolean inserted = insertSucceededCallback(cancelled, provider, callback);
        if (!inserted) {
            return new EsignCallbackHandleResult(true, EsignCallbackProcessedResult.DUPLICATE, cancelled.id(), null);
        }
        publish(EsignFlowCancelled.from(cancelled), cancelled, provider, callback);
        return new EsignCallbackHandleResult(false, EsignCallbackProcessedResult.SUCCEEDED, cancelled.id(), null);
    }

    private EsignCallbackHandleResult recordMissingFlowCallback(
            EsignProvider provider,
            EsignProviderCallback callback
    ) {
        boolean inserted = callbackRecordRepository.insertIfAbsent(callbackRecord(
                TenantIds.DEFAULT_PLATFORM_TENANT_ID,
                provider,
                callback,
                null,
                EsignCallbackProcessedResult.FAILED,
                "esign flow not found for providerFlowId=" + callback.providerFlowId()
        ));
        return new EsignCallbackHandleResult(!inserted, inserted
                ? EsignCallbackProcessedResult.FAILED
                : EsignCallbackProcessedResult.DUPLICATE, null, null);
    }

    private EsignCallbackHandleResult recordInvalidStateCallback(
            EsignFlow flow,
            EsignProvider provider,
            EsignProviderCallback callback
    ) {
        boolean inserted = callbackRecordRepository.insertIfAbsent(callbackRecord(
                flow.tenantId(),
                provider,
                callback,
                flow.id(),
                EsignCallbackProcessedResult.FAILED,
                "esign flow is not ready for callback event " + callback.eventType() + ": " + flow.status()
        ));
        return new EsignCallbackHandleResult(!inserted, inserted
                ? EsignCallbackProcessedResult.FAILED
                : EsignCallbackProcessedResult.DUPLICATE, flow.id(), null);
    }

    private EsignCallbackHandleResult recordSignerNotFoundCallback(
            EsignFlow flow,
            EsignProvider provider,
            EsignProviderCallback callback
    ) {
        boolean inserted = callbackRecordRepository.insertIfAbsent(callbackRecord(
                flow.tenantId(),
                provider,
                callback,
                flow.id(),
                EsignCallbackProcessedResult.FAILED,
                "esign signer not found for signer callback"
        ));
        return new EsignCallbackHandleResult(!inserted, inserted
                ? EsignCallbackProcessedResult.FAILED
                : EsignCallbackProcessedResult.DUPLICATE, flow.id(), null);
    }

    private EsignCallbackHandleResult recordSucceededCallback(
            EsignFlow flow,
            EsignProvider provider,
            EsignProviderCallback callback,
            Long archiveJobId
    ) {
        boolean inserted = insertSucceededCallback(flow, provider, callback);
        return new EsignCallbackHandleResult(!inserted, inserted
                ? EsignCallbackProcessedResult.SUCCEEDED
                : EsignCallbackProcessedResult.DUPLICATE, flow.id(), archiveJobId);
    }

    private EsignCallbackHandleResult duplicateAfterConcurrentFlowModification(
            EsignProvider provider,
            EsignProviderCallback callback,
            IllegalStateException ex
    ) {
        if (!isConcurrentFlowModification(ex)) {
            throw ex;
        }
        EsignCallbackRecord existing = callbackRecordRepository
                .findByProviderEventId(provider, callback.providerEventId())
                .orElseThrow(() -> ex);
        return new EsignCallbackHandleResult(
                true,
                EsignCallbackProcessedResult.DUPLICATE,
                existing.flowId(),
                null
        );
    }

    private boolean insertSucceededCallback(EsignFlow flow, EsignProvider provider, EsignProviderCallback callback) {
        return callbackRecordRepository.insertIfAbsent(callbackRecord(
                flow.tenantId(),
                provider,
                callback,
                flow.id(),
                EsignCallbackProcessedResult.SUCCEEDED,
                null
        ));
    }

    private EsignCallbackRecord callbackRecord(
            Long tenantId,
            EsignProvider provider,
            EsignProviderCallback callback,
            Long flowId,
            EsignCallbackProcessedResult processedResult,
            String lastError
    ) {
        Instant now = clock.instant();
        return new EsignCallbackRecord(
                callbackRecordIdSupplier.get(),
                tenantId,
                provider,
                callback.providerEventId(),
                callback.eventType().name(),
                callback.providerFlowId(),
                flowId,
                callback.payloadDigest(),
                callback.payloadSnapshot(),
                processedResult,
                now,
                now,
                lastError,
                0L,
                now,
                now
        );
    }

    private void publish(
            DomainEvent event,
            EsignFlow flow,
            EsignProvider provider,
            EsignProviderCallback callback
    ) {
        EventContext standardContext = new StandardEventContext(
                flow.tenantId(),
                appContextResolver.requireAppContext(flow.sourceAppId()),
                TraceContext.currentTraceId()
        ).toEventContext();
        Map<String, String> values = new LinkedHashMap<>(standardContext.values());
        values.put("flowId", String.valueOf(flow.id()));
        values.put("executionSourceType", "PROVIDER_CALLBACK");
        values.put("executionSourceId", provider.name() + ":" + callback.providerEventId());
        values.put("provider", provider.name());
        values.put("providerEventId", callback.providerEventId());
        eventPublisher.publish(event, new EventContext(values));
    }

    private static String rejectReason(Map<String, Object> payload) {
        for (String field : List.of("rejectReason", "resultDescription", "statusDescription")) {
            Object value = payload.get(field);
            if (value instanceof String reason && !reason.isBlank()) {
                return reason;
            }
        }
        return "esign provider callback rejected the flow";
    }

    private static boolean isReadyForTerminalCallback(EsignFlow flow) {
        return flow.status() == EsignFlowStatus.SIGN_URL_READY || flow.status() == EsignFlowStatus.SIGNING;
    }

    private static boolean isSignerCallback(EsignProviderCallback callback) {
        return callback.signerStatus() == EsignSignerStatus.SIGNED
                || callback.signerStatus() == EsignSignerStatus.REJECTED;
    }

    private static EsignSigner findSigner(List<EsignSigner> signers, EsignProviderCallback callback) {
        if (callback.providerSignerId() != null) {
            EsignSigner providerIdMatch = signers.stream()
                    .filter(candidate -> callback.providerSignerId().equals(candidate.providerSignerId()))
                    .findFirst()
                    .orElse(null);
            if (providerIdMatch != null) {
                return providerIdMatch;
            }
        }
        if (callback.signerKey() == null) {
            return null;
        }
        return signers.stream()
                .filter(candidate -> callback.signerKey().equals(candidate.signerKey()))
                .findFirst()
                .orElse(null);
    }

    private void submitNextSequentialOrderIfReady(EsignFlow flow, List<EsignSigner> signers) {
        if (flow.signMode() != EsignSignMode.SEQUENTIAL) {
            return;
        }
        Integer nextOrder = signers.stream()
                .filter(signer -> signer.status() == EsignSignerStatus.PENDING)
                .map(EsignSigner::signOrder)
                .min(Integer::compareTo)
                .orElse(null);
        if (nextOrder == null) {
            return;
        }
        boolean lowerRequiredSignersCompleted = signers.stream()
                .filter(EsignSigner::required)
                .filter(signer -> signer.signOrder() < nextOrder)
                .allMatch(signer -> signer.status() == EsignSignerStatus.SIGNED);
        if (!lowerRequiredSignersCompleted) {
            return;
        }
        asyncJobService.submit(new SubmitAsyncJobCommand(
                flow.tenantId(),
                flow.sourceAppId(),
                EsignPrepareFlowJobHandler.JOB_TYPE,
                ESIGN_FLOW_BIZ_TYPE,
                String.valueOf(flow.id()),
                Map.of("flowId", String.valueOf(flow.id())),
                3,
                EsignPrepareFlowJobHandler.JOB_TYPE + ":" + flow.id() + ":order:" + nextOrder,
                AsyncJobTriggerMode.THREAD,
                0,
                null
        ));
    }

    private void reconcileCompletedSigners(
            EsignFlow flow,
            EsignProviderCallback callback,
            Instant now
    ) {
        List<EsignSigner> reconciled = signerRepository.findByFlowId(flow.tenantId(), flow.id()).stream()
                .filter(EsignSigner::required)
                .filter(EsignCallbackApplicationService::isNonTerminal)
                .map(signer -> signer.reconcileSigned(callback.payloadSnapshot(), callback.occurredAt(), now))
                .toList();
        if (!reconciled.isEmpty()) {
            signerRepository.saveAll(reconciled);
        }
    }

    private void reconcileNonTerminalSigners(
            EsignFlow flow,
            EsignProviderCallback callback,
            EsignSignerStatus terminalStatus
    ) {
        Instant now = clock.instant();
        List<EsignSigner> reconciled = signerRepository.findByFlowId(flow.tenantId(), flow.id()).stream()
                .filter(EsignCallbackApplicationService::isNonTerminal)
                .map(signer -> terminalStatus == EsignSignerStatus.EXPIRED
                        ? signer.reconcileExpired(callback.payloadSnapshot(), now)
                        : signer.reconcileCancelled(callback.payloadSnapshot(), now))
                .toList();
        if (!reconciled.isEmpty()) {
            signerRepository.saveAll(reconciled);
        }
    }

    private static boolean isNonTerminal(EsignSigner signer) {
        return signer.status() == EsignSignerStatus.PENDING
                || signer.status() == EsignSignerStatus.SIGN_URL_READY
                || signer.status() == EsignSignerStatus.SIGNING;
    }

    private static boolean isConcurrentFlowModification(IllegalStateException ex) {
        return "esign flow was modified concurrently".equals(ex.getMessage());
    }

    private static boolean isConcurrentSignerModification(IllegalStateException ex) {
        return "esign signer was modified concurrently".equals(ex.getMessage());
    }

    private static Map<EsignProvider, EsignProviderPort> providerPortsByProvider(
            List<EsignProviderPort> providerPorts
    ) {
        Objects.requireNonNull(providerPorts, "providerPorts must not be null");
        Map<EsignProvider, EsignProviderPort> mapped = providerPorts.stream()
                .collect(Collectors.toMap(
                        EsignProviderPort::provider,
                        port -> port,
                        (left, right) -> {
                            throw new IllegalStateException("duplicate esign provider port: " + left.provider());
                        },
                        () -> new EnumMap<>(EsignProvider.class)
                ));
        return Map.copyOf(mapped);
    }
}
