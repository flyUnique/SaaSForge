package io.saasforge.sandbox.application;

import io.saasforge.sandbox.core.runtime.SandboxOperation;
import io.saasforge.security.PrincipalType;
import io.saasforge.usage.UsageMeasurement;
import io.saasforge.usage.UsageRecord;
import io.saasforge.usage.UsageStatus;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;

/** Converts authoritative counters and the persisted request origin without inventing execution actors. */
final class SandboxUsageRecording {
    private SandboxUsageRecording() { }

    static UsageRecord record(Long id, SandboxOperation operation, String usageType,
            Map<String, Long> counters, Map<String, String> dimensions, Instant recordedAt) {
        var origin = Objects.requireNonNull(operation.origin(), "sandbox operation requires persisted request origin");
        var metrics = counters.entrySet().stream().sorted(Map.Entry.comparingByKey())
                .map(entry -> new UsageMeasurement(entry.getKey(), entry.getValue(), unit(usageType, entry.getKey())))
                .toList();
        return new UsageRecord(id, operation.scope().sourceAppId(), operation.scope().tenantId(),
                "SANDBOX", "SANDBOX_INSTANCE", operation.sandboxId().toString(),
                "SANDBOX_OPERATION", operation.id().toString(), usageType, operation.canonicalRequestDigest(),
                PrincipalType.valueOf(origin.actorType()), origin.actorId(), null,
                recordedAt, recordedAt, UsageStatus.SUCCEEDED, null, metrics, dimensions);
    }

    private static String unit(String usageType, String metric) {
        if (usageType.equals("PROVIDER_MEASUREMENT")) return "PROVIDER_COUNTER";
        return switch (metric) {
            case "elapsedMillis" -> "MILLISECOND";
            case "fileReadBytes" -> "BYTE";
            default -> throw new IllegalArgumentException("undeclared runtime measurement");
        };
    }
}
