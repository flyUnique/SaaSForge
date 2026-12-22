package io.saasforge.reporting.application.execution;

import io.saasforge.bi.application.common.BiDatasetRowLimitException;
import io.saasforge.bi.application.common.BiRuntimeException;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class ReportBiFailureClassifierTest {

    @Test
    void queryRowOverflowKeepsReportRowLimitCodeWithoutMisclassifyingOtherSizeLimits() {
        assertThat(ReportBiFailureClassifier.classify(new BiDatasetRowLimitException()))
                .contains("REPORT_DATASET_ROW_LIMIT");
        assertThat(ReportBiFailureClassifier.classify(new BiRuntimeException("BI_RESULT_TOO_LARGE")))
                .isEmpty();
    }
}
