package io.saasforge.asynctask.core;

public enum AsyncJobWritebackFailure {
    UNAUTHORIZED,
    FORBIDDEN,
    DIGEST_CONFLICT,
    GONE,
    CALLBACK_NOT_READY,
    STATE_CONFLICT,
    HANDLER_NOT_FOUND
}
