package io.saasforge.app.httpclient.config;

import io.saasforge.app.credential.security.CurrentCredentialUser;
import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.common.json.LongValueContract;
import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.httpclient.adapter.asynctask.HttpCallbackAsyncJobHandler;
import io.saasforge.security.ExecutionScope;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;

public final class HttpCallbackUserAuthority {
    private HttpCallbackUserAuthority() { }

    public static SecurityContext restore(CurrentCredentialUser users, AsyncJob job) {
        if (job.executionScope() != ExecutionScope.APP || job.status() != AsyncJobStatus.RUNNING
                || !HttpCallbackAsyncJobHandler.JOB_TYPE.equals(job.jobType())
                || !HttpCallbackAsyncJobHandler.BIZ_TYPE.equals(job.bizType())
                || job.requestedBy().actorType() != PrincipalType.SYS_USER
                || !job.bizId().equals(job.payload().get("profileId"))) {
            throw new IllegalArgumentException("HTTP_CALLBACK_EXECUTION_INVALID");
        }
        return users.restore(new CredentialScope(job.sourceAppId(), job.tenantId()), job.requestedBy().actorId(),
                LongValueContract.positiveString(job.payload().get("requesterSessionId"), "requesterSessionId"),
                "http-client:profile:write", "credential:material:use");
    }
}
