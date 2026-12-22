package io.saasforge.esign.application;

import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobProgressService;
import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.asynctask.core.AsyncJobStep;
import io.saasforge.asynctask.core.AsyncJobStepStatus;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.error.ErrorType;
import io.saasforge.esign.application.command.ConvertEsignDocumentCommand;
import io.saasforge.esign.port.EsignDocumentProviderPort;
import io.saasforge.esign.port.EsignProviderExecution;
import io.saasforge.esign.port.EsignDocumentProviderPort.DownloadedProviderDocument;
import io.saasforge.esign.port.EsignDocumentProviderPort.ProviderDocumentReference;
import io.saasforge.esign.port.EsignDocumentProviderPort.ProviderDocumentState;
import io.saasforge.esign.port.EsignDocumentProviderPort.ProviderDocumentUpload;
import io.saasforge.esign.port.EsignDocumentProviderPort.ProviderKeywordPosition;
import io.saasforge.esign.port.EsignDocumentProviderPort.Status;
import io.saasforge.pdf.port.PdfDocumentInspectionPort;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public final class EsignDocumentConversionApplicationService {

    private static final String PDF_CONTENT_TYPE = "application/pdf";
    private static final String UPLOAD_STEP = "esign-document-upload";
    private static final String RESERVATION_ATTEMPT_PREFIX = "reservation-attempt:";
    private static final int CHECKPOINT_CAS_ATTEMPTS = 3;
    private static final int DEFAULT_MAX_POLL_ATTEMPTS = 20;
    private static final Duration DEFAULT_POLL_INTERVAL = Duration.ofMillis(500);

    private final AsyncJobRepository repository;
    private final AsyncJobProgressService progressService;
    private final EsignDocumentProviderPort provider;
    private final PdfDocumentInspectionPort pdfInspection;
    private final Clock clock;
    private final int maxPollAttempts;
    private final Duration pollInterval;
    private final Sleeper sleeper;

    public EsignDocumentConversionApplicationService(
            AsyncJobRepository repository,
            AsyncJobProgressService progressService,
            EsignDocumentProviderPort provider,
            PdfDocumentInspectionPort pdfInspection,
            Clock clock
    ) {
        this(repository, progressService, provider, pdfInspection, clock, DEFAULT_MAX_POLL_ATTEMPTS,
                DEFAULT_POLL_INTERVAL, Thread::sleep);
    }

    EsignDocumentConversionApplicationService(
            AsyncJobRepository repository,
            AsyncJobProgressService progressService,
            EsignDocumentProviderPort provider,
            PdfDocumentInspectionPort pdfInspection,
            Clock clock,
            int maxPollAttempts,
            Duration pollInterval,
            Sleeper sleeper
    ) {
        this.repository = Objects.requireNonNull(repository, "repository must not be null");
        this.progressService = Objects.requireNonNull(progressService, "progressService must not be null");
        this.provider = Objects.requireNonNull(provider, "provider must not be null");
        this.pdfInspection = Objects.requireNonNull(pdfInspection, "pdfInspection must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
        if (maxPollAttempts < 1) {
            throw new IllegalArgumentException("maxPollAttempts must be at least 1");
        }
        this.maxPollAttempts = maxPollAttempts;
        this.pollInterval = Objects.requireNonNull(pollInterval, "pollInterval must not be null");
        if (pollInterval.isNegative()) {
            throw new IllegalArgumentException("pollInterval must not be negative");
        }
        this.sleeper = Objects.requireNonNull(sleeper, "sleeper must not be null");
    }

    public ConvertedEsignDocument convert(ConvertEsignDocumentCommand command) {
        return convert(command, PhaseObserver.noop());
    }

    public ConvertedEsignDocument convert(ConvertEsignDocumentCommand command, PhaseObserver observer) {
        ConvertEsignDocumentCommand requiredCommand = Objects.requireNonNull(
                command, "command must not be null");
        PhaseObserver requiredObserver = Objects.requireNonNull(observer, "observer must not be null");
        DocumentStage document = observe(
                Phase.DOCUMENT_CONVERSION,
                requiredObserver,
                () -> convertDocument(requiredCommand)
        );
        List<ConvertedEsignDocument.KeywordMatch> matches = observe(
                Phase.KEYWORD_QUERY,
                requiredObserver,
                () -> resolveKeywords(document.provider(), requiredCommand, document.reference())
        );
        requireRunningJob(requiredCommand);
        ConvertedEsignDocument converted = new ConvertedEsignDocument(
                pdfFilename(requiredCommand.filename()),
                PDF_CONTENT_TYPE,
                document.pdf(),
                Objects.requireNonNull(document.pageCount(), "provider pageCount must not be null"),
                checksum(document.pdf()),
                matches
        );
        requireRunningJob(requiredCommand);
        return converted;
    }

    private DocumentStage convertDocument(ConvertEsignDocumentCommand command) {
        boolean requirePdfReady = !PDF_CONTENT_TYPE.equalsIgnoreCase(mediaType(command.contentType()));
        AsyncJob job = requireRunningJob(command);
        EsignDocumentProviderPort scopedProvider = EsignDocumentProviderPort.bind(provider,
                new EsignProviderExecution.DocumentJob(EsignProviderExecution.JobClaim.from(job)));
        ProviderDocumentReference checkpoint = succeededUploadReference(job);
        final ProviderDocumentReference reference;
        if (checkpoint == null) {
            checkpoint = reserveUpload(command);
            if (checkpoint == null) {
                requireOwnedReservation(command);
                try {
                    reference = providerCall(() -> scopedProvider.upload(new ProviderDocumentUpload(
                            command.tenantId(), command.filename(), command.contentType(), command.content(),
                            requirePdfReady
                    )));
                } catch (EsignException exception) {
                    failOwnedReservation(command, exception);
                    throw exception;
                }
                requireOwnedReservation(command);
                writeOwnedReservation(command, AsyncJobStepStatus.SUCCEEDED,
                        Map.of("providerFileId", reference.providerFileId()), null);
            } else {
                reference = checkpoint;
            }
        } else {
            reference = checkpoint;
        }

        ProviderDocumentState complete = awaitComplete(scopedProvider, command, reference, requirePdfReady);
        requireRunningJob(command);
        final DownloadedProviderDocument downloaded;
        try {
            downloaded = providerCall(() -> scopedProvider.download(
                    command.tenantId(), reference, complete.downloadUri()));
        } catch (EsignException exception) {
            clearIfRejected(command, reference, exception);
            throw exception;
        }
        requireRunningJob(command);
        byte[] pdf = downloaded.content();
        if (!PDF_CONTENT_TYPE.equalsIgnoreCase(mediaType(downloaded.contentType()))) {
            clearRejectedCheckpoint(command, reference);
            throw providerRejected();
        }
        final PdfDocumentInspectionPort.PdfDocumentMetadata pdfMetadata;
        try {
            pdfMetadata = pdfInspection.inspect(pdf);
        } catch (RuntimeException exception) {
            clearRejectedCheckpoint(command, reference);
            throw providerRejected();
        }
        if (pdfMetadata.pageCount() != complete.pageCount()) {
            clearRejectedCheckpoint(command, reference);
            throw providerRejected();
        }
        requireRunningJob(command);
        return new DocumentStage(reference, pdf, complete.pageCount(), scopedProvider);
    }

    private List<ConvertedEsignDocument.KeywordMatch> resolveKeywords(
            EsignDocumentProviderPort scopedProvider,
            ConvertEsignDocumentCommand command,
            ProviderDocumentReference reference
    ) {
        final List<ConvertedEsignDocument.KeywordMatch> matches;
        try {
            List<ProviderKeywordPosition> positions = providerCall(() -> scopedProvider.resolveKeywordPositions(
                    command.tenantId(), reference, command.keywords()));
            matches = publicMatches(positions);
        } catch (EsignException exception) {
            clearIfRejected(command, reference, exception);
            throw exception;
        } catch (RuntimeException exception) {
            clearRejectedCheckpoint(command, reference);
            throw providerRejected();
        }
        requireRunningJob(command);
        return matches;
    }

    private ProviderDocumentState awaitComplete(
            EsignDocumentProviderPort scopedProvider,
            ConvertEsignDocumentCommand command,
            ProviderDocumentReference reference,
            boolean requirePdfReady
    ) {
        for (int attempt = 1; attempt <= maxPollAttempts; attempt++) {
            requireRunningJob(command);
            final ProviderDocumentState state;
            try {
                state = providerCall(() -> scopedProvider.queryStatus(
                        command.tenantId(), reference, requirePdfReady));
            } catch (EsignException exception) {
                clearIfRejected(command, reference, exception);
                throw exception;
            }
            requireRunningJob(command);
            if (state.status() == Status.COMPLETE) {
                if (state.downloadUri() == null || state.pageCount() == null) {
                    clearRejectedCheckpoint(command, reference);
                    throw providerRejected();
                }
                return state;
            }
            if (state.status() == Status.FAILED) {
                clearRejectedCheckpoint(command, reference);
                throw providerRejected();
            }
            if (attempt < maxPollAttempts) {
                sleep();
            }
        }
        throw new EsignException(
                ErrorType.BUSINESS,
                "ESIGN_DOCUMENT_CONVERSION_TIMEOUT",
                "esign document conversion timed out"
        );
    }

    private AsyncJob requireRunningJob(ConvertEsignDocumentCommand command) {
        AsyncJob job = repository.findById(command.tenantId(), command.sourceAppId(), command.asyncJobId())
                .orElseThrow(() -> new EsignException(
                        ErrorType.NOT_FOUND, "ESIGN_DOCUMENT_JOB_NOT_FOUND", "esign document job not found"));
        if (!job.tenantId().equals(command.tenantId())
                || !job.sourceAppId().equals(command.sourceAppId())
                || job.status() != AsyncJobStatus.RUNNING) {
            throw new EsignException(
                    ErrorType.CONFLICT, "ESIGN_DOCUMENT_JOB_INVALID", "esign document job is not running");
        }
        if (job.timeoutAt() != null && !job.timeoutAt().isAfter(clock.instant())) {
            throw new EsignException(
                    ErrorType.CONFLICT, "ESIGN_DOCUMENT_JOB_INVALID", "esign document job is not running");
        }
        return job;
    }

    private static ProviderDocumentReference succeededUploadReference(AsyncJob job) {
        return job.steps().stream()
                .filter(step -> UPLOAD_STEP.equals(step.stepName()))
                .filter(step -> step.status() == AsyncJobStepStatus.SUCCEEDED)
                .map(AsyncJobStep::resultPayload)
                .filter(payload -> payload.size() == 1 && payload.containsKey("providerFileId"))
                .map(payload -> payload.get("providerFileId"))
                .filter(String.class::isInstance)
                .map(String.class::cast)
                .filter(value -> !value.isBlank())
                .findFirst()
                .map(ProviderDocumentReference::new)
                .orElse(null);
    }

    private ProviderDocumentReference reserveUpload(ConvertEsignDocumentCommand command) {
        for (int retry = 0; retry < CHECKPOINT_CAS_ATTEMPTS; retry++) {
            AsyncJob job = requireRunningJob(command);
            ProviderDocumentReference succeeded = succeededUploadReference(job);
            if (succeeded != null) {
                return succeeded;
            }
            AsyncJobStep current = uploadStep(job);
            if (current != null && current.status() == AsyncJobStepStatus.FAILED
                    && "ESIGN_PROVIDER_RESULT_UNKNOWN".equals(current.errorMessage())
                    && !(provider instanceof EsignDocumentProviderPort.ExecutionBound managed && managed.supportsUploadRecovery())) {
                throw EsignException.providerResultUnknown();
            }
            String reservation = reservationAttempt(job.attempts());
            if (current != null
                    && current.status() == AsyncJobStepStatus.RUNNING
                    && reservation.equals(current.errorMessage())) {
                throw conversionInProgress();
            }
            if (progressService.updateRunningStepResultIfVersionMatches(
                    command.tenantId(), command.sourceAppId(), command.asyncJobId(), job.versionNo(),
                    UPLOAD_STEP, AsyncJobStepStatus.RUNNING, Map.of(), reservation
            ).isPresent()) {
                return null;
            }
        }
        throw checkpointConflict();
    }

    private AsyncJob requireOwnedReservation(ConvertEsignDocumentCommand command) {
        AsyncJob job = requireRunningJob(command);
        AsyncJobStep step = uploadStep(job);
        if (step == null
                || step.status() != AsyncJobStepStatus.RUNNING
                || !reservationAttempt(job.attempts()).equals(step.errorMessage())
                || !step.resultPayload().isEmpty()) {
            throw checkpointConflict();
        }
        return job;
    }

    private void writeOwnedReservation(
            ConvertEsignDocumentCommand command,
            AsyncJobStepStatus status,
            Map<String, Object> resultPayload,
            String errorMessage
    ) {
        for (int retry = 0; retry < CHECKPOINT_CAS_ATTEMPTS; retry++) {
            AsyncJob job = requireOwnedReservation(command);
            if (progressService.updateRunningStepResultIfVersionMatches(
                    command.tenantId(), command.sourceAppId(), command.asyncJobId(), job.versionNo(),
                    UPLOAD_STEP, status, resultPayload, errorMessage
            ).isPresent()) {
                return;
            }
        }
        throw checkpointConflict();
    }

    private void failOwnedReservation(ConvertEsignDocumentCommand command, EsignException exception) {
        try {
            writeOwnedReservation(command, AsyncJobStepStatus.FAILED, Map.of(), exception.errorCode());
        } catch (RuntimeException ignored) {
            // Keep the original provider failure as the job result. The checkpoint is diagnostic only here.
        }
    }

    private void clearIfRejected(
            ConvertEsignDocumentCommand command,
            ProviderDocumentReference reference,
            EsignException exception
    ) {
        if ("ESIGN_PROVIDER_REJECTED".equals(exception.errorCode())) {
            requireRunningJob(command);
            clearRejectedCheckpoint(command, reference);
        }
    }

    private void clearRejectedCheckpoint(
            ConvertEsignDocumentCommand command,
            ProviderDocumentReference reference
    ) {
        for (int retry = 0; retry < CHECKPOINT_CAS_ATTEMPTS; retry++) {
            AsyncJob job = requireRunningJob(command);
            ProviderDocumentReference current = succeededUploadReference(job);
            if (current == null || !current.providerFileId().equals(reference.providerFileId())) {
                throw checkpointConflict();
            }
            if (progressService.updateRunningStepResultIfVersionMatches(
                    command.tenantId(), command.sourceAppId(), command.asyncJobId(), job.versionNo(),
                    UPLOAD_STEP, AsyncJobStepStatus.FAILED, Map.of(), null
            ).isPresent()) {
                return;
            }
        }
        throw checkpointConflict();
    }

    private static AsyncJobStep uploadStep(AsyncJob job) {
        return job.steps().stream()
                .filter(step -> UPLOAD_STEP.equals(step.stepName()))
                .findFirst()
                .orElse(null);
    }

    private static String reservationAttempt(int attempt) {
        return RESERVATION_ATTEMPT_PREFIX + attempt;
    }

    private static EsignException conversionInProgress() {
        return new EsignException(
                ErrorType.CONFLICT,
                "ESIGN_DOCUMENT_CONVERSION_IN_PROGRESS",
                "esign document conversion is already in progress"
        );
    }

    private static EsignException checkpointConflict() {
        return new EsignException(
                ErrorType.CONFLICT,
                "ESIGN_DOCUMENT_CHECKPOINT_CONFLICT",
                "esign document checkpoint changed concurrently"
        );
    }

    private void sleep() {
        try {
            sleeper.sleep(pollInterval);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw EsignException.providerUnavailable();
        }
    }

    private static List<ConvertedEsignDocument.KeywordMatch> publicMatches(
            List<ProviderKeywordPosition> positions
    ) {
        Map<String, Integer> occurrences = new HashMap<>();
        List<ConvertedEsignDocument.KeywordMatch> matches = new ArrayList<>();
        for (ProviderKeywordPosition position : List.copyOf(Objects.requireNonNull(
                positions, "positions must not be null"))) {
            int occurrence = occurrences.merge(position.fieldKey(), 1, Integer::sum);
            matches.add(new ConvertedEsignDocument.KeywordMatch(
                    position.fieldKey(), occurrence, position.pageNo(), decimal(position.x()), decimal(position.y())
            ));
        }
        return List.copyOf(matches);
    }

    private static String decimal(BigDecimal value) {
        return value.stripTrailingZeros().toPlainString();
    }

    private static String pdfFilename(String filename) {
        int separator = filename.lastIndexOf('.');
        return (separator > 0 ? filename.substring(0, separator) : filename) + ".pdf";
    }

    private static String mediaType(String contentType) {
        int separator = contentType.indexOf(';');
        return (separator < 0 ? contentType : contentType.substring(0, separator)).trim();
    }

    private static String checksum(byte[] pdf) {
        return Sha256Digests.bytes(pdf);
    }

    private static EsignException providerRejected() {
        return EsignException.providerRejected();
    }

    private static <T> T providerCall(ProviderCall<T> call) {
        try {
            T result = call.invoke();
            if (result == null) {
                throw EsignException.providerRejected();
            }
            return result;
        } catch (EsignException exception) {
            if ("ESIGN_PROVIDER_RESULT_UNKNOWN".equals(exception.errorCode())) {
                throw exception;
            }
            if ("ESIGN_PROVIDER_REJECTED".equals(exception.errorCode())) {
                throw EsignException.providerRejected();
            }
            throw EsignException.providerUnavailable();
        } catch (IllegalArgumentException exception) {
            throw EsignException.providerRejected();
        } catch (RuntimeException exception) {
            throw EsignException.providerUnavailable();
        }
    }

    @FunctionalInterface
    interface Sleeper {
        void sleep(Duration duration) throws InterruptedException;
    }

    public enum Phase {
        DOCUMENT_CONVERSION,
        KEYWORD_QUERY
    }

    public enum Outcome {
        SUCCESS,
        FAILURE,
        TIMEOUT
    }

    @FunctionalInterface
    public interface PhaseObserver {

        void record(Phase phase, Outcome outcome, Duration duration);

        static PhaseObserver noop() {
            return (phase, outcome, duration) -> {
                Objects.requireNonNull(phase, "phase must not be null");
                Objects.requireNonNull(outcome, "outcome must not be null");
                Objects.requireNonNull(duration, "duration must not be null");
            };
        }
    }

    private <T> T observe(Phase phase, PhaseObserver observer, ObservedOperation<T> operation) {
        Instant startedAt = clock.instant();
        try {
            T result = operation.invoke();
            observer.record(phase, Outcome.SUCCESS, durationSince(startedAt));
            return result;
        } catch (EsignException exception) {
            observer.record(phase, observedOutcome(exception), durationSince(startedAt));
            throw exception;
        } catch (RuntimeException exception) {
            observer.record(phase, Outcome.FAILURE, durationSince(startedAt));
            throw exception;
        }
    }

    private Duration durationSince(Instant startedAt) {
        Duration duration = Duration.between(startedAt, clock.instant());
        return duration.isNegative() ? Duration.ZERO : duration;
    }

    private static Outcome observedOutcome(EsignException exception) {
        return "ESIGN_DOCUMENT_CONVERSION_TIMEOUT".equals(exception.errorCode())
                ? Outcome.TIMEOUT : Outcome.FAILURE;
    }

    private record DocumentStage(ProviderDocumentReference reference, byte[] pdf, Integer pageCount,
            EsignDocumentProviderPort provider) {

        private DocumentStage {
            reference = Objects.requireNonNull(reference, "reference must not be null");
            pdf = Objects.requireNonNull(pdf, "pdf must not be null").clone();
            pageCount = Objects.requireNonNull(pageCount, "pageCount must not be null");
        }

        @Override
        public byte[] pdf() {
            return pdf.clone();
        }
    }

    @FunctionalInterface
    private interface ProviderCall<T> {
        T invoke();
    }

    @FunctionalInterface
    private interface ObservedOperation<T> {
        T invoke();
    }
}
