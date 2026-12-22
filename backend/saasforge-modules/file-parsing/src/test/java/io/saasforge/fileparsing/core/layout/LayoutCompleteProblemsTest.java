package io.saasforge.fileparsing.core.layout;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class LayoutCompleteProblemsTest {
    @Test
    void gathersAllContentReasonsAndBoundsTheProblemSet() {
        var input = LayoutProblemRegressionInputs.mixedScopeReasons();
        var result = new LayoutFieldExtractionEngine().extract(input.layout(), input.rules());
        assertThat(result.issues()).extracting(LayoutFieldExtractionEngine.Issue::code)
                .containsExactly("REQUIRED_FIELD_MISSING", "AMBIGUOUS_SCOPE_ANCHOR");
        assertThat(result.fields()).isEmpty();
        var pages = java.util.stream.IntStream.range(0, 129).mapToObj(index -> {
            var page = input.layout().pages().getFirst();
            return new io.saasforge.ocr.domain.OcrLayout.Page("page-" + index, page.width(), page.height(), page.rotationDegrees(), page.blocks(), List.of(), List.of());
        }).toList();
        var bounded = new LayoutFieldExtractionEngine().extract(new io.saasforge.ocr.domain.OcrLayout(1, "fixture", pages), input.rules());
        assertThat(bounded.issues()).extracting(LayoutFieldExtractionEngine.Issue::code).containsExactly("BUDGET_EXCEEDED");
    }
    @Test
    void scopeAndTableHardErrorsAreNeverHiddenByAnEarlierMissingTitleOrCell() {
        for (boolean hardFirst : List.of(false, true)) {
            for (var input : List.of(LayoutProblemRegressionInputs.scope(hardFirst), LayoutProblemRegressionInputs.table(hardFirst))) {
                var result = new LayoutFieldExtractionEngine().extract(input.layout(), input.rules());
                assertThat(result.issues()).extracting(LayoutFieldExtractionEngine.Issue::code).contains(input.hardCode());
                assertThat(result.fields()).isEmpty();
                assertThat(result.evidence()).isEmpty();
            }
        }
    }
}
