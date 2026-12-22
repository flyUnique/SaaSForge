package io.saasforge.asynctask.core;

import java.util.Objects;
import java.util.Optional;

public final class AsyncJobWritebackContextHolder {

    private static final ThreadLocal<AsyncJobWritebackContext> CONTEXT = new ThreadLocal<>();

    private AsyncJobWritebackContextHolder() {
    }

    public static void setContext(AsyncJobWritebackContext context) {
        CONTEXT.set(Objects.requireNonNull(context, "context must not be null"));
    }

    public static Optional<AsyncJobWritebackContext> getContext() {
        return Optional.ofNullable(CONTEXT.get());
    }

    public static AsyncJobWritebackContext requireContext() {
        return getContext().orElseThrow(() -> new IllegalStateException(
                "async job writeback context is not available"
        ));
    }

    public static void clearContext() {
        CONTEXT.remove();
    }
}
