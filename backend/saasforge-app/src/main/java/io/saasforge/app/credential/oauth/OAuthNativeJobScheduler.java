package io.saasforge.app.credential.oauth;

import io.saasforge.asynctask.core.AsyncJobRequester;
import io.saasforge.asynctask.core.AsyncJobService;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.asynctask.core.SubmitAsyncJobCommand;
import io.saasforge.credential.core.oauth.model.OAuthTokenOperation;
import io.saasforge.credential.port.oauth.OAuthOperationJobPort;
import io.saasforge.security.PrincipalType;

import java.util.Map;

public final class OAuthNativeJobScheduler implements OAuthOperationJobPort {
    public static final String JOB_TYPE = "credential-oauth-operation";
    public static final String BIZ_TYPE = "credential_oauth_operation";
    private final AsyncJobService jobs;
    public OAuthNativeJobScheduler(AsyncJobService jobs) { this.jobs = java.util.Objects.requireNonNull(jobs); }
    @Override public void schedule(OAuthTokenOperation operation) {
        var requester = operation.requestedBy() == null ? AsyncJobRequester.system()
                : new AsyncJobRequester(PrincipalType.SYS_USER, operation.requestedBy());
        jobs.submitOrGetWithDeadline(new SubmitAsyncJobCommand(operation.scope().tenantId(), operation.scope().appId(), JOB_TYPE, BIZ_TYPE,
                operation.id().toString(), Map.of("operationId", operation.id().toString()), 1, idempotencyKey(operation.id()),
                AsyncJobTriggerMode.THREAD, 0, null), requester, operation.deadline());
    }
    public static String idempotencyKey(Long operationId) { return "credential-oauth:" + operationId; }
}
