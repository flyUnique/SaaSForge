package io.saasforge.externalautomation.adapter.asynctask;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobResult;
import io.saasforge.asynctask.core.AsyncJobWritebackCommand;
import io.saasforge.asynctask.core.AsyncJobWritebackContext;
import io.saasforge.asynctask.core.AsyncJobWritebackDecision;
import io.saasforge.asynctask.port.AsyncJobResultWritebackHandler;
import io.saasforge.externalautomation.application.ExternalAutomationJobResultProcessor;
import io.saasforge.externalautomation.port.ExternalAutomationExecutionResult;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

abstract class ExternalAutomationResultWritebackHandlerSupport implements AsyncJobResultWritebackHandler {
    private final ExternalAutomationJobResultProcessor processor; private final ObjectMapper objectMapper;
    ExternalAutomationResultWritebackHandlerSupport(ExternalAutomationJobResultProcessor processor, ObjectMapper objectMapper) { this.processor = Objects.requireNonNull(processor); this.objectMapper = Objects.requireNonNull(objectMapper); }
    @Override public final String jobType() { return processor.jobType(); }
    @Override public final String evidenceStepName(AsyncJobWritebackContext context) { return "writeback-cloud-function-" + context.attempt(); }
    @Override public final AsyncJobWritebackDecision handle(AsyncJob job, AsyncJobWritebackCommand command) {
        Map<String, Object> payload = requiredMap(command.rawResultPayload(), "resultPayload");
        if (!"v1".equals(payload.get("schemaVersion"))) throw new IllegalArgumentException("external automation result schemaVersion must be v1");
        String status = text(payload, "executionStatus");
        var identity = payload.get("credential_identity") == null ? null : objectMapper.convertValue(
                requiredMap(payload, "credential_identity"), io.saasforge.externalautomation.core.CredentialIdentityClaim.class);
        requireAcceptedIdentity(job, identity);
        AsyncJobResult result;
        if ("COMPLETED".equals(status)) {
            var completed = objectMapper.convertValue(requiredMap(payload, "result"), ExternalAutomationExecutionResult.class);
            if (!Objects.equals(identity, completed.credentialIdentity())) throw new IllegalArgumentException("external result identity must match its envelope");
            result = processor.process(job, completed);
        }
        else if ("FAILED".equals(status)) {
            if (!(payload.get("retryable") instanceof Boolean retryable)) throw new IllegalArgumentException("retryable is required");
            result = processor.process(job, new ExternalAutomationExecutionResult(retryable
                    ? io.saasforge.externalautomation.port.ExternalAutomationExecutionOutcome.RETRYABLE_FAILURE
                    : io.saasforge.externalautomation.port.ExternalAutomationExecutionOutcome.PERMANENT_FAILURE,
                    text(payload, "safeErrorSummary"), null, null, null, null, Map.of(), java.util.List.of(), java.util.List.of(),
                    null, text(payload, "safeErrorSummary"), identity));
        }
        else throw new IllegalArgumentException("external automation executionStatus is invalid");
        Map<String, Object> evidence = new LinkedHashMap<>(); evidence.put("invocationCode", command.context().invocationCode());
        evidence.put("runtimeRequestId", text(payload, "runtimeRequestId")); evidence.put("writtenBackAt", command.receivedAt().toString());
        return new AsyncJobWritebackDecision(result, evidence);
    }
    private static void requireAcceptedIdentity(AsyncJob job, io.saasforge.externalautomation.core.CredentialIdentityClaim claim) {
        Long accountId;
        io.saasforge.externalautomation.core.CredentialIdentity accepted;
        if (ExternalAccountVerifyJobHandler.JOB_TYPE.equals(job.jobType())) {
            var payload = io.saasforge.externalautomation.application.ExternalAccountVerificationJobPayload.from(job);
            accountId = payload.accountId(); accepted = payload.identity();
        } else {
            var payload = io.saasforge.externalautomation.application.ExternalCollectionJobPayload.from(job);
            accountId = payload.accountId(); accepted = payload.identity();
        }
        if (accountId == null ? claim != null : claim == null || !accountId.toString().equals(claim.accountId()) || !accepted.equals(claim.identity())) {
            throw new IllegalArgumentException("external result must echo the complete accepted credential identity");
        }
    }
    private static Map<String, Object> requiredMap(Map<String, Object> source, String key) { Object value = source.get(key); if (!(value instanceof Map<?, ?> map)) throw new IllegalArgumentException(key + " is required"); Map<String,Object> result = new LinkedHashMap<>(); map.forEach((k,v)->result.put(String.valueOf(k),v)); return result; }
    private static String text(Map<String,Object> source, String key) { Object value=source.get(key); if(value==null || String.valueOf(value).isBlank()) throw new IllegalArgumentException(key + " is required"); return String.valueOf(value); }
}
