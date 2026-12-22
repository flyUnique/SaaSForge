package io.saasforge.asynctask.port;

import java.time.Instant;

import io.saasforge.asynctask.core.AsyncJobWritebackContext;

public interface AsyncJobWritebackTokenService {

    String issue(AsyncJobWritebackContext context);

    boolean supports(String token);

    /** Reuses routing classification only; verification must independently validate the credential. */
    default boolean supports(String token, AsyncJobWritebackTokenClassification classification) {
        return supports(token);
    }

    AsyncJobWritebackContext verify(String token, Instant now);
}
