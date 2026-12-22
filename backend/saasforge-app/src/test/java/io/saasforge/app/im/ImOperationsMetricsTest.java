package io.saasforge.app.im;

import static org.assertj.core.api.Assertions.assertThat;

import io.saasforge.app.im.operations.ImOperationsMetrics;
import io.saasforge.im.core.ImFeedback;
import io.saasforge.im.port.ImOperationsMetricsPort;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import org.junit.jupiter.api.Test;

class ImOperationsMetricsTest {
    @Test
    void recordsOnlyFiniteDomainTags() {
        var registry = new SimpleMeterRegistry();
        var metrics = new ImOperationsMetrics(registry);

        for (int index = 0; index < 200; index++) {
            metrics.feedback(
                    index % 2 == 0 ? ImFeedback.Rating.POSITIVE : ImFeedback.Rating.NEGATIVE,
                    index % 3 == 0);
            metrics.diagnostic(
                    index % 2 == 0
                            ? ImOperationsMetricsPort.QueryKind.MESSAGE
                            : ImOperationsMetricsPort.QueryKind.CONVERSATION,
                    index % 3 != 0,
                    Duration.ofMillis(index));
        }

        assertThat(registry.find("saasforge.im.feedback.submissions").counters()).hasSize(4);
        assertThat(registry.find("saasforge.im.diagnostics").timers()).hasSize(4);
    }
}
