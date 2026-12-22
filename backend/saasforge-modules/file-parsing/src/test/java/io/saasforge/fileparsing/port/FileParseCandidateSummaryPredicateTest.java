package io.saasforge.fileparsing.port;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FileParseCandidateSummaryPredicateTest {

    @Test
    void rejectsUnboundedRangesAndUnsafeJsonPaths() {
        assertThatThrownBy(() -> new FileParseCandidateSummaryPredicate.CoalescedTextRange(
                List.of("business.invoiceDate"), null, null, true))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("candidate summary text range requires a bound");
        assertThatThrownBy(() -> new FileParseCandidateSummaryPredicate.TextEquality(
                "business.cashFlowType') = 'INCOME", "INCOME", true))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("candidate summary path is invalid");
    }
}
