package io.saasforge.expression.aviator.safev1;

import io.saasforge.expression.schema.ExpressionValueType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.stream.Stream;

import static io.saasforge.expression.aviator.safev1.SafeV1TestFixtures.assertRejected;
import static io.saasforge.expression.aviator.safev1.SafeV1TestFixtures.policy;
import static io.saasforge.expression.aviator.safev1.SafeV1TestFixtures.schema;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SafeV1ParserTest {
    private final SafeV1Parser parser = new SafeV1Parser();

    @Test
    void parsesOnlyBooleanConditionGrammarAndEmitsOneCanonicalSource() {
        SafeV1Inspection inspection = parser.inspect(
                " input.amount>=10000&&include(variables.highRiskRegions,input.applicantRegion) ",
                schema(), policy());

        assertThat(inspection.canonicalSource()).isEqualTo(
                "input.amount >= 10000 && include(variables.highRiskRegions, input.applicantRegion)");
        assertThat(inspection.variablePaths()).containsExactly(
                "input.amount", "variables.highRiskRegions", "input.applicantRegion");
        assertThat(inspection.functionNames()).containsExactly("include");
        assertThat(inspection.resultType()).isEqualTo(ExpressionValueType.BOOLEAN);
    }

    @Test
    void acceptsSupportedLiteralsOperatorsParenthesesAndPureCalls() {
        SafeV1Inspection inspection = parser.inspect(
                "!(input.amount > 10.00 && contains(input.applicantRegion, 'HK')) || "
                        + "(input.optionalValue != null && exists(input.optionalValue))",
                schema(), policy());

        assertThat(inspection.canonicalSource()).isEqualTo(
                "!(input.amount > 10 && contains(input.applicantRegion, 'HK')) || "
                        + "input.optionalValue != nil && exists(input.optionalValue)");
        assertThat(inspection.functionNames()).containsExactly("contains", "exists");
    }

    @Test
    void keepsStringLiteralsCaseSensitive() {
        SafeV1Inspection inspection = parser.inspect("input.applicantRegion == 'HK'", schema(), policy());

        assertThat(inspection.canonicalSource()).isEqualTo("input.applicantRegion == 'HK'");
    }

    @Test
    void canonicalStringSourceCanBeParsedAgain() {
        SafeV1Inspection initial = parser.inspect(
                "input.applicantRegion == 'line\\nquote\\\''", schema(), policy());
        SafeV1Inspection reparsed = parser.inspect(initial.canonicalSource(), schema(), policy());

        assertThat(reparsed.canonicalSource()).isEqualTo(initial.canonicalSource());
        assertThat(reparsed.variablePaths()).containsExactlyElementsOf(initial.variablePaths());
        assertThat(reparsed.functionNames()).containsExactlyElementsOf(initial.functionNames());
    }

    @Test
    void canonicalNullSourceCanBeParsedAgain() {
        SafeV1Inspection initial = parser.inspect(
                "input.optionalValue == null || input.optionalValue != null", schema(), policy());

        SafeV1Inspection reparsed = parser.inspect(initial.canonicalSource(), schema(), policy());

        assertThat(initial.canonicalSource()).isEqualTo(
                "input.optionalValue == nil || input.optionalValue != nil");
        assertThat(reparsed.canonicalSource()).isEqualTo(initial.canonicalSource());
    }

    @Test
    void canonicalizesSignedNumbersWithExactBigDecimalPrecision() {
        assertThat(parser.inspect("input.amount == -0", schema(), policy()).canonicalSource())
                .isEqualTo("input.amount == 0");
        assertThat(parser.inspect("input.amount == -0.0", schema(), policy()).canonicalSource())
                .isEqualTo("input.amount == 0");
        SafeV1Inspection normalized = parser.inspect(
                "input.amount == -1.2300", schema(), policy());
        assertThat(normalized.canonicalSource()).isEqualTo("input.amount == -1.23");
        assertThat(parser.inspect(
                "input.amount == -12345678901234567890.12345678901234567890123456789",
                schema(), policy()).canonicalSource())
                .isEqualTo("input.amount == -12345678901234567890.12345678901234567890123456789");

        SafeV1Inspection reparsed = parser.inspect(normalized.canonicalSource(), schema(), policy());
        assertThat(reparsed.canonicalSource()).isEqualTo(normalized.canonicalSource());
    }

    @ParameterizedTest
    @MethodSource("unpairedSurrogates")
    void rejectsUnpairedUtf16SurrogatesWithSafeSyntaxDiagnostics(String surrogate) {
        String source = "input.applicantRegion == '" + surrogate + "'";

        assertThatThrownBy(() -> parser.inspect(source, schema(), policy()))
                .isInstanceOf(io.saasforge.expression.error.ExpressionException.class)
                .satisfies(throwable -> {
                    io.saasforge.expression.error.ExpressionException exception =
                            (io.saasforge.expression.error.ExpressionException) throwable;
                    assertThat(exception.code()).isEqualTo(
                            io.saasforge.expression.error.ExpressionErrorCode.EXPRESSION_SYNTAX_INVALID);
                    assertThat(exception.getMessage()).isEqualTo("SAFE_V1 syntax is invalid");
                    assertThat(exception.diagnostics()).singleElement().satisfies(diagnostic -> {
                        assertThat(diagnostic.line()).isEqualTo(1);
                        assertThat(diagnostic.column()).isPositive();
                    });
                });
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "input.applicantRegion == 'a\u0000b'",
            "input.applicantRegion == 'a\u0001b'",
            "input.applicantRegion == 'a\nb'"
    })
    void rejectsRawControlCharactersInStrings(String source) {
        assertRejected(parser, source, io.saasforge.expression.error.ExpressionErrorCode.EXPRESSION_SYNTAX_INVALID);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "input.amount = 1",
            "input.amount == 1; true",
            "input.amount[0] == 1",
            "/HK/.test(input.applicantRegion)",
            "'${input.amount}' == 'x'",
            "/* comment */ true",
            "`input.amount` == 1"
    })
    void rejectsUnsupportedLexicalSyntax(String source) {
        assertRejected(parser, source, io.saasforge.expression.error.ExpressionErrorCode.EXPRESSION_SYNTAX_INVALID);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "java.lang.System == 1",
            "account.amount == 1",
            "root.input.amount == 1"
    })
    void rejectsClassLookingIdentifiersAndRootsOutsideThePolicy(String source) {
        assertRejected(parser, source, io.saasforge.expression.error.ExpressionErrorCode.EXPRESSION_REFERENCE_INVALID);
    }

    private static Stream<String> unpairedSurrogates() {
        return Stream.of(
                Character.toString(Character.MIN_HIGH_SURROGATE),
                Character.toString(Character.MIN_LOW_SURROGATE));
    }
}
