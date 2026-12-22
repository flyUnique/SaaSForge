package io.saasforge.ocr.application;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobService;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.asynctask.core.SubmitAsyncJobCommand;
import io.saasforge.common.id.MybatisPlusIdGenerator;
import io.saasforge.ocr.adapter.asynctask.OcrAsyncJobHandler;
import io.saasforge.ocr.domain.OcrProviderResult;
import io.saasforge.ocr.domain.OcrRecognition;
import io.saasforge.ocr.port.OcrRecognitionRepository;
import io.saasforge.file.application.FileApplicationService;
import io.saasforge.security.ExecutionScope;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;

public class OcrApplicationService {
    private static final Logger log = LoggerFactory.getLogger(OcrApplicationService.class);

    private final OcrRecognitionRepository repository;
    private final AsyncJobService jobService;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    private final FileApplicationService files;
    private final TransactionTemplate transactions;
    private final int maxAttempts;
    private final OcrProviderRegistry providers;
    private final OcrUrlSourceCodec urlSources;
    private final OcrExecutionProfileRegistry profiles;

    public OcrApplicationService(OcrRecognitionRepository repository, AsyncJobService jobService,
            ObjectMapper objectMapper, Clock clock, FileApplicationService files,
            PlatformTransactionManager transactionManager, int maxAttempts, OcrProviderRegistry providers) {
        this(repository, jobService, objectMapper, clock, files, transactionManager, maxAttempts, providers,
                new OcrUrlSourceCodec(null));
    }

    public OcrApplicationService(OcrRecognitionRepository repository, AsyncJobService jobService,
            ObjectMapper objectMapper, Clock clock, FileApplicationService files,
            PlatformTransactionManager transactionManager, int maxAttempts, OcrProviderRegistry providers,
            OcrUrlSourceCodec urlSources) {
        this(repository, jobService, objectMapper, clock, files, transactionManager, maxAttempts, providers,
                urlSources, OcrExecutionProfileRegistry.empty());
    }

    public OcrApplicationService(OcrRecognitionRepository repository, AsyncJobService jobService,
            ObjectMapper objectMapper, Clock clock, FileApplicationService files,
            PlatformTransactionManager transactionManager, int maxAttempts, OcrProviderRegistry providers,
            OcrUrlSourceCodec urlSources, OcrExecutionProfileRegistry profiles) {
        this.repository = Objects.requireNonNull(repository, "repository must not be null");
        this.jobService = Objects.requireNonNull(jobService, "jobService must not be null");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
        this.files = files;
        this.transactions = new TransactionTemplate(Objects.requireNonNull(transactionManager, "transactionManager must not be null"));
        if (maxAttempts < 1) throw new IllegalArgumentException("OCR maxAttempts must be at least 1");
        this.maxAttempts = maxAttempts;
        this.providers = Objects.requireNonNull(providers, "providers must not be null");
        this.urlSources = Objects.requireNonNull(urlSources, "urlSources must not be null");
        this.profiles = Objects.requireNonNull(profiles, "profiles must not be null");
    }

    public OcrRecognitionSubmitResult submit(SubmitOcrRecognitionCommand command) {
        Objects.requireNonNull(command, "command must not be null");
        return transactions.execute(status -> submitInTransaction(command));
    }

    private OcrRecognitionSubmitResult submitInTransaction(SubmitOcrRecognitionCommand command) {
        String key = submissionKey(command);
        repository.lockSubmission(command.context().tenantId(), command.context().appId(), key);
        var existing = repository.findByIdempotencyKey(command.context().tenantId(), command.context().appId(), key);
        if (existing.isPresent()) {
            return reuse(command, key, existing.orElseThrow());
        }
        var profile = profiles.freeze(command.context().appId(), command.executionProfile());
        if (profile != null && command.providerCode() != null && !command.providerCode().equals(profile.providerCode())) {
            throw new IllegalArgumentException("OCR provider conflicts with its execution profile");
        }
        var provider = providers.select(profile == null ? command.providerCode() : profile.providerCode());
        String providerCode = OcrProviderRegistry.canonicalCode(provider.providerCode());
        Duration timeout = provider.requiresManagedCredentialProof() && !provider.requiresHttpCredentialProof()
                ? Duration.ofMinutes(5) : null;
        var source = command.urlInput() == null
                ? requireFiles().describeProcessingSource(command.context(), command.fileCode(), OcrRecognitionJobPayload.ALLOWED_CONTENT_TYPES) : null;
        Instant now = clock.instant();
        Long recognitionId = MybatisPlusIdGenerator.nextId();
        var urlSource = command.urlInput() == null ? null : urlSources.capture(command.context().tenantId(),
                command.context().appId(), recognitionId, command.urlInput());
        OcrRecognition recognition = new OcrRecognition(recognitionId, command.context().tenantId(), command.context().appId(), null,
                command.fileCode(), command.recognitionType(), providerCode, key, null, "{}", null, null, now, null, now, 0L, urlSource, profile == null ? null : objectMapper.writeValueAsString(profile));
        repository.save(recognition);
        var payload = urlSource == null
                ? OcrRecognitionJobPayload.accepted(recognition.id(), recognition.fileCode(), recognition.recognitionType(), source, providerCode)
                : OcrRecognitionJobPayload.acceptedUrl(recognition.id(), recognition.recognitionType(), urlSource.digest(), providerCode);
        payload = payload.withExecutionProfileDigest(profile == null ? null : profile.digest());
        AsyncJob job = jobService.submit(new SubmitAsyncJobCommand(
                command.context().tenantId(), command.context().appId(), OcrAsyncJobHandler.JOB_TYPE,
                "ocr_recognition", recognition.id().toString(), payload.toMap(), maxAttempts, key,
                AsyncJobTriggerMode.THREAD, 0, timeout
        ), new io.saasforge.asynctask.core.AsyncJobRequester(
                command.context().actor().actorType(), command.context().actor().actorId()));
        repository.save(recognition.withAsyncJobId(job.jobId(), now));
        provider.pinAcceptedNativeJob(new io.saasforge.ocr.port.OcrNativeCredentials.AcceptedJob(
                recognition.tenantId(), recognition.sourceAppId(), recognition.id(), job.jobId(), recognition.recognitionType()));
        log.info("ocrRecognitionSubmitted tenantId={} sourceAppId={} recognitionId={} asyncJobId={} recognitionType={} jobStatus={} traceId={}",
                command.context().tenantId(), command.context().appId(), recognition.id(), job.jobId(),
                recognition.recognitionType(), job.status(), command.context().traceId());
        return new OcrRecognitionSubmitResult(recognition.id(), job.jobId(), job.status(), false);
    }

    private OcrRecognitionSubmitResult reuse(SubmitOcrRecognitionCommand command, String key, OcrRecognition recognition) {
        if (!sameSource(command, recognition) || recognition.recognitionType() != command.recognitionType()) {
            throw new IllegalArgumentException("idempotencyKey is already used by another OCR request");
        }
        if (recognition.asyncJobId() == null) throw new IllegalStateException("OCR submission has no linked task");
        var job = jobService.findByIdempotencyKey(ExecutionScope.APP, command.context().tenantId(), command.context().appId(), key)
                .orElseThrow(() -> new IllegalStateException("OCR submission task is unavailable"));
        if (!job.jobId().equals(recognition.asyncJobId()) || !OcrAsyncJobHandler.JOB_TYPE.equals(job.jobType())
                || !"ocr_recognition".equals(job.bizType()) || !recognition.id().toString().equals(job.bizId())) {
            throw new IllegalStateException("OCR submission task does not match its recognition");
        }
        var payload = OcrRecognitionJobPayload.from(job.payload());
        if (!payload.recognitionId().equals(recognition.id()) || !Objects.equals(payload.fileCode(), recognition.fileCode())
                || payload.urlSource() != (recognition.urlSource() != null)
                || (payload.urlSource() && !payload.sourceDigest().equals(recognition.urlSource().digest()))
                || payload.recognitionType() != recognition.recognitionType()) {
            throw new IllegalStateException("OCR submission payload does not match its recognition");
        }
        var acceptedProfile = persistedProfile(recognition);
        if (!Objects.equals(payload.executionProfileDigest(), acceptedProfile == null ? null : acceptedProfile.digest())
                || command.executionProfile() != null && (acceptedProfile == null
                    || !command.executionProfile().code().equals(acceptedProfile.code())
                    || !command.executionProfile().version().equals(acceptedProfile.version()))) {
            throw new IllegalArgumentException("idempotencyKey is already used by another OCR execution profile");
        }
        String acceptedProviderCode = freezeProviderCode(recognition, payload.providerCode());
        if (command.providerCode() != null && !command.providerCode().equals(acceptedProviderCode)) {
            throw new IllegalArgumentException("idempotencyKey is already used by another OCR request");
        }
        if (payload.urlSource()) {
            if (job.requestedBy() == null || job.requestedBy().actorType() != command.context().actor().actorType()
                    || !Objects.equals(job.requestedBy().actorId(), command.context().actor().actorId())) {
                throw new OcrCapabilityException("OCR_URL_ACCESS_DENIED", "OCR URL task belongs to another requester", false);
            }
        } else {
            var source = requireFiles().describeProcessingSource(command.context(), command.fileCode(),
                    OcrRecognitionJobPayload.ALLOWED_CONTENT_TYPES, payload.sourceBindingId());
            if (!source.binding().equals(payload.sourceBinding())) {
                throw new IllegalStateException("OCR submission source binding has changed");
            }
        }
        return new OcrRecognitionSubmitResult(recognition.id(), job.jobId(), job.status(), true);
    }

    public void requireRecognitionForProcessing(Long tenantId, Long sourceAppId, Long recognitionId,
            Long asyncJobId, String fileCode, io.saasforge.ocr.domain.OcrRecognitionType type) {
        recognitionForProcessing(tenantId, sourceAppId, recognitionId, asyncJobId, fileCode, type);
    }

    private OcrRecognition recognitionForProcessing(Long tenantId, Long sourceAppId, Long recognitionId,
            Long asyncJobId, String fileCode, io.saasforge.ocr.domain.OcrRecognitionType type) {
        OcrRecognition current = repository.findById(tenantId, sourceAppId, recognitionId)
                .orElseThrow(() -> new IllegalArgumentException("OCR recognition not found"));
        if (current.urlSource() != null || !Objects.equals(current.asyncJobId(), asyncJobId) || !Objects.equals(current.fileCode(), fileCode)
                || current.recognitionType() != type) {
            throw new IllegalArgumentException("OCR job does not match its recognition");
        }
        return current;
    }

    public SynchronousOcrCommand urlCommandForProcessing(Long tenantId, Long sourceAppId, Long recognitionId,
            Long asyncJobId, io.saasforge.ocr.domain.OcrRecognitionType type, String sourceDigest,
            String payloadProviderCode) {
        return transactions.execute(status -> {
            OcrRecognition current = repository.findById(tenantId, sourceAppId, recognitionId)
                    .orElseThrow(() -> new IllegalArgumentException("OCR recognition not found"));
            repository.lockSubmission(tenantId, sourceAppId, current.idempotencyKey());
            current = repository.findById(tenantId, sourceAppId, recognitionId).orElseThrow();
            if (current.urlSource() == null || !Objects.equals(current.asyncJobId(), asyncJobId)
                    || current.recognitionType() != type || !current.urlSource().digest().equals(sourceDigest)
                    || payloadProviderCode == null) {
                throw new IllegalArgumentException("OCR URL job does not match its recognition");
            }
            String provider = freezeProviderCode(current, payloadProviderCode);
            providers.require(provider);
            var input = urlSources.restore(tenantId, sourceAppId, recognitionId, current.urlSource());
            return new SynchronousOcrCommand(type, input.url(), input.filename(), input.contentType(),
                    input.imageWidth(), input.imageHeight(), provider, profiles.requireFrozen(sourceAppId, persistedProfile(current)));
        });
    }

    private boolean sameSource(SubmitOcrRecognitionCommand command, OcrRecognition recognition) {
        if (command.urlInput() != null) {
            return recognition.urlSource() != null && command.urlInput().digest().equals(recognition.urlSource().digest());
        }
        return recognition.urlSource() == null && Objects.equals(recognition.fileCode(), command.fileCode());
    }

    private FileApplicationService requireFiles() {
        if (files == null) {
            throw new OcrCapabilityException("OCR_FILE_SERVICE_UNAVAILABLE", "OCR file processing is unavailable", false);
        }
        return files;
    }

    private String submissionKey(SubmitOcrRecognitionCommand command) {
        if (command.idempotencyKey() != null && !command.idempotencyKey().isBlank()) return command.idempotencyKey();
        String source = command.urlInput() == null ? command.fileCode()
                : "url:" + command.context().actor().actorType() + ":" + command.context().actor().actorId()
                        + ":" + command.urlInput().digest();
        return "ocr:%s:%s".formatted(source, command.recognitionType())
                + (command.providerCode() == null ? "" : ":" + command.providerCode())
                + (command.executionProfile() == null ? "" : ":profile:" + command.executionProfile().code() + ":" + command.executionProfile().version());
    }

    public String providerCodeForProcessing(Long tenantId, Long sourceAppId, Long recognitionId,
            Long asyncJobId, String fileCode, io.saasforge.ocr.domain.OcrRecognitionType type,
            String payloadProviderCode) {
        return transactions.execute(status -> {
            OcrRecognition current = recognitionForProcessing(tenantId, sourceAppId, recognitionId, asyncJobId, fileCode, type);
            repository.lockSubmission(tenantId, sourceAppId, current.idempotencyKey());
            current = recognitionForProcessing(tenantId, sourceAppId, recognitionId, asyncJobId, fileCode, type);
            String providerCode = freezeProviderCode(current, payloadProviderCode);
            providers.require(providerCode);
            return providerCode;
        });
    }

    private String freezeProviderCode(OcrRecognition recognition, String payloadProviderCode) {
        String providerCode = recognition.providerCode() == null ? null : OcrProviderRegistry.canonicalCode(recognition.providerCode());
        if (payloadProviderCode != null && !OcrProviderRegistry.canonicalCode(payloadProviderCode).equals(providerCode)) {
            throw new IllegalArgumentException("OCR job provider does not match its recognition");
        }
        if (providerCode == null) {
            providerCode = providers.uniqueProviderCode();
            repository.save(recognition.withProviderCode(providerCode, clock.instant()));
        }
        return providerCode;
    }

    public io.saasforge.ocr.domain.OcrExecutionProfile executionProfileForProcessing(Long tenantId, Long sourceAppId,
            Long recognitionId, Long asyncJobId, String payloadDigest) {
        var current = repository.findById(tenantId, sourceAppId, recognitionId)
                .orElseThrow(() -> new IllegalArgumentException("OCR recognition not found"));
        if (!Objects.equals(current.asyncJobId(), asyncJobId)) throw new IllegalArgumentException("OCR task does not match its recognition");
        var profile = persistedProfile(current);
        if (!Objects.equals(payloadDigest, profile == null ? null : profile.digest())) {
            throw new IllegalArgumentException("OCR task profile does not match its recognition");
        }
        return profiles.requireFrozen(sourceAppId, profile);
    }

    private io.saasforge.ocr.domain.OcrExecutionProfile persistedProfile(OcrRecognition current) {
        if (current.executionProfilePayload() == null) return null;
        try {
            var profile = objectMapper.readValue(current.executionProfilePayload(), io.saasforge.ocr.domain.OcrExecutionProfile.class);
            if (profile == null || !Objects.equals(current.sourceAppId(), profile.sourceAppId())
                    || !Objects.equals(OcrProviderRegistry.canonicalCode(current.providerCode()), profile.providerCode())) {
                throw new IllegalArgumentException("OCR persisted profile does not match its recognition");
            }
            return profile;
        } catch (JacksonException failure) {
            throw new IllegalArgumentException("OCR persisted execution profile is invalid");
        }
    }

    public java.util.Optional<OcrProviderResult> completedResultForJob(AsyncJob job, OcrRecognitionJobPayload payload) {
        var current = repository.findById(job.tenantId(), job.sourceAppId(), payload.recognitionId()).orElse(null);
        if (current == null || current.completedAt() == null) return java.util.Optional.empty();
        if (!Objects.equals(current.asyncJobId(), job.jobId()) || current.recognitionType() != payload.recognitionType()
                || !Objects.equals(current.fileCode(), payload.fileCode()) || payload.urlSource() != (current.urlSource() != null)
                || payload.urlSource() && !payload.sourceDigest().equals(current.urlSource().digest())
                || !Objects.equals(payload.providerCode(), current.providerCode())) return java.util.Optional.empty();
        var profile = persistedProfile(current);
        if (!Objects.equals(payload.executionProfileDigest(), profile == null ? null : profile.digest())) return java.util.Optional.empty();
        return java.util.Optional.of(objectMapper.readValue(current.resultPayload(), OcrProviderResult.class));
    }

    public void completeRecognition(Long tenantId, Long sourceAppId, Long recognitionId, String providerCode, OcrProviderResult result) {
        OcrRecognition current = repository.findById(tenantId, sourceAppId, recognitionId).orElseThrow(() -> new IllegalArgumentException("OCR recognition not found"));
        if (current.providerCode() == null || !OcrProviderRegistry.canonicalCode(current.providerCode())
                .equals(OcrProviderRegistry.canonicalCode(providerCode))) {
            throw new IllegalArgumentException("OCR provider does not match its recognition");
        }
        try {
            String payload = objectMapper.writeValueAsString(result);
            String summary = objectMapper.writeValueAsString(Map.of("fieldCount", result.fields().size(), "textBlockCount", result.textBlocks().size(), "tableCount", result.tables().size()));
            repository.save(current.completed(current.providerCode(), payload, summary, result.providerRequestId(), clock.instant()));
            log.info(
                    "ocrRecognitionCompleted tenantId={} recognitionId={} asyncJobId={} recognitionType={} providerCode={} fieldCount={} textBlockCount={} tableCount={}",
                    tenantId,
                    recognitionId,
                    current.asyncJobId(),
                    current.recognitionType(),
                    providerCode,
                    result.fields().size(),
                    result.textBlocks().size(),
                    result.tables().size()
            );
        } catch (JacksonException ex) { throw new IllegalStateException("failed to serialize OCR result", ex); }
    }
}
