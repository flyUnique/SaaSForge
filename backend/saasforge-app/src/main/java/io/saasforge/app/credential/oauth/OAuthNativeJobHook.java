package io.saasforge.app.credential.oauth;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.port.AsyncJobHook;
import io.saasforge.common.json.LongValueContract;
import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.credential.core.service.OAuthTokenService;

/** Native protocol facts, rather than generic Job failure, determine safe material recovery. */
public final class OAuthNativeJobHook implements AsyncJobHook {
    private final OAuthTokenService tokens;
    public OAuthNativeJobHook(OAuthTokenService tokens) { this.tokens = tokens; }
    @Override public void onFailed(AsyncJob job) { reconcile(job); }
    @Override public void onCancelled(AsyncJob job) { reconcile(job); }
    private void reconcile(AsyncJob job) {
        if (!OAuthNativeJobScheduler.JOB_TYPE.equals(job.jobType())) return;
        Long id = LongValueContract.positiveString(job.payload().get("operationId"), "operationId");
        tokens.jobTerminated(new CredentialScope(job.sourceAppId(), job.tenantId()), id, job.jobId(), job.attempts());
    }
}
