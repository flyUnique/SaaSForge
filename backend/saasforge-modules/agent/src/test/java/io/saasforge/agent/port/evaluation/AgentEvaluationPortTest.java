package io.saasforge.agent.port.evaluation;

import io.saasforge.metadata.MetadataOwner;
import io.saasforge.security.AppContext;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AgentEvaluationPortTest {

    @Test
    void rejectsCrossAppAndCrossTenantRequestsForEveryExternalOperation() {
        var release = release(MetadataOwner.tenant(22L, 11L));
        for (SecurityContext context : new SecurityContext[]{context(23L, 11L), context(22L, 12L)}) {
            assertThatThrownBy(() -> new AgentEvaluationPort.SubmitRequest(
                    context, release, "dataset/customer-support:v3", "submission-1"))
                    .isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> new AgentEvaluationPort.QueryRequest(
                    context, release, "submission-1", "job/provider-id"))
                    .isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> new AgentEvaluationPort.CancelRequest(
                    context, release, "submission-1", "job/provider-id", "cancel-1"))
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test
    void retainsOpaqueExternalReferencesAndExactReleaseIdentity() {
        var release = release(MetadataOwner.app(22L));
        var request = new AgentEvaluationPort.SubmitRequest(
                context(22L, 11L), release, "provider:dataset/alpha#v2", "submit:opaque-key");

        assertThat(request.datasetReference()).isEqualTo("provider:dataset/alpha#v2");
        assertThat(request.idempotencyKey()).isEqualTo("submit:opaque-key");
        assertThat(request.release().releaseId()).isEqualTo(101L);
        assertThat(request.release().releaseNo()).isEqualTo(3);
        assertThat(request.release().contentHash()).isEqualTo("a".repeat(64));
    }

    @Test
    void unknownSubmissionCanBeReconciledByItsOriginalKeyWithoutAnotherSubmission() {
        var result = new AgentEvaluationPort.JobResult(null, AgentEvaluationPort.Status.UNKNOWN, null, "TIMEOUT");
        var query = new AgentEvaluationPort.QueryRequest(
                context(22L, 11L), release(MetadataOwner.tenant(22L, 11L)), "submission-1", null);

        assertThat(result.status()).isEqualTo(AgentEvaluationPort.Status.UNKNOWN);
        assertThat(result.jobReference()).isNull();
        assertThat(query.submissionKey()).isEqualTo("submission-1");
        assertThat(query.jobReference()).isNull();
        assertThatThrownBy(() -> new AgentEvaluationPort.JobResult(
                null, AgentEvaluationPort.Status.UNKNOWN, null, null))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void successRequiresAnExternalJobAndResultReference() {
        assertThatThrownBy(() -> new AgentEvaluationPort.JobResult(
                "job-1", AgentEvaluationPort.Status.SUCCEEDED, null, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new AgentEvaluationPort.JobResult(
                null, AgentEvaluationPort.Status.SUCCEEDED, "result-1", null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new AgentEvaluationPort.JobResult(
                "job-1", AgentEvaluationPort.Status.UNKNOWN, "result-1", "TIMEOUT"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new AgentEvaluationPort.JobResult(
                "job-1", AgentEvaluationPort.Status.SUCCEEDED, "result-1", "TIMEOUT"))
                .isInstanceOf(IllegalArgumentException.class);

        var result = new AgentEvaluationPort.JobResult(
                "job-1", AgentEvaluationPort.Status.SUCCEEDED, "result-1", null);
        assertThat(result.resultReference()).isEqualTo("result-1");
    }

    @Test
    void rejectsIncompleteReleaseAndMutationIdentity() {
        assertThatThrownBy(() -> release(MetadataOwner.global()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new AgentEvaluationPort.ReleaseReference(
                MetadataOwner.app(22L), 100L, 101L, 0, "a".repeat(64)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new AgentEvaluationPort.ReleaseReference(
                MetadataOwner.app(22L), 100L, 101L, 1, "not-an-exact-content-hash"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new AgentEvaluationPort.SubmitRequest(
                context(22L, 11L), release(MetadataOwner.app(22L)), "dataset-1", " "))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new AgentEvaluationPort.CancelRequest(
                context(22L, 11L), release(MetadataOwner.app(22L)), "submission-1", null, "cancel-1"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsUnsafeDiagnosticCodesFromExternalResponses() {
        for (String code : new String[]{"", " ", "TIMEOUT\n", "AUTH DENIED", "A".repeat(101), "secret/token"}) {
            assertThatThrownBy(() -> new AgentEvaluationPort.JobResult(
                    null, AgentEvaluationPort.Status.UNKNOWN, null, code))
                    .isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> new AgentEvaluationPort.JobResult(
                    "job-1", AgentEvaluationPort.Status.FAILED, null, code))
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test
    void diagnosticsDoNotExposeContextOrOpaqueExternalReferences() {
        var context = context(22L, 11L);
        var release = release(MetadataOwner.app(22L));
        Object[] values = {
                new AgentEvaluationPort.SubmitRequest(context, release, "private-dataset", "private-key"),
                new AgentEvaluationPort.QueryRequest(context, release, "private-key", "private-job"),
                new AgentEvaluationPort.CancelRequest(context, release, "private-key", "private-job", "private-cancel"),
                new AgentEvaluationPort.JobResult("private-job", AgentEvaluationPort.Status.SUCCEEDED, "private-result", null)
        };
        for (Object value : values) {
            assertThat(value.toString()).doesNotContain("private-", "SecurityContext", "trace-evaluation");
        }
    }

    private static AgentEvaluationPort.ReleaseReference release(MetadataOwner owner) {
        return new AgentEvaluationPort.ReleaseReference(owner, 100L, 101L, 3, "a".repeat(64));
    }

    private static SecurityContext context(Long appId, Long tenantId) {
        return SecurityContext.systemExecution(
                new TenantContext(tenantId, "tenant", "BUSINESS", "Tenant", 0L),
                new AppContext(appId, "application", "Application", 0L),
                "trace-evaluation", "external-evaluation-contract-test");
    }
}
