package io.saasforge.credential.port.oauth;

import io.saasforge.credential.core.model.CredentialUseContext;
import io.saasforge.credential.core.oauth.model.OAuthTokenOperation;

/** Restores registered App/tenant and the real native operation source, never a default App or fabricated user. */
public interface OAuthExecutionContextPort {
    CredentialUseContext restore(OAuthTokenOperation operation);
    /** Called in the owner's transaction; locks and verifies the current trusted physical Worker. */
    default void requireRunningJob(io.saasforge.credential.core.model.CredentialScope scope, Long operationId, Long jobId, int attempt) {
        throw new io.saasforge.credential.core.service.CredentialException(io.saasforge.error.ErrorType.FORBIDDEN, "OAUTH_JOB_AUTHORITY_UNAVAILABLE");
    }
    /** A terminal Job can coordinate facts, but cannot authorize another dispatch. */
    default void requireTerminatedJob(io.saasforge.credential.core.model.CredentialScope scope, Long operationId, Long jobId, int attempt) {
        throw new io.saasforge.credential.core.service.CredentialException(io.saasforge.error.ErrorType.FORBIDDEN, "OAUTH_JOB_AUTHORITY_UNAVAILABLE");
    }
}
