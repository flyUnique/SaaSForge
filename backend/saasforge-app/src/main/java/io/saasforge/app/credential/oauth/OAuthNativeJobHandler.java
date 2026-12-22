package io.saasforge.app.credential.oauth;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobResult;
import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.asynctask.port.AsyncJobHandler;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.common.json.LongValueContract;
import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.credential.core.oauth.model.OAuthTokenOperation;
import io.saasforge.credential.core.service.OAuthTokenService;
import io.saasforge.credential.port.oauth.OAuthRepository;
import io.saasforge.security.ExecutionScope;

import java.time.Clock;
import java.util.Map;

/** Private protocol worker. Generic retries cannot cause a second native dispatch. */
public final class OAuthNativeJobHandler implements AsyncJobHandler {
    private final AsyncJobRepository jobs;
    private final OAuthRepository oauth;
    private final OAuthTokenService tokens;
    private final Clock clock;
    public OAuthNativeJobHandler(AsyncJobRepository jobs, OAuthRepository oauth, OAuthTokenService tokens, Clock clock) {
        this.jobs = jobs; this.oauth = oauth; this.tokens = tokens; this.clock = clock;
    }
    @Override public String jobType() { return OAuthNativeJobScheduler.JOB_TYPE; }
    @Override public AsyncJobResult handle(AsyncJob job) {
        CredentialScope scope;
        Long operationId;
        try {
            scope = new CredentialScope(job.sourceAppId(), job.tenantId());
            operationId = LongValueContract.positiveString(job.payload().get("operationId"), "operationId");
            var actual = jobs.findById(job.tenantId(), job.sourceAppId(), job.jobId()).orElseThrow();
            var association = jobs.findByIdempotencyKey(ExecutionScope.APP, job.tenantId(), job.sourceAppId(),
                    OAuthNativeJobScheduler.idempotencyKey(operationId)).orElseThrow();
            if (job.executionScope() != ExecutionScope.APP || actual.status() != AsyncJobStatus.RUNNING || actual.attempts() != job.attempts()
                    || !job.jobId().equals(association.jobId()) || !jobType().equals(actual.jobType())
                    || !OAuthNativeJobScheduler.BIZ_TYPE.equals(actual.bizType()) || !operationId.toString().equals(actual.bizId())
                    || !job.payload().equals(actual.payload()) || job.payload().size() != 1) throw new IllegalArgumentException();
        } catch (RuntimeException invalid) { return AsyncJobResult.permanentFailure("OAUTH_JOB_ASSOCIATION_INVALID"); }
        var operation = oauth.operation(scope, operationId, false).orElse(null);
        if (operation == null) return AsyncJobResult.rescheduleAtPreservingRetryBudget(clock.instant().plusMillis(100), Map.of());
        try {
            if (operation.state() == OAuthTokenOperation.State.PREPARED && operation.execution() == null && clock.instant().isBefore(operation.deadline())) {
                tokens.dispatchAndRecord(scope, operationId, job.jobId(), job.attempts());
                tokens.publish(scope, operationId);
            } else tokens.recover(scope, operationId);
        } catch (RuntimeException protocolFailure) {
            // Durable facts, rather than exception text or a job retry, determine the next action.
        }
        var current = oauth.operation(scope, operationId, false).orElseThrow();
        if (current.state() == OAuthTokenOperation.State.PUBLISHED) return AsyncJobResult.success(Map.of("operationId", operationId.toString()));
        if (current.active()) return AsyncJobResult.rescheduleAtPreservingRetryBudget(clock.instant().plusMillis(100), Map.of("operationId", operationId.toString()));
        return AsyncJobResult.permanentFailure("OAUTH_OPERATION_TERMINAL", Map.of("operationId", operationId.toString(), "state", current.state().name()));
    }
}
