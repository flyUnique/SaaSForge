package io.saasforge.fileparsing.application.operation;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobControlService;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;
import io.saasforge.fileparsing.core.business.FileParseBusinessAction;
import io.saasforge.fileparsing.core.business.FileParseBusinessContext;
import io.saasforge.fileparsing.core.business.FileParseBusinessHandlerRegistry;
import io.saasforge.fileparsing.core.business.FileParseBusinessReference;
import io.saasforge.fileparsing.core.request.FileParseRequestStatus;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.port.FileParseRequestRepository;
import io.saasforge.fileparsing.port.FileParseRequestSnapshot;
import io.saasforge.fileparsing.port.FileParseResultRepository;
import io.saasforge.fileparsing.port.FileParseStageReceiptRepository;
import io.saasforge.fileparsing.port.FileParseStageReceiptSnapshot;
import io.saasforge.security.SecurityContext;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

public class FileParseOperationApplicationService {

    private final FileParseRequestRepository requestRepository;
    private final FileParseResultRepository resultRepository;
    private final FileParseStageReceiptRepository receiptRepository;
    private final AsyncJobRepository asyncJobRepository;
    private final AsyncJobControlService asyncJobControlService;
    private final FileParseBusinessHandlerRegistry handlerRegistry;
    private final FileParseLifecycleService lifecycleService;
    private final Clock clock;
    private FileParseRecoveryEligibility recoveryEligibility = new FileParseRecoveryEligibility(request -> false);

    public FileParseOperationApplicationService(
            FileParseRequestRepository requestRepository,
            FileParseResultRepository resultRepository,
            FileParseStageReceiptRepository receiptRepository,
            AsyncJobRepository asyncJobRepository,
            AsyncJobControlService asyncJobControlService,
            FileParseBusinessHandlerRegistry handlerRegistry,
            FileParseLifecycleService lifecycleService,
            Clock clock
    ) {
        this.requestRepository = Objects.requireNonNull(requestRepository, "requestRepository must not be null");
        this.resultRepository = Objects.requireNonNull(resultRepository, "resultRepository must not be null");
        this.receiptRepository = Objects.requireNonNull(receiptRepository, "receiptRepository must not be null");
        this.asyncJobRepository = Objects.requireNonNull(asyncJobRepository, "asyncJobRepository must not be null");
        this.asyncJobControlService = Objects.requireNonNull(
                asyncJobControlService,
                "asyncJobControlService must not be null"
        );
        this.handlerRegistry = Objects.requireNonNull(handlerRegistry, "handlerRegistry must not be null");
        this.lifecycleService = Objects.requireNonNull(lifecycleService, "lifecycleService must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    public FileParseOperationApplicationService withRecoveryEligibility(FileParseRecoveryEligibility eligibility) {
        this.recoveryEligibility = Objects.requireNonNull(eligibility, "eligibility must not be null");
        return this;
    }

    @Transactional
    public FileParseDetailStatusRevealResult revealDetailStatus(SecurityContext context, Long requestId) {
        SecurityContext safeContext = requireContext(context);
        FileParseRequestSnapshot request = loadForReadAction(safeContext, requestId);
        boolean detailStatusRevealed = request.detailStatusRevealed();
        if (!detailStatusRevealed) {
            detailStatusRevealed = requestRepository.markDetailStatusRevealed(
                    request.tenantId(),
                    request.sourceAppId(),
                    request.requestId()
            );
        }
        AsyncJob job = asyncJobRepository.findById(request.tenantId(), request.sourceAppId(), request.asyncJobId())
                .orElseThrow(() -> new IllegalStateException("file parse async job is unavailable"));
        return new FileParseDetailStatusRevealResult(
                request.requestId(),
                detailStatusRevealed,
                request.status(),
                request.asyncJobId(),
                job.status()
        );
    }

    @Transactional
    public FileParseOperationResult retry(SecurityContext context, Long requestId) {
        SecurityContext safeContext = requireContext(context);
        FileParseRequestSnapshot request = loadForOperation(safeContext, requestId);
        AsyncJob job = asyncJobRepository.findById(request.tenantId(), request.sourceAppId(), request.asyncJobId())
                .orElseThrow(() -> new IllegalStateException("file parse async job is unavailable"));
        if (!recoveryEligibility.retryEligible(request, resultExists(request), Optional.of(job), latestReceipt(request))) {
            throw conflict("FILE_PARSE_REQUEST_NOT_RETRYABLE", "file parse request is not retry-eligible");
        }
        if (!requestRepository.resetForRetry(
                request.tenantId(),
                request.sourceAppId(),
                request.requestId(),
                request.versionNo(),
                clock.instant()
        )) {
            throw conflict("FILE_PARSE_REQUEST_STATE_CHANGED", "file parse request state changed before retry");
        }
        AsyncJob retried = asyncJobControlService.retry(request.tenantId(), request.sourceAppId(), request.asyncJobId());
        return new FileParseOperationResult(
                request.requestId(),
                FileParseRequestStatus.CREATED,
                request.asyncJobId(),
                retried.status(),
                false,
                true
        );
    }

    @Transactional
    public FileParseOperationResult cancel(SecurityContext context, Long requestId) {
        SecurityContext safeContext = requireContext(context);
        FileParseRequestSnapshot request = loadForOperation(safeContext, requestId);
        AsyncJob job = asyncJobRepository.findById(request.tenantId(), request.sourceAppId(), request.asyncJobId())
                .orElseThrow(() -> new IllegalStateException("file parse async job is unavailable"));
        boolean resultExists = resultExists(request);
        if (!recoveryEligibility.cancelEligible(request, resultExists, Optional.of(job))) {
            throw conflict("FILE_PARSE_REQUEST_NOT_CANCELABLE", "file parse request is not cancel-eligible");
        }
        lifecycleService.cancel(request, safeContext);
        AsyncJob cancelled = job;
        if (FileParseRecoveryEligibility.isActive(job.status())) {
            cancelled = asyncJobControlService.cancel(request.tenantId(), request.sourceAppId(), request.asyncJobId());
            if (cancelled.cancellationRequestedAt() == null) {
                throw new IllegalStateException("file parse async job cancellation was not persisted");
            }
        }
        return new FileParseOperationResult(
                request.requestId(),
                FileParseRequestStatus.CANCELLED,
                request.asyncJobId(),
                cancelled.status(),
                false,
                false
        );
    }

    @Transactional
    public FileParseStageOperationResult retryStage(
            SecurityContext context,
            Long requestId,
            FileParseStageCode stageCode
    ) {
        SecurityContext safeContext = requireContext(context);
        FileParseStageCode requiredStageCode = Objects.requireNonNull(stageCode, "stageCode must not be null");
        FileParseRequestSnapshot request = loadForOperation(safeContext, requestId);
        AsyncJob job = asyncJobRepository.findById(request.tenantId(), request.sourceAppId(), request.asyncJobId())
                .orElseThrow(() -> new IllegalStateException("file parse async job is unavailable"));
        if (!recoveryEligibility.retryStageEligible(request, resultExists(request), Optional.of(job),
                latestStageReceipt(request), requiredStageCode)) {
            throw conflict("FILE_PARSE_STAGE_NOT_RETRYABLE", "file parse stage is not retryable; terminal requests, unavailable inputs or unresolved external calls cannot retry");
        }
        if (request.status() == FileParseRequestStatus.FAILED && !requestRepository.resetForRetry(
                request.tenantId(),
                request.sourceAppId(),
                request.requestId(),
                request.versionNo(),
                clock.instant()
        )) {
            throw conflict("FILE_PARSE_REQUEST_STATE_CHANGED", "file parse request state changed before retry");
        }
        AsyncJob retried = asyncJobControlService.retry(request.tenantId(), request.sourceAppId(), request.asyncJobId());
        return new FileParseStageOperationResult(
                request.requestId(),
                requiredStageCode,
                request.asyncJobId(),
                retried.status(),
                true
        );
    }

    private FileParseRequestSnapshot loadForOperation(SecurityContext context, Long requestId) {
        return loadForAction(context, requestId, FileParseBusinessAction.OPERATE);
    }

    private FileParseRequestSnapshot loadForReadAction(SecurityContext context, Long requestId) {
        FileParseRequestSnapshot request = requestRepository.findSnapshotById(
                        context.tenantId(),
                        context.appId(),
                        Objects.requireNonNull(requestId, "requestId must not be null")
                )
                .orElseThrow(() -> new IllegalArgumentException("file parse request not found"));
        handlerRegistry.require(request.businessHandlerCode())
                .requireAccess(
                        businessContext(context),
                        new FileParseBusinessReference(request.bizType(), request.bizId()),
                        FileParseBusinessAction.READ
                );
        return request;
    }

    private FileParseRequestSnapshot loadForAction(
            SecurityContext context,
            Long requestId,
            FileParseBusinessAction action
    ) {
        FileParseRequestSnapshot request = requestRepository.findSnapshotByIdForUpdate(
                        context.tenantId(),
                        context.appId(),
                        Objects.requireNonNull(requestId, "requestId must not be null")
                )
                .orElseThrow(() -> new IllegalArgumentException("file parse request not found"));
        handlerRegistry.require(request.businessHandlerCode())
                .requireAccess(
                        businessContext(context),
                        new FileParseBusinessReference(request.bizType(), request.bizId()),
                        action
                );
        return request;
    }

    private boolean resultExists(FileParseRequestSnapshot request) {
        return resultRepository.findByRequestId(
                request.tenantId(),
                request.sourceAppId(),
                request.requestId()
        ).isPresent();
    }

    private Optional<FileParseStageReceiptSnapshot> latestReceipt(FileParseRequestSnapshot request) {
        return receiptRepository.findLatestByRequestId(request.tenantId(), request.sourceAppId(), request.requestId());
    }

    private Optional<FileParseStageReceiptSnapshot> latestStageReceipt(FileParseRequestSnapshot request) {
        List<FileParseStageReceiptSnapshot> receipts = receiptRepository.findByRequestId(
                request.tenantId(),
                request.sourceAppId(),
                request.requestId()
        );
        return receipts.stream()
                .max(Comparator.comparing(FileParseStageReceiptSnapshot::createdAt)
                        .thenComparing(FileParseStageReceiptSnapshot::receiptId));
    }

    private static ApplicationException conflict(String errorCode, String message) {
        return new ApplicationException(ErrorType.CONFLICT, errorCode, message);
    }

    private static FileParseBusinessContext businessContext(SecurityContext context) {
        return new FileParseBusinessContext(
                context.appId(),
                context.tenantId(),
                context.actor().actorId(),
                context.sessionId().toString(),
                context.traceId()
        );
    }

    private static SecurityContext requireContext(SecurityContext context) {
        Objects.requireNonNull(context, "context must not be null");
        if (context.sessionId() == null) {
            throw new IllegalArgumentException("sessionId must not be null");
        }
        return context;
    }
}
