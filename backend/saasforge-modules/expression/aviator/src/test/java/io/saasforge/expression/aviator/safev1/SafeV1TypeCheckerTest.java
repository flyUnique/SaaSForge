package io.saasforge.expression.aviator.safev1;

import io.saasforge.expression.error.ExpressionErrorCode;
import io.saasforge.expression.error.ExpressionException;
import io.saasforge.expression.schema.ExpressionContextSchema;
import io.saasforge.expression.schema.ExpressionSchemaField;
import io.saasforge.expression.schema.ExpressionValueType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static io.saasforge.expression.aviator.safev1.SafeV1TestFixtures.assertRejected;
import static io.saasforge.expression.aviator.safev1.SafeV1TestFixtures.policy;
import static io.saasforge.expression.aviator.safev1.SafeV1TestFixtures.schema;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;

class SafeV1TypeCheckerTest {
    private final SafeV1Parser parser = new SafeV1Parser();

    @ParameterizedTest
    @ValueSource(strings = {
            "input.amount > null",
            "input.amount && true",
            "unknown.field == 1",
            "include(input.amount, 1)",
            "input.amount"
    })
    void rejectsNullOrderingUnknownReferencesAndNonBooleanResults(String source) {
        assertThatThrownBy(() -> parser.inspect(source, schema(), policy()))
                .isInstanceOf(ExpressionException.class)
                .satisfies(exception -> assertThat(((ExpressionException) exception).code())
                        .isIn(ExpressionErrorCode.EXPRESSION_REFERENCE_INVALID,
                                ExpressionErrorCode.EXPRESSION_TYPE_MISMATCH));
    }

    @Test
    void permitsNullEqualityOnlyForNullableFields() {
        assertThat(parser.inspect("input.optionalValue == null || input.optionalValue != null", schema(), policy())
                .canonicalSource()).isEqualTo("input.optionalValue == nil || input.optionalValue != nil");

        assertRejected(parser, "input.amount == null", ExpressionErrorCode.EXPRESSION_TYPE_MISMATCH);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "input.amount == input.applicantRegion",
            "contains(variables.highRiskRegions, input.applicantRegion)",
            "exists(input.amount, input.applicantRegion)"
    })
    void rejectsIncompatibleComparableTypesAndCallSignatures(String source) {
        assertThatThrownBy(() -> parser.inspect(source, schema(), policy()))
                .extracting(exception -> ((ExpressionException) exception).code())
                .isEqualTo(ExpressionErrorCode.EXPRESSION_TYPE_MISMATCH);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "input.optionalBoolean",
            "input.optionalNumber > 1"
    })
    void rejectsBareOptionalBooleanAndOrderingOnOptionalNumber(String source) {
        assertThatThrownBy(() -> parser.inspect(source, optionalFieldsSchema(), policy()))
                .extracting(exception -> ((ExpressionException) exception).code())
                .isEqualTo(ExpressionErrorCode.EXPRESSION_TYPE_MISMATCH);
    }

    @Test
    void permitsSafeNullChecksAndExistenceChecksForOptionalFields() {
        assertThat(parser.inspect(
                "input.optionalBoolean == null && input.optionalNumber == null && exists(input.optionalNumber)",
                optionalFieldsSchema(), policy()).canonicalSource()).isEqualTo(
                        "input.optionalBoolean == nil && input.optionalNumber == nil && exists(input.optionalNumber)");
    }

    @Test
    void requiresIncludeCandidateToMatchTheDeclaredListElementType() {
        ExpressionContextSchema numericList = new ExpressionContextSchema("numeric-list", List.of(
                new ExpressionSchemaField(
                        "variables.values", ExpressionValueType.LIST, ExpressionValueType.NUMBER,
                        false, true, "PUBLIC"),
                new ExpressionSchemaField(
                        "input.numberCandidate", ExpressionValueType.NUMBER, null,
                        false, true, "PUBLIC"),
                new ExpressionSchemaField(
                        "input.stringCandidate", ExpressionValueType.STRING, null,
                        false, true, "PUBLIC")));

        assertThat(parser.inspect(
                "include(variables.values, input.numberCandidate)", numericList, policy())
                .resultType()).isEqualTo(ExpressionValueType.BOOLEAN);
        assertThatThrownBy(() -> parser.inspect(
                "include(variables.values, input.stringCandidate)", numericList, policy()))
                .isInstanceOf(ExpressionException.class)
                .extracting(throwable -> ((ExpressionException) throwable).code())
                .isEqualTo(ExpressionErrorCode.EXPRESSION_TYPE_MISMATCH);
    }

    private ExpressionContextSchema optionalFieldsSchema() {
        return new ExpressionContextSchema("optional-fields", List.of(
                new ExpressionSchemaField("input.optionalBoolean", ExpressionValueType.BOOLEAN,
                        null, false, false, "PUBLIC"),
                new ExpressionSchemaField("input.optionalNumber", ExpressionValueType.NUMBER,
                        null, false, false, "PUBLIC")));
    }
}
