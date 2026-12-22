package io.saasforge.esign.port;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.security.SecurityContext;

import java.time.Instant;
import java.util.Objects;

/** Original eSign business execution supplied by the service that owns it, then checked against live state. */
public sealed interface EsignProviderExecution permits EsignProviderExecution.FlowJob,
        EsignProviderExecution.DocumentJob, EsignProviderExecution.Cancellation {

    record JobClaim(Long tenantId, Long sourceAppId, Long jobId, int attempt, Instant deadline) {

        public static JobClaim from(AsyncJob job) {
            return new JobClaim(job.tenantId(), job.sourceAppId(), job.jobId(), job.attempts(), job.timeoutAt());
        }
    }

    enum FlowOperation { PREPARE, ARCHIVE }

    record FlowJob(JobClaim claim, Long flowId, FlowOperation operation) implements EsignProviderExecution {
        public FlowJob {
            Objects.requireNonNull(claim);
            Objects.requireNonNull(flowId);
            Objects.requireNonNull(operation);
        }
    }

    record DocumentJob(JobClaim claim) implements EsignProviderExecution {
        public DocumentJob {
            Objects.requireNonNull(claim);
        }
    }

    record Cancellation(SecurityContext actor, Long flowId) implements EsignProviderExecution {
        public Cancellation {
            Objects.requireNonNull(actor);
            Objects.requireNonNull(flowId);
        }

        @Override
        public String toString() {
            return "EsignCancellation[flowId=" + flowId + ", actor=<redacted>]";
        }
    }
}
