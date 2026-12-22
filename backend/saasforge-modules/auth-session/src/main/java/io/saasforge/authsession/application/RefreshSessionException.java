package io.saasforge.authsession.application;

public class RefreshSessionException extends RuntimeException {

    private final RefreshSessionFailure failure;

    public RefreshSessionException(RefreshSessionFailure failure, String message) {
        super(message);
        this.failure = failure;
    }

    public RefreshSessionFailure failure() {
        return failure;
    }
}
