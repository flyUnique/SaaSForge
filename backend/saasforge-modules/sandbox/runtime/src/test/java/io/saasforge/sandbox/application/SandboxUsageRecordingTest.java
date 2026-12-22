package io.saasforge.sandbox.application;

import io.saasforge.sandbox.core.runtime.SandboxOperation;
import io.saasforge.sandbox.core.runtime.SandboxOperationOrigin;
import io.saasforge.sandbox.core.runtime.SandboxOperationType;
import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;
import io.saasforge.security.PrincipalType;
import io.saasforge.usage.UsageMeasurement;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SandboxUsageRecordingTest {
    static final Instant NOW = Instant.parse("2026-10-09T10:00:00Z");
    @Test void unregisteredSystemOriginKeepsItsActualOperationReferenceWithoutForgingAUser() {
        var operation = operation();
        operation.recordOrigin(new SandboxOperationOrigin("SYSTEM", null, "sandbox-maintenance", "EXPIRED"));
        var record = SandboxUsageRecording.record(10L, operation, "OPERATION_MEASUREMENT", Map.of("elapsedMillis", 1L), Map.of("source", "runtime"), NOW);
        assertThat(record.requestedByType()).isEqualTo(PrincipalType.SYSTEM);
        assertThat(record.requestedById()).isNull();
        assertThat(record.sessionId()).isNull();
        assertThat(record.executionReferenceType()).isEqualTo("SANDBOX_OPERATION");
        assertThat(record.executionReferenceId()).isEqualTo("2");
        assertThat(operation.origin().executionReference()).isEqualTo("sandbox-maintenance");
    }
    @Test void providerUnknownAndMeasuredZeroKeepActualMetricNamesAndNoInferredUnit() {
        var operation = operation();
        operation.recordOrigin(new SandboxOperationOrigin("CUSTOMER", 7L, null, "USAGE_READ"));
        var counters = new LinkedHashMap<String,Long>();
        counters.put("provider.memoryByteSeconds", null); counters.put("runtime.outputBytes", 0L);
        var record = SandboxUsageRecording.record(10L, operation, "PROVIDER_MEASUREMENT", counters, Map.of("available", "false"), NOW);
        assertThat(record.measurements()).containsExactly(new UsageMeasurement("provider.memoryByteSeconds", null, "PROVIDER_COUNTER"), new UsageMeasurement("runtime.outputBytes",0L,"PROVIDER_COUNTER"));
        assertThat(record.requestedByType()).isEqualTo(PrincipalType.CUSTOMER);
        assertThat(record.requestedById()).isEqualTo(7L);
    }
    @Test void missingRequestOriginCannotProduceAnInventedRequester() {
        assertThatThrownBy(() -> SandboxUsageRecording.record(10L, operation(), "OPERATION_MEASUREMENT", Map.of("elapsedMillis",1L),Map.of(),NOW))
                .isInstanceOf(NullPointerException.class);
    }
    static SandboxOperation operation() {
        return SandboxOperation.pending(2L,new SandboxRuntimeScope(1L,11L),3L,SandboxOperationType.USAGE_READ,
                "sha256:"+"a".repeat(64),"usage-test",NOW);
    }
}
