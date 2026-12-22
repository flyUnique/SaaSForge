package io.saasforge.app.credential.http;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.credential.core.model.CredentialUseContext;

/** App-owned bridge; capability modules never depend on notification or another business owner. */
public interface HttpExecutionOwnerPolicy {
    String jobType();
    void authorize(CredentialUseContext context,AsyncJob persistedJob);
}
