package io.saasforge.httpclient.port;

import java.time.Instant;

/** Caller-owned durable send fence. Implementations must commit before returning. */
public interface HttpInvocationLifecycle {
    void beforeDispatch();

    /** Owners with a shared transaction can commit their fence together with the credential permit. */
    default void admitDispatch(Runnable credentialAdmission) {
        credentialAdmission.run();
        beforeDispatch();
    }

    default boolean retainResponseStatusOnBodyFailure() { return false; }

    /** Called by the bounded transport for a final status received within the effective deadline, before body reads. */
    default void responseHeadersReceived(int statusCode, Instant observedAt) { }

    /** Observes only a safe status code, including responses whose body exceeded the budget. */
    void responseReceived(int statusCode);

    static HttpInvocationLifecycle none() {
        return NoOp.INSTANCE;
    }

    enum NoOp implements HttpInvocationLifecycle {
        INSTANCE;
        @Override public void beforeDispatch() { }
        @Override public void responseReceived(int statusCode) { }
    }
}
