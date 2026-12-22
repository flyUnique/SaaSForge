package io.saasforge.security;

import java.util.Objects;
import java.util.Optional;

public final class SecurityContextHolder {

    private static final ThreadLocal<SecurityContext> CURRENT_CONTEXT = new ThreadLocal<>();

    private SecurityContextHolder() {
    }

    public static void setContext(SecurityContext context) {
        CURRENT_CONTEXT.set(Objects.requireNonNull(context, "context must not be null"));
    }

    public static Optional<SecurityContext> getContext() {
        return Optional.ofNullable(CURRENT_CONTEXT.get());
    }

    public static SecurityContext requireContext() {
        return getContext()
                .orElseThrow(() -> new IllegalStateException("security context not found"));
    }

    public static void clear() {
        CURRENT_CONTEXT.remove();
    }
}
