package io.saasforge.bi.adapter.logging;

import io.saasforge.bi.application.port.BiMetrics;
import io.saasforge.bi.application.port.BiRuntimeLogEntry;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.junit.jupiter.api.extension.ExtendWith;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

@ExtendWith(OutputCaptureExtension.class)
class Slf4jBiRuntimeLogTest {

    @Test
    void runtimeLogContainsOnlyApprovedFieldSet(CapturedOutput output) {
        Slf4jBiRuntimeLog log = new Slf4jBiRuntimeLog();

        log.dashboardQueryCompleted(new BiRuntimeLogEntry(
                "trace-bi",
                1L,
                9L,
                17L,
                100L,
                List.of(200L),
                List.of(300L),
                List.of(400L),
                2,
                1,
                10,
                25L,
                BiMetrics.CacheOutcome.MISS,
                BiMetrics.ErrorClass.NONE));

        assertThat(output.getOut())
                .contains("biDashboardQueryCompleted")
                .contains("traceId=trace-bi")
                .contains("appId=1")
                .contains("tenantId=9")
                .contains("principalId=17")
                .contains("dashboardVersionId=100")
                .contains("chartVersionIds=[200]")
                .contains("datasetVersionIds=[300]")
                .contains("queryVersionIds=[400]")
                .contains("widgetCount=2")
                .contains("datasetCount=1")
                .contains("resultRowCount=10")
                .contains("durationMs=25")
                .contains("cacheOutcome=MISS")
                .contains("errorClass=NONE")
                .doesNotContain("select ", "secret-filter", "binding-value", "row-value");
    }
}
