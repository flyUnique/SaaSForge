package io.saasforge.asynctask.core;

/** Identifies a rolled-back local completion so only Hook failure can enter normal task retry. */
public final class AsyncJobCompletionHookException extends RuntimeException {
    public AsyncJobCompletionHookException(RuntimeException cause) {
        super(cause.getMessage(), cause);
    }
}
