package io.saasforge.externalautomation.adapter.asynctask;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobResult;
import io.saasforge.externalautomation.application.ExternalAutomationJobResultProcessor;
import io.saasforge.externalautomation.application.ExternalCollectionJobPayload;
import io.saasforge.externalautomation.port.ExternalAutomationExecutionResult;

import java.util.LinkedHashMap;
import java.util.Map;

@org.springframework.transaction.annotation.Transactional
public class ExternalCollectionJobResultProcessor implements ExternalAutomationJobResultProcessor {

    private final io.saasforge.externalautomation.port.ExternalAccountCredentialPort credentials;
    public ExternalCollectionJobResultProcessor(io.saasforge.externalautomation.port.ExternalAccountCredentialPort credentials) {this.credentials=java.util.Objects.requireNonNull(credentials);}
    @Override
    public String jobType() { return ExternalCollectionJobHandler.JOB_TYPE; }

    @Override
    public AsyncJobResult process(AsyncJob job, ExternalAutomationExecutionResult result) {
        var payload=ExternalCollectionJobPayload.from(job);
        if(payload.credentialRequired()) {
            var account=credentials.lockAccountAfterJob(job,payload.accountId());credentials.requireCurrentExecution(job);
            String unavailable = io.saasforge.externalautomation.application.ExternalCredentialResultGuard.unavailableReason(credentials, account);
            if (unavailable != null) return AsyncJobResult.permanentFailure(unavailable);
            if(!payload.identity().equals(credentials.current(account)) || !account.credentialAssociation().isVerifiedFor(payload.identity()))return AsyncJobResult.permanentFailure("EXTERNAL_CREDENTIAL_IDENTITY_SUPERSEDED");
            if(result.credentialIdentity()==null || !result.credentialIdentity().accountId().equals(account.accountId().toString()) || !result.credentialIdentity().identity().equals(payload.identity()))return AsyncJobResult.permanentFailure("EXTERNAL_RESULT_IDENTITY_MISMATCH");
        } else if(result.credentialIdentity()!=null) return AsyncJobResult.permanentFailure("EXTERNAL_RESULT_IDENTITY_UNEXPECTED");
        return switch (result.outcome()) {
            case SUCCEEDED, PARTIAL_SUCCEEDED, VERIFIED -> AsyncJobResult.success(successPayload(result));
            case CAPTCHA_REQUIRED -> AsyncJobResult.permanentFailure("CAPTCHA_REQUIRED", failurePayload(result));
            case MFA_REQUIRED -> AsyncJobResult.waitingForInput("external collection requires input", failurePayload(result));
            case RETRYABLE_FAILURE -> AsyncJobResult.failure(result.message() == null ? "external collection retryable failure" : result.message());
            case AUTHENTICATION_FAILED -> AsyncJobResult.permanentFailure("EXTERNAL_AUTHENTICATION_FAILED", failurePayload(result));
            case PERMANENT_FAILURE, MANUAL_REQUIRED -> AsyncJobResult.permanentFailure(
                    result.message() == null ? result.outcome().name() : result.message(), failurePayload(result));
        };
    }

    private static Map<String, Object> successPayload(ExternalAutomationExecutionResult result) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("outcome", result.outcome().name());
        payload.put("summary", result.summary());
        put(payload, "siteCode", result.siteCode()); put(payload, "operationCode", result.operationCode());
        put(payload, "operationVersion", result.operationVersion()); put(payload, "schemaVersion", result.schemaVersion());
        payload.put("data", result.data()); payload.put("artifacts", result.artifacts()); payload.put("warnings", result.warnings());
        return payload;
    }
    private static Map<String, Object> failurePayload(ExternalAutomationExecutionResult result) {
        Map<String, Object> payload = new LinkedHashMap<>(); payload.put("outcome", result.outcome().name()); payload.put("summary", result.summary());
        put(payload, "message", result.message()); return payload;
    }
    private static void put(Map<String, Object> payload, String key, Object value) { if (value != null) payload.put(key, value); }
}
