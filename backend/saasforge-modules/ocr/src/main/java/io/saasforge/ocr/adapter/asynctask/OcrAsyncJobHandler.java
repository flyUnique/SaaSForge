package io.saasforge.ocr.adapter.asynctask;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.security.ExecutionScope;
import io.saasforge.asynctask.core.AsyncJobResult;
import io.saasforge.asynctask.port.AsyncJobHandler;
import io.saasforge.file.application.CreateInternalFileProcessingUrlCommand;
import io.saasforge.file.application.FileApplicationService;
import io.saasforge.file.application.InternalFileExecutionContext;
import io.saasforge.file.application.InternalFileProcessingUrl;
import io.saasforge.security.AppContextResolver;
import io.saasforge.ocr.port.OcrProvider;
import io.saasforge.ocr.application.OcrApplicationService;
import io.saasforge.ocr.application.OcrFileStorageProof;
import io.saasforge.ocr.application.OcrRecognitionJobPayload;
import io.saasforge.ocr.application.OcrProviderRegistry;
import io.saasforge.ocr.application.OcrCapabilityException;
import io.saasforge.file.application.FileAccessDeniedException;
import io.saasforge.file.application.FileNotFoundException;
import io.saasforge.file.application.FileValidationException;

import java.util.Map;

public class OcrAsyncJobHandler implements AsyncJobHandler {
    public static final String JOB_TYPE = "ocr_recognition";
    public static final class Attempt implements io.saasforge.common.http.ProviderHttpCredentials.Attempt {
        private final AsyncJob job;
        private final Long recognitionId;
        private Attempt(AsyncJob job, Long recognitionId) { this.job = job; this.recognitionId = recognitionId; }
        public AsyncJob job() { return job; }
        public Long recognitionId() { return recognitionId; }
        @Override public Long sourceAppId() { return job.sourceAppId(); }
        @Override public Long tenantId() { return job.tenantId(); }
        @Override public java.time.Instant deadline() {
            return job.timeoutAt() == null ? java.time.Instant.MAX : job.timeoutAt();
        }
    }

    private final FileApplicationService files;
    private final OcrProviderRegistry providers;
    private final OcrApplicationService service;
    private final AppContextResolver appContextResolver;

    public OcrAsyncJobHandler(
            FileApplicationService files,
            OcrProvider provider,
            OcrApplicationService service,
            AppContextResolver appContextResolver
    ) {
        this(files, new OcrProviderRegistry(java.util.List.of(provider), provider.providerCode()), service, appContextResolver);
    }

    public OcrAsyncJobHandler(FileApplicationService files, OcrProviderRegistry providers,
            OcrApplicationService service, AppContextResolver appContextResolver) {
        this.files = files;
        this.providers = providers;
        this.service = service;
        this.appContextResolver = appContextResolver;
    }
    @Override public String jobType() { return JOB_TYPE; }
    @Override public AsyncJobResult handle(AsyncJob job) {
        try {
            var payload = OcrRecognitionJobPayload.from(job.payload());
            Long recognitionId = payload.recognitionId();
            String fileCode = payload.fileCode();
            var type = payload.recognitionType();
            if (job.executionScope() != ExecutionScope.APP || !"ocr_recognition".equals(job.bizType())
                    || !recognitionId.toString().equals(job.bizId())) {
                throw new IllegalArgumentException("OCR job requires its exact recognition business reference and App scope");
            }
            var completed = service.completedResultForJob(job, payload);
            if (completed.isPresent()) return success(recognitionId, payload.providerCode(), completed.orElseThrow());
            var profile = service.executionProfileForProcessing(job.tenantId(), job.sourceAppId(), recognitionId,
                    job.jobId(), payload.executionProfileDigest());
            var attempt = new Attempt(job, recognitionId);
            var provider = payload.providerCode() == null ? null : providers.require(payload.providerCode());
            var recovered = provider == null ? java.util.Optional.<io.saasforge.ocr.domain.OcrProviderResult>empty()
                    : provider.recoverNative(attempt, type, profile);
            if (recovered.isPresent()) {
                var result = recovered.orElseThrow();
                return publish(job, attempt, provider, type, profile, result);
            }
            if (payload.urlSource()) {
                appContextResolver.requireAppContext(job.sourceAppId());
                var command = service.urlCommandForProcessing(job.tenantId(), job.sourceAppId(), recognitionId,
                        job.jobId(), type, payload.sourceDigest(), payload.providerCode());
                var urlProvider = providers.require(command.providerCode());
                var result = urlProvider.recognize(new OcrProvider.OcrProviderRequest(
                        type, command.fileUrl(), command.filename(), command.contentType(), command.imageWidth(), command.imageHeight(), profile, attempt));
                return publish(job, attempt, urlProvider, type, profile, result);
            }
            String providerCode = service.providerCodeForProcessing(job.tenantId(), job.sourceAppId(), recognitionId,
                    job.jobId(), fileCode, type, payload.providerCode());
            provider = providers.require(providerCode);
            if (files == null) {
                throw new OcrCapabilityException("OCR_FILE_SERVICE_UNAVAILABLE", "OCR file processing is unavailable", false);
            }
            var storageProof = new OcrFileStorageProof(job.tenantId(), job.sourceAppId(), job.jobId(),
                    job.attempts(), job.startedAt(), recognitionId);
            InternalFileProcessingUrl file = files.createInternalProcessingUrl(
                    new CreateInternalFileProcessingUrlCommand(
                            job.tenantId(), fileCode, OcrFileStorageProof.PURPOSE,
                            OcrRecognitionJobPayload.ALLOWED_CONTENT_TYPES, payload.sourceBinding(), job.timeoutAt()
                    ),
                    new InternalFileExecutionContext(
                            appContextResolver.requireAppContext(job.sourceAppId()),
                            storageProof.reference(), storageProof
                    ), payload.sourceBindingId()
            );
            var result = provider.recognize(new OcrProvider.OcrProviderRequest(type, file.url(), file.filename(), file.contentType(), null, null, profile, attempt));
            return publish(job, attempt, provider, type, profile, result);
        } catch (io.saasforge.ocr.adapter.provider.ProviderException exception) {
            return exception.retryable() ? AsyncJobResult.failure(exception.errorCode())
                    : AsyncJobResult.permanentFailure(exception.errorCode());
        } catch (OcrCapabilityException exception) {
            return exception.retryable() ? AsyncJobResult.failure(exception.errorCode())
                    : AsyncJobResult.permanentFailure(exception.errorCode());
        } catch (FileAccessDeniedException exception) {
            return AsyncJobResult.permanentFailure("OCR_FILE_ACCESS_DENIED");
        } catch (FileNotFoundException exception) {
            return AsyncJobResult.permanentFailure("OCR_FILE_NOT_FOUND");
        } catch (FileValidationException exception) {
            return AsyncJobResult.permanentFailure("OCR_FILE_INVALID");
        } catch (IllegalArgumentException exception) {
            return AsyncJobResult.permanentFailure("OCR_JOB_CONTEXT_INVALID");
        } catch (RuntimeException ex) {
            return AsyncJobResult.failure("OCR_FAILED");
        }
    }

    private AsyncJobResult publish(AsyncJob job, Attempt attempt, OcrProvider provider,
            io.saasforge.ocr.domain.OcrRecognitionType type, io.saasforge.ocr.domain.OcrExecutionProfile profile,
            io.saasforge.ocr.domain.OcrProviderResult result) {
        String code = provider.providerCode();
        Runnable publish = () -> service.completeRecognition(job.tenantId(), job.sourceAppId(), attempt.recognitionId(), code, result);
        if (provider.requiresManagedCredentialProof()) provider.publishAcceptedNativeJob(attempt, type, profile, publish);
        else publish.run();
        return success(attempt.recognitionId(), code, result);
    }

    private AsyncJobResult success(Long recognitionId, String providerCode, io.saasforge.ocr.domain.OcrProviderResult result) {
        return AsyncJobResult.success(Map.of("recognitionId", recognitionId.toString(), "provider", providerCode,
                "providerRequestId", result.providerRequestId() == null ? "" : result.providerRequestId(),
                "fieldCount", result.fields().size(), "tableCount", result.tables().size()));
    }

}
