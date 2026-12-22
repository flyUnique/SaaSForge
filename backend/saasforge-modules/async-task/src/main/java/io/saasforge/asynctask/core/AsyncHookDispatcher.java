package io.saasforge.asynctask.core;

import io.saasforge.asynctask.port.AsyncJobHook;

import java.util.List;
import java.util.Objects;
import java.util.function.Supplier;

public final class AsyncHookDispatcher {

    private static final AsyncHookDispatcher NOOP = new AsyncHookDispatcher(List.of());

    private final Supplier<List<AsyncJobHook>> hooks;

    public AsyncHookDispatcher(List<AsyncJobHook> hooks) {
        this(() -> List.copyOf(hooks));
    }

    public AsyncHookDispatcher(Supplier<List<AsyncJobHook>> hooks) {
        this.hooks = Objects.requireNonNull(hooks, "hooks must not be null");
    }

    public static AsyncHookDispatcher noop() {
        return NOOP;
    }

    void dispatchSucceeded(AsyncJob job) {
        hooks().forEach(hook -> hook.onSucceeded(job));
    }

    void dispatchRescheduled(AsyncJob job) {
        hooks().forEach(hook -> hook.onRescheduled(job));
    }

    void dispatchFailed(AsyncJob job) {
        hooks().forEach(hook -> hook.onFailed(job));
    }

    void dispatchWaitingInput(AsyncJob job) {
        hooks().forEach(hook -> hook.onWaitingInput(job));
    }

    void dispatchRetryScheduled(AsyncJob job) {
        hooks().forEach(hook -> hook.onRetryScheduled(job));
    }

    void dispatchCancelled(AsyncJob job) {
        hooks().forEach(hook -> hook.onCancelled(job));
    }

    private List<AsyncJobHook> hooks() {
        return List.copyOf(Objects.requireNonNull(hooks.get(), "hooks must not be null"));
    }
}
