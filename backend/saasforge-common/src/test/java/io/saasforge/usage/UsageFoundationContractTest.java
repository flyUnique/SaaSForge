package io.saasforge.usage;
import io.saasforge.security.PrincipalType;
import org.junit.jupiter.api.Test;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
class UsageFoundationContractTest {
    private static final Instant NOW = Instant.parse("2026-10-09T10:00:00Z");
    @Test void unknownAndZeroAreDistinctAndNegativeMeasurementsAreRejected() {
        assertThat(new UsageMeasurement("tokens", null, "TOKEN").quantity()).isNull();
        assertThat(new UsageMeasurement("tokens", 0L, "TOKEN").quantity()).isZero();
        assertThatThrownBy(() -> new UsageMeasurement("tokens", -1L, "TOKEN")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new UsageMeasurement("tokens", 1L, "")).isInstanceOf(IllegalArgumentException.class);
    }
    @Test void rejectsMissingScopeForgedActorsAndStartedCompletion() {
        assertThatThrownBy(() -> record(null, PrincipalType.SYS_USER, 7L, 9L, "op")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> record(11L, PrincipalType.SYSTEM, 0L, null, "op")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> record(11L, PrincipalType.SYSTEM, null, null, null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> record(11L, PrincipalType.SYS_USER, 7L, 0L, "op")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new UsageCompletion(UsageStatus.STARTED, NOW, null, List.of())).isInstanceOf(IllegalArgumentException.class);
    }
    @Test void acceptsActualRequestersWithoutInventingUnrecordedSessions() {
        for (var type : List.of(PrincipalType.SYS_USER, PrincipalType.CUSTOMER, PrincipalType.SYSTEM)) {
            assertThat(record(11L, type, 7L, null, "op").sessionId()).isNull();
            assertThatThrownBy(() -> record(11L, type, 7L, -1L, "op")).isInstanceOf(IllegalArgumentException.class);
        }
        assertThatThrownBy(() -> record(11L, PrincipalType.SYSTEM, null, 9L, "op")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> record(11L, PrincipalType.CUSTOMER, null, null, "op")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> record(11L, PrincipalType.ANONYMOUS, 7L, null, "op")).isInstanceOf(IllegalArgumentException.class);
    }
    @Test void acceptsActualSystemExecutionAndFreezesSafeDimensions() {
        var dimensions = new java.util.HashMap<>(Map.of("provider", "test"));
        var fact = new UsageRecord(1L, 11L, 1L, "PROVIDER", "resource", "r", "operation", "op", "test", null,
                PrincipalType.SYSTEM, null, null, NOW, NOW, UsageStatus.SUCCEEDED, null, List.of(), dimensions);
        dimensions.put("provider", "changed");
        assertThat(fact.dimensions()).containsEntry("provider", "test");
        assertThatThrownBy(() -> record(11L, PrincipalType.SYS_USER, 7L, 9L, "op").measurements().clear())
                .isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> new UsageRecord(1L,11L,1L,"P","r","r","op","op","p",null,
                PrincipalType.SYSTEM,null,null,NOW,NOW,UsageStatus.SUCCEEDED,null,List.of(),Map.of("accessToken","secret")))
                .isInstanceOf(IllegalArgumentException.class);
    }
    @Test void rejectsUndeclaredRawResponseAndErrorDimensions() {
        for (var dimensions : List.of(
                Map.of("rawResponse", "provider response containing document text and credentials"),
                Map.of("errorMessage", "raw provider exception"),
                Map.of("response", "raw source content"),
                Map.of("unknownField", "innocent-code"))) {
            assertThatThrownBy(() -> dimensionRecord(dimensions)).isInstanceOf(IllegalArgumentException.class);
        }
    }
    @Test void rejectsRawValuesUnderDeclaredFieldsAndWrongMetadataTypes() {
        for (var dimensions : List.of(Map.of("provider", "raw provider exception with credentials"),
                Map.of("provider", "https://provider.invalid?accessToken=secret"),
                Map.of("provider", "x".repeat(129)), Map.of("available", "yes"),
                Map.of("cpuCount", "raw response"), Map.of("cpuCount", "-1"),
                Map.of("generation", "9223372036854775808"), Map.of("cpuUsedPercent", "NaN"),
                Map.of("cpuUsedPercent", "1e999"), Map.of("provider.cpuMillis.available", "raw result"),
                Map.of("invalid arbitrary counter.available", "true"))) {
            assertThatThrownBy(() -> dimensionRecord(dimensions)).isInstanceOf(IllegalArgumentException.class);
        }
    }
    @Test void preservesActualCurrentE2bAndFunctionRuntimeMetadata() {
        var e2b = Map.of("available", "true", "cpuCount", "2", "cpuUsedPercent", "12.5",
                "sandboxId", "provider-instance-1", "generation", "3");
        assertThat(dimensionRecord(e2b).dimensions()).isEqualTo(e2b);
        // Provider numeric metadata is preserved; the boundary adds no inferred billing/unit semantics.
        assertThat(dimensionRecord(Map.of("cpuUsedPercent", "100.01")).dimensions())
                .containsEntry("cpuUsedPercent", "100.01");
        var runtime = new java.util.LinkedHashMap<String,String>();
        runtime.put("runtime", "sandbox-function-v1-session-instance");
        runtime.put("executionBackend", "trusted-local");
        for (var code : List.of("runtime.processCount", "runtime.runningProcessCount", "runtime.outputBytes",
                "runtime.workspaceBytes", "runtime.portIngressBytes", "runtime.portEgressBytes")) {
            runtime.put(code + ".available", "true");
        }
        for (var code : List.of("runtime.networkBytes", "provider.cpuMillis", "provider.memoryByteSeconds",
                "provider.activeMillis", "provider.idleMillis")) runtime.put(code + ".available", "false");
        assertThat(dimensionRecord(runtime).dimensions()).isEqualTo(runtime);
        assertThat(dimensionRecord(Map.of("provider", "custom-provider.v2", "source", "provider-metrics")).dimensions())
                .containsEntry("provider", "custom-provider.v2");
    }
    private UsageRecord dimensionRecord(Map<String,String> dimensions) {
        return new UsageRecord(1L,11L,1L,"P","r","r","operation","op","p",null,
                PrincipalType.SYSTEM,null,null,NOW,NOW,UsageStatus.SUCCEEDED,null,List.of(),dimensions);
    }
    private UsageRecord record(Long app, PrincipalType type, Long actor, Long session, String execution) {
        return new UsageRecord(1L,app,1L,"PROVIDER","resource","r","operation",execution,"test",null,
                type,actor,session,NOW,null,UsageStatus.STARTED,null,List.of(new UsageMeasurement("tokens",null,"TOKEN")),Map.of());
    }
}
