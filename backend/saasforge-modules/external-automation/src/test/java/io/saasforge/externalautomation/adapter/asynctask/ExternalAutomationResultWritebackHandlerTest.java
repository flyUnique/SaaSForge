package io.saasforge.externalautomation.adapter.asynctask;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.asynctask.core.AsyncJobWritebackCommand;
import io.saasforge.asynctask.core.AsyncJobWritebackContext;
import io.saasforge.asynctask.core.AsyncJobWritebackOperation;
import io.saasforge.asynctask.core.AsyncJobWritebackDecision;
import org.junit.jupiter.api.Test;
import java.time.Instant;
import java.util.Map;
import java.util.Set;
import static org.assertj.core.api.Assertions.assertThat;

class ExternalAutomationResultWritebackHandlerTest {
    @Test void completedV1EnvelopeUsesSameCollectionProcessorAndStoresOnlySafeEvidence() {
        AsyncJob job = AsyncJob.create(1L, 1L, 9L, ExternalCollectionJobHandler.JOB_TYPE, "collection-request", "request-1",
                Map.of("acceptanceVersion", 3, "siteCode", "mock", "operationCode", "catalog.lookup", "operationVersion", "v1", "operationType", "READ_COLLECTION", "credentialRequired", false, "parameters", Map.of(), "executionOptions", Map.of()),
                3, null, AsyncJobTriggerMode.SCHEDULED, 0, null, "trace", Instant.EPOCH);
        AsyncJobWritebackContext context = new AsyncJobWritebackContext(1L, 1L, 9L, 1, "invoke-1", Set.of(AsyncJobWritebackOperation.RESULT), Instant.EPOCH, Instant.EPOCH.plusSeconds(60), "k");
        AsyncJobWritebackDecision decision = new ExternalCollectionResultWritebackHandler(new ExternalCollectionJobResultProcessor(org.mockito.Mockito.mock(io.saasforge.externalautomation.port.ExternalAccountCredentialPort.class)), new tools.jackson.databind.json.JsonMapper()).handle(job,
                new AsyncJobWritebackCommand(context, Map.of("resultPayload", Map.of("schemaVersion", "v1", "executionStatus", "COMPLETED", "runtimeRequestId", "runtime-1", "result", Map.of("outcome", "SUCCEEDED", "summary", "safe", "data", Map.of(), "checkpoint", "secret"))), "digest", Instant.EPOCH));
        assertThat(decision.jobResult().succeeded()).isTrue();
        assertThat(decision.safeEvidence()).containsEntry("runtimeRequestId", "runtime-1").doesNotContainKey("checkpoint").doesNotContainKey("credentialLease");
    }
    @Test void failedEnvelopeMustEchoAcceptedIdentityAndPassThroughTheBusinessProcessor() {
        var processor = org.mockito.Mockito.mock(io.saasforge.externalautomation.application.ExternalAutomationJobResultProcessor.class);
        org.mockito.Mockito.when(processor.jobType()).thenReturn(ExternalAccountVerifyJobHandler.JOB_TYPE);
        org.mockito.Mockito.when(processor.process(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any()))
                .thenReturn(io.saasforge.asynctask.core.AsyncJobResult.permanentFailure("checked"));
        var handler = new ExternalAccountVerifyResultWritebackHandler(processor, new tools.jackson.databind.json.JsonMapper());
        var identity = io.saasforge.externalautomation.testsupport.TestManagedCredentials.identity();
        var job = AsyncJob.create(1L, 1L, 9L, ExternalAccountVerifyJobHandler.JOB_TYPE, "external-site-account", "2001",
                new io.saasforge.externalautomation.application.ExternalAccountVerificationJobPayload(2001L, identity).toMap(),
                3, Instant.EPOCH);
        var context = new AsyncJobWritebackContext(1L, 1L, 9L, 1, "invoke-1", Set.of(AsyncJobWritebackOperation.RESULT),
                Instant.EPOCH, Instant.EPOCH.plusSeconds(60), "k");
        var payload = new java.util.LinkedHashMap<String,Object>(Map.of("schemaVersion", "v1", "executionStatus", "FAILED",
                "runtimeRequestId", "runtime-1", "retryable", false, "safeErrorSummary", "safe failure"));
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> handler.handle(job,
                new AsyncJobWritebackCommand(context, Map.of("resultPayload", payload), "digest", Instant.EPOCH)))
                .isInstanceOf(IllegalArgumentException.class);
        org.mockito.Mockito.verify(processor, org.mockito.Mockito.never()).process(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any());
        payload.put("credential_identity", Map.of("account_id", "2001", "credential_id", "41", "material_version", "1", "account_binding_generation", "1"));
        assertThat(handler.handle(job, new AsyncJobWritebackCommand(context, Map.of("resultPayload", payload), "digest", Instant.EPOCH))
                .jobResult().errorMessage()).isEqualTo("checked");
        var result = org.mockito.ArgumentCaptor.forClass(io.saasforge.externalautomation.port.ExternalAutomationExecutionResult.class);
        org.mockito.Mockito.verify(processor).process(org.mockito.ArgumentMatchers.eq(job), result.capture());
        assertThat(result.getValue().credentialIdentity().identity()).isEqualTo(identity);
    }

}
