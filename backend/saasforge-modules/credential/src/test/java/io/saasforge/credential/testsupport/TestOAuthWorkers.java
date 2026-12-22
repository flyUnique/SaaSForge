package io.saasforge.credential.testsupport;

import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.credential.core.model.CredentialUseContext;
import io.saasforge.credential.core.oauth.model.OAuthTokenOperation;
import io.saasforge.credential.port.oauth.OAuthExecutionContextPort;
import java.util.function.Function;

/** Core tests supply explicit synthetic Worker authority; application tests use actual persisted AsyncJobs. */
public final class TestOAuthWorkers {
    private TestOAuthWorkers() { }
    public static OAuthExecutionContextPort authority(Function<OAuthTokenOperation, CredentialUseContext> restore) {
        return authority(restore, () -> true);
    }
    public static OAuthExecutionContextPort authority(Function<OAuthTokenOperation, CredentialUseContext> restore, java.util.function.BooleanSupplier running) {
        return new OAuthExecutionContextPort() {
            @Override public CredentialUseContext restore(OAuthTokenOperation operation) { return restore.apply(operation); }
            @Override public void requireRunningJob(CredentialScope scope, Long operationId, Long jobId, int attempt) {
                if (!running.getAsBoolean() || !operationId.equals(jobId) || attempt != 1) throw new IllegalArgumentException("OAUTH_TEST_JOB_INVALID");
            }
            @Override public void requireTerminatedJob(CredentialScope scope, Long operationId, Long jobId, int attempt) {
                requireRunningJob(scope, operationId, jobId, attempt);
            }
        };
    }
}
