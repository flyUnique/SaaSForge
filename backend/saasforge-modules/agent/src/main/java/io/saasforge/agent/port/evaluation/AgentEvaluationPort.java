package io.saasforge.agent.port.evaluation;

import io.saasforge.agent.core.support.AgentContracts;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.security.SecurityContext;

import java.util.Objects;
import java.util.Set;

/**
 * External evaluation service boundary. No implementation or local evaluation runtime is installed by default.
 * Adapters own datasets, execution, scoring and results, and must authorize every operation using the current
 * trusted context and the exact native release. External references are opaque strings, never local IDs or URLs
 * to fetch without authorization. These records are internal contracts, not HTTP request bodies.
 *
 * <p>Submission keys are scoped to the current App, tenant, actor and exact release. An adapter must reject a
 * reused key with different input. A timeout or uncertain remote effect must produce UNKNOWN; callers query
 * the original submission key to reconcile it and must not automatically resubmit it. Result references require
 * the same current authorization when resolved. Remote responses cannot establish App, tenant or actor identity.
 */
public interface AgentEvaluationPort {

    JobResult submit(SubmitRequest request);

    JobResult query(QueryRequest request);

    JobResult cancel(CancelRequest request);

    record ReleaseReference(
            MetadataOwner owner,
            Long definitionId,
            Long releaseId,
            int releaseNo,
            String contentHash
    ) {
        public ReleaseReference {
            Objects.requireNonNull(owner, "owner must not be null")
                    .requireSupported(Set.of(MetadataScope.APP, MetadataScope.TENANT));
            AgentContracts.requirePositiveId(definitionId, "definitionId");
            AgentContracts.requirePositiveId(releaseId, "releaseId");
            AgentContracts.requirePositive(releaseNo, "releaseNo");
            contentHash = AgentContracts.requireLowercaseHex64(contentHash, "contentHash");
        }
    }

    record SubmitRequest(
            SecurityContext securityContext,
            ReleaseReference release,
            String datasetReference,
            String idempotencyKey
    ) {
        public SubmitRequest {
            requireScope(securityContext, release);
            AgentContracts.requireNonBlank(datasetReference, "datasetReference");
            AgentContracts.requireNonBlank(idempotencyKey, "idempotencyKey");
        }

        @Override
        public String toString() {
            return "AgentEvaluationSubmitRequest[releaseId=" + release.releaseId() + "]";
        }
    }

    /** A job reference may be absent when the original submission has an unknown remote outcome. */
    record QueryRequest(
            SecurityContext securityContext,
            ReleaseReference release,
            String submissionKey,
            String jobReference
    ) {
        public QueryRequest {
            requireScope(securityContext, release);
            AgentContracts.requireNonBlank(submissionKey, "submissionKey");
            if (jobReference != null) {
                AgentContracts.requireNonBlank(jobReference, "jobReference");
            }
        }

        @Override
        public String toString() {
            return "AgentEvaluationQueryRequest[releaseId=" + release.releaseId() + "]";
        }
    }

    /** Cancellation uses a separate mutation key and never assumes that a requested cancellation succeeded. */
    record CancelRequest(
            SecurityContext securityContext,
            ReleaseReference release,
            String submissionKey,
            String jobReference,
            String idempotencyKey
    ) {
        public CancelRequest {
            requireScope(securityContext, release);
            AgentContracts.requireNonBlank(submissionKey, "submissionKey");
            AgentContracts.requireNonBlank(jobReference, "jobReference");
            AgentContracts.requireNonBlank(idempotencyKey, "idempotencyKey");
        }

        @Override
        public String toString() {
            return "AgentEvaluationCancelRequest[releaseId=" + release.releaseId() + "]";
        }
    }

    /** failureCode is a safe diagnostic code, never a credential, raw provider response or evaluation content. */
    record JobResult(String jobReference, Status status, String resultReference, String failureCode) {
        public JobResult {
            Objects.requireNonNull(status, "status must not be null");
            if (jobReference != null || (status != Status.UNKNOWN && status != Status.FAILED)) {
                AgentContracts.requireNonBlank(jobReference, "jobReference");
            }
            if (status == Status.SUCCEEDED) {
                AgentContracts.requireNonBlank(resultReference, "resultReference");
            } else if (resultReference != null) {
                throw new IllegalArgumentException("resultReference requires a successful evaluation");
            }
            if (status == Status.UNKNOWN || status == Status.FAILED) {
                String safeCode = AgentContracts.requireSafeCode(failureCode, "failureCode");
                if (!safeCode.equals(failureCode)) {
                    throw new IllegalArgumentException("failureCode must not contain whitespace");
                }
            } else if (failureCode != null) {
                throw new IllegalArgumentException("failureCode requires a failed or unknown outcome");
            }
        }

        @Override
        public String toString() {
            return "AgentEvaluationJobResult[status=" + status + ", failureCode=" + failureCode + "]";
        }
    }

    enum Status {
        QUEUED,
        RUNNING,
        SUCCEEDED,
        FAILED,
        CANCELLED,
        UNKNOWN
    }

    private static void requireScope(SecurityContext context, ReleaseReference release) {
        Objects.requireNonNull(context, "securityContext must not be null");
        Objects.requireNonNull(release, "release must not be null");
        MetadataOwner owner = release.owner();
        if (!owner.appId().equals(context.appId())
                || (owner.scope() == MetadataScope.TENANT && !owner.tenantId().equals(context.tenantId()))) {
            throw new IllegalArgumentException("evaluation release must belong to the current App and tenant");
        }
    }
}
