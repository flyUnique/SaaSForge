package io.saasforge.security;

import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.regex.Pattern;

import org.slf4j.MDC;

public final class TraceContext {

    private static final ThreadLocal<String> CURRENT_TRACE_ID = new ThreadLocal<>();
    private static final ThreadLocal<String> CURRENT_SPAN_ID = new ThreadLocal<>();
    private static final String MDC_TRACE_ID = "traceId";
    private static final String MDC_SPAN_ID = "spanId";
    private static final Pattern TRACEPARENT = Pattern.compile("^[\\da-f]{2}-([\\da-f]{32})-[\\da-f]{16}-[\\da-f]{2}$");

    private TraceContext() {
    }

    public static void setTraceId(String traceId) {
        setTrace(traceId, null);
    }

    public static void setTrace(String traceId, String spanId) {
        String normalizedTraceId = normalize(traceId);
        String normalizedSpanId = normalize(spanId);
        if (normalizedTraceId == null) {
            CURRENT_TRACE_ID.remove();
            CURRENT_SPAN_ID.remove();
            MDC.remove(MDC_TRACE_ID);
            MDC.remove(MDC_SPAN_ID);
            return;
        }
        CURRENT_TRACE_ID.set(normalizedTraceId);
        MDC.put(MDC_TRACE_ID, normalizedTraceId);
        if (normalizedSpanId == null) {
            CURRENT_SPAN_ID.remove();
            MDC.remove(MDC_SPAN_ID);
            return;
        }
        CURRENT_SPAN_ID.set(normalizedSpanId);
        MDC.put(MDC_SPAN_ID, normalizedSpanId);
    }

    public static Optional<String> getTraceId() {
        return Optional.ofNullable(CURRENT_TRACE_ID.get());
    }

    public static Optional<String> getSpanId() {
        return Optional.ofNullable(CURRENT_SPAN_ID.get());
    }

    public static String currentTraceId() {
        String traceId = CURRENT_TRACE_ID.get();
        if (traceId == null) {
            traceId = newTraceId();
            setTrace(traceId, null);
        }
        return traceId;
    }

    public static String newTraceId() {
        return UUID.randomUUID().toString().replace("-", "");
    }

    public static void runWithTraceId(String traceId, Runnable runnable) {
        Objects.requireNonNull(runnable, "runnable must not be null");
        callWithTraceId(traceId, () -> {
            runnable.run();
            return null;
        });
    }

    public static <T> T callWithTraceId(String traceId, Supplier<T> supplier) {
        Objects.requireNonNull(supplier, "supplier must not be null");
        String previousTraceId = CURRENT_TRACE_ID.get();
        String previousSpanId = CURRENT_SPAN_ID.get();
        setTraceId(traceId);
        try {
            return supplier.get();
        } finally {
            restore(previousTraceId, previousSpanId);
        }
    }

    public static Optional<String> traceIdFromTraceparent(String traceparent) {
        String normalized = normalize(traceparent);
        if (normalized == null) {
            return Optional.empty();
        }
        var matcher = TRACEPARENT.matcher(normalized);
        if (!matcher.matches()) {
            return Optional.empty();
        }
        String traceId = matcher.group(1);
        if ("00000000000000000000000000000000".equals(traceId)) {
            return Optional.empty();
        }
        return Optional.of(traceId);
    }

    public static void clear() {
        CURRENT_TRACE_ID.remove();
        CURRENT_SPAN_ID.remove();
        MDC.remove(MDC_TRACE_ID);
        MDC.remove(MDC_SPAN_ID);
    }

    private static void restore(String traceId, String spanId) {
        if (traceId == null) {
            clear();
            return;
        }
        setTrace(traceId, spanId);
    }

    private static String normalize(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        return value.trim().toLowerCase(Locale.ROOT);
    }
}
