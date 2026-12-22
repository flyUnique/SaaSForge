package io.saasforge.asynctask.core;

import java.util.Objects;

public final class AsyncJobWritebackException extends RuntimeException {

    private final AsyncJobWritebackFailure failure;

    public AsyncJobWritebackException(AsyncJobWritebackFailure failure, String message) {
        super(message);
        this.failure = Objects.requireNonNull(failure, "failure must not be null");
    }

    public AsyncJobWritebackFailure failure() {
        return failure;
    }
}
