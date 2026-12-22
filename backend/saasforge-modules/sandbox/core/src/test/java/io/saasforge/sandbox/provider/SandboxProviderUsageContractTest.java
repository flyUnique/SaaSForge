package io.saasforge.sandbox.provider;

import org.junit.jupiter.api.Test;
import java.util.LinkedHashMap;
import java.util.Map;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SandboxProviderUsageContractTest {
    @Test void unknownMeasurementIsDistinctFromMeasuredZero() {
        var counters = new LinkedHashMap<String, Long>();
        counters.put("cpuMillis", null);
        counters.put("memoryBytes", 0L);
        var usage = new SandboxProviderUsage(counters, Map.of("provider", "test"));
        assertThat(usage.counters()).containsEntry("cpuMillis", null).containsEntry("memoryBytes", 0L);
        assertThatThrownBy(() -> usage.counters().put("cpuMillis", 1L)).isInstanceOf(UnsupportedOperationException.class);
    }
    @Test void rejectsNegativeCountersAndUnsafeProviderText() {
        assertThatThrownBy(() -> new SandboxProviderUsage(Map.of("cpuMillis", -1L), Map.of())).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new SandboxProviderUsage(Map.of("cpuMillis", 1L), Map.of("source", "https://provider/token=secret"))).isInstanceOf(IllegalArgumentException.class);
    }
}
