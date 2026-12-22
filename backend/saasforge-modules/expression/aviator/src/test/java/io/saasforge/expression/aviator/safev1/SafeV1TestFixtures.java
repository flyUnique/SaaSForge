package io.saasforge.expression.aviator.safev1;

import io.saasforge.expression.error.ExpressionErrorCode;
import io.saasforge.expression.error.ExpressionException;
import io.saasforge.expression.policy.ExpressionHardLimits;
import io.saasforge.expression.policy.ExpressionPolicy;
import io.saasforge.expression.policy.ExpressionTrustLevel;
import io.saasforge.expression.schema.ExpressionContextSchema;
import io.saasforge.expression.schema.ExpressionSchemaField;
import io.saasforge.expression.schema.ExpressionValueType;

import java.util.Collections;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

public final class SafeV1TestFixtures {
    public static ExpressionContextSchema schema() {
        return new ExpressionContextSchema("safe-v1-schema", List.of(
                field("input.amount", ExpressionValueType.NUMBER, false),
                field("input.applicantRegion", ExpressionValueType.STRING, false),
                field("variables.highRiskRegions", ExpressionValueType.LIST, false),
                field("input.optionalValue", ExpressionValueType.STRING, true)));
    }

    public static ExpressionPolicy policy() {
        return new ExpressionPolicy(
                "AVIATOR_SAFE_V1",
                ExpressionTrustLevel.UNTRUSTED_AUTHOR,
                Set.of("input", "workflow", "variables", "evaluation"),
                Set.of("include", "contains", "exists"),
                ExpressionHardLimits.defaults());
    }

    public static void assertRejected(
            SafeV1Parser parser,
            String source,
            ExpressionErrorCode expected) {
        assertThatThrownBy(() -> parser.inspect(source, schema(), policy()))
                .isInstanceOf(ExpressionException.class)
                .extracting(exception -> ((ExpressionException) exception).code())
                .isEqualTo(expected);
    }

    public static String orChain(int terms) {
        return String.join(" || ", Collections.nCopies(terms, "true"));
    }

    private static ExpressionSchemaField field(
            String path,
            ExpressionValueType type,
            boolean nullable) {
        ExpressionValueType elementType = type == ExpressionValueType.LIST
                ? ExpressionValueType.STRING
                : null;
        return new ExpressionSchemaField(
                path, type, elementType, nullable, !nullable, "PUBLIC");
    }

    private SafeV1TestFixtures() {
    }
}
