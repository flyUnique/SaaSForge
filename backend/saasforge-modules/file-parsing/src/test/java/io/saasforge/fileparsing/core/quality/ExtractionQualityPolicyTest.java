package io.saasforge.fileparsing.core.quality;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ExtractionQualityPolicyTest {
    private final JsonMapper mapper = new JsonMapper();

    @Test
    void explicitFieldTextAndConfidencePredicatesUseRealValuesAndRejectMissingConfidence() {
        var policy = ExtractionQualityPolicy.fromJson(mapper.valueToTree(Map.of("requiredPaths", List.of("/fields/a~1b"),
                "minimumFieldCount", 2, "minimumTextChars", 3, "minimumConfidence", 0.8)));
        var candidate = mapper.valueToTree(Map.of("fields", Map.of("a/b", "one", "other", 2),
                "textBlocks", List.of("abc"), "confidence", 0.8));
        assertThat(policy.evaluate(candidate).accepted()).isTrue();
        var absent = mapper.valueToTree(Map.of("fields", Map.of("a/b", "one", "other", 2), "textBlocks", List.of("abc")));
        assertThat(policy.evaluate(absent).reasons()).contains("CONFIDENCE_UNAVAILABLE");
        assertThat(policy.evaluate(mapper.valueToTree(Map.of("fields", Map.of("other", "")))) .accepted()).isFalse();
    }

    @Test
    void refusesUnknownRulesInvalidPointersEmptyPredicatesAndUnboundedSettings() {
        for (Map<String, Object> invalid : List.<Map<String, Object>>of(Map.of(), Map.of("minimumFieldCount", -1),
                Map.of("minimumConfidence", 1.1), Map.of("requiredPaths", List.of("fields/name")),
                Map.of("requiredPaths", List.of("/bad~2pointer")), Map.of("requiredPaths", List.of("/bad~2\n")), Map.of("requiredPaths", List.of("/x", "/x")),
                Map.of("minimumTextChars", 1_000_001), Map.of("bank", "forbidden-unrecognized"))) {
            assertThatThrownBy(() -> ExtractionQualityPolicy.fromJson(mapper.valueToTree(invalid)))
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test
    void onePageWithMissingConfidenceCannotBorrowAnotherPagesScore() {
        var policy = ExtractionQualityPolicy.fromJson(mapper.valueToTree(Map.of("minimumConfidence", 0.8)));
        var candidate = mapper.valueToTree(Map.of("pages", List.of(Map.of("confidence", 0.9), Map.of("fields", Map.of("value", "unscored")))));
        assertThat(policy.evaluate(candidate).reasons()).contains("CONFIDENCE_UNAVAILABLE");
    }

    @Test
    void layoutConfidenceIsRealAndTextDoesNotDoubleCountAggregatePages() {
        var policy = ExtractionQualityPolicy.fromJson(mapper.valueToTree(Map.of("minimumTextChars", 4, "minimumConfidence", 0.9)));
        var block = Map.of("text", "abc", "confidence", 0.95);
        var candidate = mapper.valueToTree(Map.of("textBlocks", List.of("abc"), "pages", List.of(Map.of("textBlocks", List.of("abc"))),
                "layout", Map.of("pages", List.of(Map.of("blocks", List.of(block))))));
        assertThat(policy.evaluate(candidate).reasons()).contains("MINIMUM_TEXT_CHARS").doesNotContain("CONFIDENCE_UNAVAILABLE");
    }
}
