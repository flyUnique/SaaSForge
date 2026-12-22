package io.saasforge.sandbox.adapter.metrics;

import io.saasforge.sandbox.core.runtime.SandboxInstanceStatus;
import io.saasforge.sandbox.core.runtime.SandboxOperationStatus;
import io.saasforge.sandbox.core.runtime.SandboxOperationType;
import io.saasforge.sandbox.port.SandboxMetrics;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;

import java.time.Duration;
import java.util.Arrays;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Collectors;

public final class MicrometerSandboxMetrics implements SandboxMetrics {

    private static final String UNKNOWN = "unknown";
    private static final String OPERATION_COUNTER = "saasforge.sandbox.operations";
    private static final String OPERATION_DURATION = "saasforge.sandbox.operation.duration";
    private static final String ACTIVE_INSTANCES = "saasforge.sandbox.instances.active";
    private static final Set<String> ALLOWED_ERROR_CATEGORIES = Set.of(
            "permanent",
            "retryable_before_accept",
            "acceptance_unknown",
            "resource_exhausted",
            "lease_lost",
            "cancelled",
            UNKNOWN
    );
    private static final Set<String> ALLOWED_STATUSES = Arrays.stream(SandboxOperationStatus.values())
            .map(Enum::name)
            .collect(Collectors.toUnmodifiableSet());

    private final MeterRegistry registry;
    private final Map<GaugeKey, AtomicLong> activeInstances = new ConcurrentHashMap<>();

    public MicrometerSandboxMetrics(MeterRegistry registry) {
        this.registry = Objects.requireNonNull(registry, "registry must not be null");
    }

    @Override
    public void recordOperation(
            String providerCode,
            SandboxOperationType operationType,
            String status,
            String errorCategory,
            Duration duration
    ) {
        Objects.requireNonNull(operationType, "operationType must not be null");
        String providerTag = providerTag(providerCode);
        String operationTag = operationType.name();
        String statusTag = statusTag(status);
        String errorCategoryTag = errorCategoryTag(errorCategory);
        Counter.builder(OPERATION_COUNTER)
                .tag("provider", providerTag)
                .tag("operation", operationTag)
                .tag("status", statusTag)
                .tag("error_category", errorCategoryTag)
                .register(registry)
                .increment();
        Timer.builder(OPERATION_DURATION)
                .tag("provider", providerTag)
                .tag("operation", operationTag)
                .tag("status", statusTag)
                .tag("error_category", errorCategoryTag)
                .register(registry)
                .record(nonNegative(duration));
    }

    @Override
    public void recordActiveInstances(String providerCode, SandboxInstanceStatus status, long count) {
        Objects.requireNonNull(status, "status must not be null");
        GaugeKey key = new GaugeKey(providerTag(providerCode), status.name());
        AtomicLong gauge = activeInstances.computeIfAbsent(key, this::registerActiveInstanceGauge);
        gauge.set(Math.max(0L, count));
    }

    private AtomicLong registerActiveInstanceGauge(GaugeKey key) {
        AtomicLong value = new AtomicLong();
        Gauge.builder(ACTIVE_INSTANCES, value, AtomicLong::get)
                .tag("provider", key.providerCode())
                .tag("status", key.status())
                .register(registry);
        return value;
    }

    private static Duration nonNegative(Duration duration) {
        Objects.requireNonNull(duration, "duration must not be null");
        return duration.isNegative() ? Duration.ZERO : duration;
    }

    private static String providerTag(String providerCode) {
        if (providerCode == null || providerCode.isBlank()) {
            return UNKNOWN;
        }
        String normalized = providerCode.trim().toLowerCase(Locale.ROOT);
        return normalized.matches("[a-z0-9][a-z0-9_.-]{0,63}") ? normalized : UNKNOWN;
    }

    private static String statusTag(String status) {
        if (status == null || status.isBlank()) {
            return SandboxOperationStatus.UNKNOWN.name();
        }
        String candidate = status.trim().toUpperCase(Locale.ROOT);
        return ALLOWED_STATUSES.contains(candidate) ? candidate : SandboxOperationStatus.UNKNOWN.name();
    }

    private static String errorCategoryTag(String errorCategory) {
        if (errorCategory == null || errorCategory.isBlank()) {
            return UNKNOWN;
        }
        String candidate = errorCategory.trim().toLowerCase(Locale.ROOT).replace('-', '_');
        return ALLOWED_ERROR_CATEGORIES.contains(candidate) ? candidate : UNKNOWN;
    }

    private record GaugeKey(String providerCode, String status) {
    }
}
