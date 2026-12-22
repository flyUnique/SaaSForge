package io.saasforge.app.workflow.http;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobResult;
import io.saasforge.asynctask.port.AsyncJobHandler;
import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.common.persistence.DatabaseTimestampPrecision;
import io.saasforge.credential.core.service.CredentialException;
import io.saasforge.httpclient.core.model.HttpCallContext;
import io.saasforge.httpclient.core.model.HttpCallException;
import io.saasforge.httpclient.core.service.HttpInvocationService;
import io.saasforge.httpclient.port.HttpInvocationLifecycle;
import io.saasforge.security.SecurityContext;
import io.saasforge.workflow.port.WorkflowRuntimeTransactions;

import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicReference;

public final class WorkflowHttpJobHandler implements AsyncJobHandler {
    public static final String JOB_TYPE = "workflow-http";
    static final String SUCCEEDED = "SUCCEEDED";
    static final String HTTP_REJECTED = "HTTP_REJECTED";
    static final String NOT_SENT = "NOT_SENT";
    static final String UNKNOWN = "UNKNOWN";

    private final WorkflowHttpExecutionAuthority authority;
    private final WorkflowHttpJobStore bindings;
    private final WorkflowRuntimeTransactions transactions;
    private final HttpInvocationService invocations;
    private final Clock clock;

    WorkflowHttpJobHandler(WorkflowHttpExecutionAuthority authority, WorkflowHttpJobStore bindings,
            WorkflowRuntimeTransactions transactions, HttpInvocationService invocations, Clock clock) {
        this.authority = authority;
        this.bindings = bindings;
        this.transactions = transactions;
        this.invocations = invocations;
        this.clock = clock;
    }

    @Override public String jobType() { return JOB_TYPE; }

    @Override
    public AsyncJobResult handle(AsyncJob job) {
        transactions.requireNoTransaction();
        var key = WorkflowHttpExecutionAuthority.key(job);
        var witnessedStatus = new AtomicReference<Integer>();
        try {
            var admitted = transactions.required(() -> authority.lockActive(job, false));
            var user = admitted.user();
            var reference = "async-job:" + job.jobId();
            var system = SecurityContext.systemExecution(user.tenantContext(), user.appContext(), job.traceId(), reference);
            var response = invocations.invoke(new HttpCallContext(system, reference), admitted.request(),
                    admitted.binding().deadline(), new HttpInvocationLifecycle() {
                        @Override
                        public void admitDispatch(Runnable credentialAdmission) {
                            var refusal = transactions.required(() -> {
                                try {
                                    credentialAdmission.run();
                                } catch (CredentialException denied) {
                                    // Legacy tenant permits append the denial before returning it.
                                    // Commit that evidence while skipping the durable send fence.
                                    return denied;
                                }
                                beforeDispatch();
                                return null;
                            });
                            if (refusal != null) { throw refusal; }
                        }

                        @Override
                        public void beforeDispatch() {
                            var active = authority.lockActive(job, true);
                            if (!active.binding().equals(admitted.binding())
                                    || !bindings.dispatch(key, DatabaseTimestampPrecision.microseconds(clock.instant()))) {
                                throw WorkflowHttpExecutionAuthority.denied();
                            }
                        }

                        @Override public void responseReceived(int statusCode) { }
                        @Override public boolean retainResponseStatusOnBodyFailure() { return true; }

                        @Override
                        public void responseHeadersReceived(int statusCode, Instant observedAt) {
                            var observed = DatabaseTimestampPrecision.microseconds(observedAt);
                            if (transactions.required(() -> bindings.recordHeaders(admitted.binding(), statusCode, observed))) {
                                witnessedStatus.set(statusCode);
                            }
                        }
                    });
            if (!Objects.equals(witnessedStatus.get(), response.statusCode())) { return failure(UNKNOWN, null); }
            var accepted = successfulStatus(response.statusCode());
            var result = Map.<String, Object>of("statusCode", response.statusCode(), "durationMillis", response.durationMillis(),
                    "responseDigest", Sha256Digests.bytes(response.body()), "outcome", accepted ? SUCCEEDED : HTTP_REJECTED);
            return accepted ? AsyncJobResult.success(result) : AsyncJobResult.permanentFailure(HTTP_REJECTED, result);
        } catch (HttpCallException error) {
            return switch (error.outcome()) {
                case NOT_SENT -> failure(NOT_SENT, null);
                case RESPONSE_RECEIVED -> knownResponseWithoutBody(
                        Objects.equals(witnessedStatus.get(), error.statusCode()) ? error.statusCode() : null);
                case OUTCOME_UNKNOWN -> failure(UNKNOWN, null);
            };
        } catch (RuntimeException denied) {
            boolean dispatched = bindings.find(key).map(row -> row.dispatchedAt() != null).orElse(false);
            return failure(dispatched ? UNKNOWN : NOT_SENT, null);
        }
    }

    private static AsyncJobResult knownResponseWithoutBody(Integer statusCode) {
        if (statusCode == null) return failure(UNKNOWN, null);
        if (successfulStatus(statusCode)) {
            return AsyncJobResult.success(Map.of("outcome", SUCCEEDED, "statusCode", statusCode));
        }
        return failure(HTTP_REJECTED, statusCode);
    }

    static boolean successfulStatus(int statusCode) { return statusCode >= 200 && statusCode < 300; }

    private static AsyncJobResult failure(String outcome, Integer statusCode) {
        var safe = new LinkedHashMap<String, Object>();
        safe.put("outcome", outcome);
        if (statusCode != null) { safe.put("statusCode", statusCode); }
        return AsyncJobResult.permanentFailure(outcome, safe);
    }
}
