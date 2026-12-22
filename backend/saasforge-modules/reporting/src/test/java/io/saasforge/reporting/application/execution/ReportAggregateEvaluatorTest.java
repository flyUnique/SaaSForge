package io.saasforge.reporting.application.execution;

import io.saasforge.reporting.domain.formula.ReportAggregateOperation;
import io.saasforge.reporting.domain.formula.ReportFormulaException;
import io.saasforge.reporting.domain.formula.ReportScalar;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class ReportAggregateEvaluatorTest {

    private final ReportAggregateEvaluator evaluator = new ReportAggregateEvaluator();

    @Test
    void streamingAccumulatorsPreserveDecimalNullDistinctAndFirstErrorSemantics() {
        Map<ReportAggregateOperation, ReportScalar> expected = Map.of(
                ReportAggregateOperation.SUM, ReportScalar.number("5"),
                ReportAggregateOperation.AVG, ReportScalar.number("1.666666666666666666666666666666667"),
                ReportAggregateOperation.COUNT, ReportScalar.number("3"),
                ReportAggregateOperation.COUNT_DISTINCT, ReportScalar.number("2"),
                ReportAggregateOperation.MIN, ReportScalar.number("1"),
                ReportAggregateOperation.MAX, ReportScalar.number("2"));
        for (ReportAggregateOperation operation : ReportAggregateOperation.values()) {
            ReportAggregateEvaluator.Accumulator accumulator = evaluator.accumulator(operation);
            List.of(ReportScalar.number("1.0"), ReportScalar.nullValue(),
                    ReportScalar.number("2"), ReportScalar.number("2.00")).forEach(accumulator::add);
            assertThat(accumulator.result()).isEqualTo(expected.get(operation));
            ReportScalar firstError = new ReportScalar.ErrorValue("FIRST", "first error");
            accumulator.add(firstError);
            accumulator.add(new ReportScalar.ErrorValue("SECOND", "later error"));
            assertThat(accumulator.result()).isEqualTo(firstError);
        }
    }

    @Test
    void numericAggregatesIgnoreNullAndUseTheirDefinedEmptyValues() {
        List<ReportScalar> values = List.of(ReportScalar.number("2"), ReportScalar.nullValue(), ReportScalar.number("4"));
        List<ReportScalar> empty = List.of();

        assertThat(evaluator.evaluate(ReportAggregateOperation.SUM, values)).isEqualTo(ReportScalar.number("6"));
        assertThat(evaluator.evaluate(ReportAggregateOperation.AVG, values)).isEqualTo(ReportScalar.number("3"));
        assertThat(evaluator.evaluate(ReportAggregateOperation.SUM, empty)).isEqualTo(ReportScalar.number("0"));
        assertThat(evaluator.evaluate(ReportAggregateOperation.AVG, empty)).isEqualTo(ReportScalar.nullValue());
        assertThat(evaluator.evaluate(ReportAggregateOperation.MIN, empty)).isEqualTo(ReportScalar.nullValue());
        assertThat(evaluator.evaluate(ReportAggregateOperation.MAX, empty)).isEqualTo(ReportScalar.nullValue());
    }

    @Test
    void countAndCountDistinctHaveDifferentNullSafeSemantics() {
        List<ReportScalar> values = List.of(
                ReportScalar.number("1"), ReportScalar.number("1.0"), ReportScalar.nullValue(), ReportScalar.number("2")
        );

        assertThat(evaluator.evaluate(ReportAggregateOperation.COUNT, values)).isEqualTo(ReportScalar.number("3"));
        assertThat(evaluator.evaluate(ReportAggregateOperation.COUNT_DISTINCT, values)).isEqualTo(ReportScalar.number("2"));
        assertThat(evaluator.evaluate(ReportAggregateOperation.COUNT, List.of())).isEqualTo(ReportScalar.number("0"));
        assertThat(evaluator.evaluate(ReportAggregateOperation.COUNT_DISTINCT, List.of())).isEqualTo(ReportScalar.number("0"));
    }

    @Test
    void averageUsesDecimal128Precision() {
        ReportScalar result = evaluator.evaluate(ReportAggregateOperation.AVG,
                List.of(ReportScalar.number("1"), ReportScalar.number("2"), ReportScalar.number("2")));

        assertThat(((ReportScalar.NumberValue) result).value())
                .isEqualByComparingTo("1.666666666666666666666666666666667");
    }

    @Test
    void aggregatePropagatesErrorAndReportsTypeMismatchesAsErrors() {
        ReportScalar propagated = new ReportScalar.ErrorValue("SOURCE_ERROR", "source failed");

        assertThat(evaluator.evaluate(ReportAggregateOperation.SUM, List.of(propagated))).isEqualTo(propagated);
        assertThat(evaluator.evaluate(ReportAggregateOperation.SUM, List.of(ReportScalar.text("not a number"))))
                .isEqualTo(new ReportScalar.ErrorValue(ReportFormulaException.TYPE_ERROR, "number value required"));
    }
}
