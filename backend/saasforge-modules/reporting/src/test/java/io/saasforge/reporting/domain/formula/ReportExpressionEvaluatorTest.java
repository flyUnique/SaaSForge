package io.saasforge.reporting.domain.formula;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class ReportExpressionEvaluatorTest {

    private final ReportExpressionEvaluator evaluator = new ReportExpressionEvaluator(BuiltInReportFunctions.createRegistry());

    @Test
    void roundEvenPreservesLegacyHalfUpRoundWhileMatchingDecimalTies() {
        ReportEvaluationContext context = contextAt("2026-08-21T00:00:00Z");
        assertThat(evaluator.evaluate(call("ROUND_EVEN", literal("1.125"), literal("2")), context)).isEqualTo(ReportScalar.number("1.12"));
        assertThat(evaluator.evaluate(call("ROUND_EVEN", literal("-1.135"), literal("2")), context)).isEqualTo(ReportScalar.number("-1.14"));
        assertThat(evaluator.evaluate(call("ROUND", literal("1.125"), literal("2")), context)).isEqualTo(ReportScalar.number("1.13"));
    }

    @Test
    void evaluatesDecimalArithmeticWithDecimal128() {
        ReportExpression expression = new ReportExpression.Binary(
                ReportBinaryOperator.DIVIDE,
                new ReportExpression.Literal(ReportScalar.number("10")),
                new ReportExpression.Literal(ReportScalar.number("3"))
        );

        ReportScalar result = evaluator.evaluate(expression, contextAt("2026-08-21T00:00:00Z"));

        assertThat(((ReportScalar.NumberValue) result).value())
                .isEqualByComparingTo("3.333333333333333333333333333333333");
    }

    @Test
    void dateFunctionsInterpretDateTimeWithTheVersionedZone() {
        ReportEvaluationContext context = contextAt("2026-08-21T00:00:00Z")
                .withZoneId(ZoneId.of("Asia/Hong_Kong"));
        ReportExpression instant = new ReportExpression.Literal(ReportScalar.dateTime("2026-12-31T16:30:00Z"));

        assertThat(evaluator.evaluate(call("YEAR", instant), context)).isEqualTo(ReportScalar.number("2027"));
        assertThat(evaluator.evaluate(call("DAY", instant), context)).isEqualTo(ReportScalar.number("1"));
    }

    @Test
    void propagatesNullUnlessCoalesceExplicitlySelectsAValue() {
        ReportExpression nullValue = new ReportExpression.Literal(ReportScalar.nullValue());

        assertThat(evaluator.evaluate(new ReportExpression.Binary(ReportBinaryOperator.ADD, nullValue,
                new ReportExpression.Literal(ReportScalar.number("1"))), contextAt("2026-08-21T00:00:00Z")))
                .isEqualTo(ReportScalar.nullValue());
        assertThat(evaluator.evaluate(call("COALESCE", nullValue,
                new ReportExpression.Literal(ReportScalar.number("2"))), contextAt("2026-08-21T00:00:00Z")))
                .isEqualTo(ReportScalar.number("2"));
    }

    @Test
    void shortCircuitsConditionalAndLogicalFunctions() {
        ReportExpression invalid = new ReportExpression.Binary(ReportBinaryOperator.DIVIDE,
                new ReportExpression.Literal(ReportScalar.number("1")),
                new ReportExpression.Literal(ReportScalar.number("0")));
        ReportEvaluationContext context = contextAt("2026-08-21T00:00:00Z");

        assertThat(evaluator.evaluate(call("IF", new ReportExpression.Literal(ReportScalar.bool(true)),
                new ReportExpression.Literal(ReportScalar.number("1")), invalid), context)).isEqualTo(ReportScalar.number("1"));
        assertThat(evaluator.evaluate(call("AND", new ReportExpression.Literal(ReportScalar.bool(false)), invalid), context))
                .isEqualTo(ReportScalar.bool(false));
        assertThat(evaluator.evaluate(call("OR", new ReportExpression.Literal(ReportScalar.bool(true)), invalid), context))
                .isEqualTo(ReportScalar.bool(true));
    }

    @Test
    void lazyFunctionsRequireRegistryEntriesBeforeShortCircuiting() {
        ReportExpressionEvaluator emptyRegistryEvaluator = new ReportExpressionEvaluator(new ReportFunctionRegistry(List.of()));
        ReportExpression invalid = new ReportExpression.Binary(ReportBinaryOperator.DIVIDE,
                new ReportExpression.Literal(ReportScalar.number("1")),
                new ReportExpression.Literal(ReportScalar.number("0")));
        ReportEvaluationContext context = contextAt("2026-08-21T00:00:00Z");

        assertError(emptyRegistryEvaluator.evaluate(call("IF", new ReportExpression.Literal(ReportScalar.bool(true)),
                new ReportExpression.Literal(ReportScalar.number("1")), invalid), context));
        assertError(emptyRegistryEvaluator.evaluate(call("COALESCE", new ReportExpression.Literal(ReportScalar.nullValue()),
                new ReportExpression.Literal(ReportScalar.number("1"))), context));
        assertError(emptyRegistryEvaluator.evaluate(call("AND", new ReportExpression.Literal(ReportScalar.bool(false)), invalid), context));
        assertError(emptyRegistryEvaluator.evaluate(call("OR", new ReportExpression.Literal(ReportScalar.bool(true)), invalid), context));
    }

    @Test
    void reportsTypeAndArithmeticErrors() {
        ReportEvaluationContext context = contextAt("2026-08-21T00:00:00Z");
        assertError(evaluator.evaluate(new ReportExpression.Binary(ReportBinaryOperator.EQUAL,
                new ReportExpression.Literal(ReportScalar.text("1")),
                new ReportExpression.Literal(ReportScalar.number("1"))), context));
        assertError(evaluator.evaluate(new ReportExpression.Binary(ReportBinaryOperator.DIVIDE,
                new ReportExpression.Literal(ReportScalar.number("1")),
                new ReportExpression.Literal(ReportScalar.number("0"))), context));
    }

    @Test
    void normalizesIllegalArgumentFailuresFromBuiltInFunctions() {
        ReportEvaluationContext context = contextAt("2026-08-21T00:00:00Z");

        assertError(evaluator.evaluate(call("SQRT", literal("-1")), context));
        assertError(evaluator.evaluate(call("DATE_FORMAT", new ReportExpression.Literal(ReportScalar.date("2026-08-21")),
                textLiteral("[invalid")), context));
        assertThat(evaluator.evaluate(call("IS_ERROR", call("SQRT", literal("-1"))), context))
                .isEqualTo(ReportScalar.bool(true));
    }

    @Test
    void evaluatesBuiltInScalarFunctions() {
        ReportEvaluationContext context = contextAt("2026-08-21T00:00:00Z");
        assertThat(evaluator.evaluate(call("ROUND", new ReportExpression.Literal(ReportScalar.number("3.14159")),
                new ReportExpression.Literal(ReportScalar.number("2"))), context)).isEqualTo(ReportScalar.number("3.14"));
        assertThat(evaluator.evaluate(call("DATE_DIFF", new ReportExpression.Literal(ReportScalar.date("2026-08-20")),
                new ReportExpression.Literal(ReportScalar.date("2026-08-21")), new ReportExpression.Literal(ReportScalar.text("DAY"))), context))
                .isEqualTo(ReportScalar.number("1"));
        assertThat(evaluator.evaluate(call("CONCAT", new ReportExpression.Literal(ReportScalar.text(" a")),
                new ReportExpression.Literal(ReportScalar.text("b "))), context)).isEqualTo(ReportScalar.text(" ab "));
        assertThat(evaluator.evaluate(call("UPPER", call("TRIM", new ReportExpression.Literal(ReportScalar.text(" aBc ")))), context))
                .isEqualTo(ReportScalar.text("ABC"));
    }

    @Test
    void evaluatesPhaseFourScalarFunctionsWithDeterministicClockAndNullErrorPredicates() {
        ReportEvaluationContext context = contextAt("2026-08-21T23:30:00Z")
                .withZoneId(ZoneId.of("Asia/Hong_Kong"));
        ReportExpression invalid = new ReportExpression.Binary(ReportBinaryOperator.DIVIDE,
                new ReportExpression.Literal(ReportScalar.number("1")),
                new ReportExpression.Literal(ReportScalar.number("0")));

        assertThat(evaluator.evaluate(call("POWER", literal("2"), literal("3")), context))
                .isEqualTo(ReportScalar.number("8"));
        assertThat(evaluator.evaluate(call("DIVIDE", literal("10"), literal("4")), context))
                .isEqualTo(ReportScalar.number("2.5"));
        assertThat(evaluator.evaluate(call("LEFT", textLiteral("Sample"), literal("4")), context))
                .isEqualTo(ReportScalar.text("Samp"));
        assertThat(evaluator.evaluate(call("RIGHT", textLiteral("Sample"), literal("2")), context))
                .isEqualTo(ReportScalar.text("le"));
        assertThat(evaluator.evaluate(call("SUBSTRING", textLiteral("Sample"), literal("2"), literal("3")), context))
                .isEqualTo(ReportScalar.text("amp"));
        assertThat(evaluator.evaluate(call("REPLACE", textLiteral("A-B-C"), textLiteral("-"), textLiteral("/")), context))
                .isEqualTo(ReportScalar.text("A/B/C"));
        assertThat(evaluator.evaluate(call("TODAY"), context)).isEqualTo(ReportScalar.date("2026-08-22"));
        assertThat(evaluator.evaluate(call("NOW"), context)).isEqualTo(ReportScalar.dateTime("2026-08-21T23:30:00Z"));
        assertThat(evaluator.evaluate(call("ADD_DAYS", new ReportExpression.Literal(ReportScalar.date("2026-08-20")),
                literal("5")), context)).isEqualTo(ReportScalar.date("2026-08-25"));
        assertThat(evaluator.evaluate(call("DATE_FORMAT", new ReportExpression.Literal(ReportScalar.date("2026-08-20")),
                textLiteral("yyyy/MM/dd")), context)).isEqualTo(ReportScalar.text("2026/08/20"));
        assertThat(evaluator.evaluate(call("NULLIF", textLiteral("same"), textLiteral("same")), context))
                .isEqualTo(ReportScalar.nullValue());
        assertThat(evaluator.evaluate(call("IS_NULL", new ReportExpression.Literal(ReportScalar.nullValue())), context))
                .isEqualTo(ReportScalar.bool(true));
        assertThat(evaluator.evaluate(call("IS_ERROR", invalid), context))
                .isEqualTo(ReportScalar.bool(true));
    }

    @Test
    void delegatesIndexedLookupAndLazilyEvaluatesItsDefault() {
        ReportLookupResolver resolver = (indexNodeKey, key) -> key.equals(ReportScalar.text("known"))
                ? ReportScalar.number("7") : ReportScalar.nullValue();
        ReportEvaluationContext context = contextAt("2026-08-21T00:00:00Z").withLookupResolver(resolver);
        ReportExpression invalidDefault = new ReportExpression.Binary(ReportBinaryOperator.DIVIDE,
                new ReportExpression.Literal(ReportScalar.number("1")), new ReportExpression.Literal(ReportScalar.number("0")));

        assertThat(evaluator.evaluate(new ReportExpression.IndexedLookup("index", new ReportExpression.Literal(ReportScalar.text("known")), invalidDefault), context))
                .isEqualTo(ReportScalar.number("7"));
        assertThat(evaluator.evaluate(new ReportExpression.IndexedLookup("index", new ReportExpression.Literal(ReportScalar.text("unknown")),
                new ReportExpression.Literal(ReportScalar.number("9"))), context)).isEqualTo(ReportScalar.number("9"));
    }

    @Test
    void rejectsUnresolvedDataExpressionsAndAcceptsScalarNodeValues() {
        ReportEvaluationContext context = contextAt("2026-08-21T00:00:00Z").withNodeValues(Map.of("node", ReportScalar.number("4")));
        assertThat(evaluator.evaluate(new ReportExpression.NodeRef("node"), context)).isEqualTo(ReportScalar.number("4"));

        List<ReportExpression> unresolved = List.of(
                new ReportExpression.Aggregate(ReportAggregateOperation.SUM, ReportAggregateScope.DATASET,
                        new ReportExpression.Literal(ReportScalar.number("1"))),
                new ReportExpression.Lookup("dataset", "key", "value", new ReportExpression.Literal(ReportScalar.text("x")), null),
                new ReportExpression.MetricRef(1L, null),
                new ReportExpression.DatasetFieldRef("dataset", "value")
        );
        unresolved.forEach(expression -> assertError(evaluator.evaluate(expression, context)));
    }

    private static ReportExpression.FunctionCall call(String key, ReportExpression... arguments) {
        return new ReportExpression.FunctionCall(key, List.of(arguments));
    }

    private static ReportExpression.Literal literal(String value) {
        return new ReportExpression.Literal(ReportScalar.number(value));
    }

    private static ReportExpression.Literal textLiteral(String value) {
        return new ReportExpression.Literal(ReportScalar.text(value));
    }

    private static ReportEvaluationContext contextAt(String instant) {
        return new ReportEvaluationContext(Map.of(), Map.of(), new ReportRow(Map.of()), Map.of(),
                ReportLookupResolver.none(), Instant.parse(instant), ZoneId.of("UTC"), Locale.ROOT);
    }

    private static void assertError(ReportScalar scalar) {
        assertThat(scalar).isInstanceOf(ReportScalar.ErrorValue.class);
        assertThat(((ReportScalar.ErrorValue) scalar).code()).isEqualTo("REPORT_FORMULA_TYPE_ERROR");
    }
}
