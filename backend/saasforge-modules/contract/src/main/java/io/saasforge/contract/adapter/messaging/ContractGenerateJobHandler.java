package io.saasforge.contract.adapter.messaging;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobResult;
import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.asynctask.port.AsyncJobHandler;
import io.saasforge.contract.application.ContractException;
import io.saasforge.contract.application.ContractGenerationApplicationService;
import io.saasforge.contract.application.ContractGenerationApplicationService.PreparedGeneratedContract;
import io.saasforge.contract.application.ContractInstanceView;
import io.saasforge.contract.application.ContractSigningApplicationService;
import io.saasforge.contract.port.FormalContractSourceProof;
import io.saasforge.contract.domain.ContractInstanceStatus;
import io.saasforge.security.AppContext;
import io.saasforge.security.AppContextResolver;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;

import java.util.Map;
import java.util.Objects;
import java.util.Set;

public final class ContractGenerateJobHandler implements AsyncJobHandler {

    public static final String JOB_TYPE = "contract_generate";
    public static final String BIZ_TYPE = "CONTRACT_INSTANCE";
    private static final String INVALID_JOB = "CONTRACT_INSTANCE_INVALID";
    private static final String UNKNOWN_FAILURE = "CONTRACT_PDF_CONVERSION_FAILED";
    private static final Set<String> RETRYABLE_CODES = Set.of(
            "CONTRACT_PDF_CONVERSION_UNAVAILABLE",
            "CONTRACT_PDF_CONVERSION_FAILED",
            "CONTRACT_PDF_CONVERSION_TIMEOUT"
    );

    private final ContractGenerationApplicationService generationService;
    private final ContractSigningApplicationService signingService;
    private final AppContextResolver appContextResolver;

    public ContractGenerateJobHandler(
            ContractGenerationApplicationService generationService,
            ContractSigningApplicationService signingService,
            AppContextResolver appContextResolver
    ) {
        this.generationService = Objects.requireNonNull(generationService, "generationService");
        this.signingService = Objects.requireNonNull(signingService, "signingService");
        this.appContextResolver = Objects.requireNonNull(appContextResolver, "appContextResolver");
    }

    @Override
    public String jobType() {
        return JOB_TYPE;
    }

    @Override
    public AsyncJobResult handle(AsyncJob job) {
        if (job == null) {
            return AsyncJobResult.permanentFailure(INVALID_JOB);
        }
        try {
            AsyncJob requiredJob = job;
            Long instanceId = validateJob(requiredJob);
            boolean startSigning = startSigning(requiredJob);
            SecurityContext context = systemContext(requiredJob);
            var attempt = new FormalContractSourceProof.Attempt(
                    requiredJob.jobId(), requiredJob.attempts(), requiredJob.startedAt());
            PreparedGeneratedContract prepared = generationService.preparePdf(context, instanceId, attempt);
            ContractInstanceView result = generationService.markGenerated(context, prepared);
            if (startSigning && result.status() == ContractInstanceStatus.GENERATED) {
                result = signingService.startSigningFromGeneration(context, result.id(), result.versionNo(), attempt);
            }
            return AsyncJobResult.success(Map.of(
                    "contractInstanceId", result.id().toString(),
                    "generatedFileCode", result.generatedFileCode(),
                    "startSigning", startSigning
            ));
        } catch (ContractException exception) {
            String code = exception.errorCode();
            return RETRYABLE_CODES.contains(code)
                    ? AsyncJobResult.failure(code)
                    : AsyncJobResult.permanentFailure(code);
        } catch (RuntimeException exception) {
            return AsyncJobResult.failure(UNKNOWN_FAILURE);
        }
    }

    private static Long validateJob(AsyncJob job) {
        if (!positive(job.tenantId())
                || !positive(job.sourceAppId())
                || !positive(job.jobId())
                || job.attempts() < 1
                || job.startedAt() == null
                || job.status() != AsyncJobStatus.RUNNING
                || !JOB_TYPE.equals(job.jobType())
                || !BIZ_TYPE.equals(job.bizType())) {
            throw ContractException.instanceInvalid("contract generation job identity is invalid");
        }
        Object payloadId = job.payload().get("contractInstanceId");
        if (!(payloadId instanceof String text)
                || !text.matches("[1-9][0-9]*")
                || !text.equals(job.bizId())) {
            throw ContractException.instanceInvalid("contract generation job identity is invalid");
        }
        try {
            Long instanceId = Long.valueOf(text);
            if (!positive(instanceId)) {
                throw ContractException.instanceInvalid("contract generation job identity is invalid");
            }
            return instanceId;
        } catch (NumberFormatException exception) {
            throw ContractException.instanceInvalid("contract generation job identity is invalid");
        }
    }

    private static boolean startSigning(AsyncJob job) {
        Object value = job.payload().get("startSigning");
        if (!(value instanceof Boolean flag)) {
            throw ContractException.instanceInvalid("contract generation job payload is invalid");
        }
        return flag;
    }

    private static boolean positive(Long value) {
        return value != null && value > 0;
    }

    private SecurityContext systemContext(AsyncJob job) {
        return SecurityContext.systemExecution(
                new TenantContext(job.tenantId(), "tenant-" + job.tenantId(), "PLATFORM",
                        "Tenant " + job.tenantId(), 0L),
                appContext(job.sourceAppId()),
                job.traceId(),
                "async_job:" + job.jobId()
        );
    }

    private AppContext appContext(Long appId) {
        return appContextResolver.requireAppContext(appId);
    }
}
