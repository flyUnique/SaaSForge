package io.saasforge.credential.port.oauth;

import io.saasforge.credential.core.oauth.model.OAuthTokenOperation;

/** Durable private job registration inside the operation transaction; payload contains only the operation ID. */
@FunctionalInterface
public interface OAuthOperationJobPort {
    void schedule(OAuthTokenOperation operation);
}
