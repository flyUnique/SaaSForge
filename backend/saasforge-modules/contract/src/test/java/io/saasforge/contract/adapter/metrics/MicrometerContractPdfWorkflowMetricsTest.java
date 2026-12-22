package io.saasforge.contract.adapter.metrics;

import io.saasforge.contract.application.ContractPdfWorkflowMetrics;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class MicrometerContractPdfWorkflowMetricsTest {

    @Test
    void recordsOnlyBoundedEnumTagsForDurationsAndKeywordCounters() {
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        MicrometerContractPdfWorkflowMetrics metrics = new MicrometerContractPdfWorkflowMetrics(registry);

        metrics.recordDuration(
                ContractPdfWorkflowMetrics.Flow.PREVIEW,
                ContractPdfWorkflowMetrics.Phase.DOCUMENT_CONVERSION,
                ContractPdfWorkflowMetrics.Outcome.SUCCESS,
                Duration.ofMillis(37)
        );
        metrics.recordKeywordOutcome(
                ContractPdfWorkflowMetrics.Flow.FORMAL,
                ContractPdfWorkflowMetrics.KeywordOutcome.AMBIGUOUS
        );

        assertThat(registry.find("saasforge.contract.pdf.duration").timer())
                .isNotNull()
                .satisfies(timer -> assertThat(timer.getId().getTags()).extracting(tag -> tag.getKey())
                        .containsExactlyInAnyOrder("flow", "phase", "outcome"));
        assertThat(registry.find("saasforge.contract.keyword.match").counter())
                .isNotNull()
                .satisfies(counter -> assertThat(counter.getId().getTags()).extracting(tag -> tag.getKey())
                        .containsExactlyInAnyOrder("flow", "outcome"));
        assertThat(allTagKeys(registry)).doesNotContain(
                "tenantId", "templateId", "versionId", "jobId", "fileCode", "filename", "keyword",
                "error", "message"
        );
    }

    private static Set<String> allTagKeys(SimpleMeterRegistry registry) {
        return registry.getMeters().stream()
                .flatMap(meter -> meter.getId().getTags().stream())
                .map(tag -> tag.getKey())
                .collect(java.util.stream.Collectors.toUnmodifiableSet());
    }
}
