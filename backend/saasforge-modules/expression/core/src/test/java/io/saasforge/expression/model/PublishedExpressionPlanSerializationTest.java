package io.saasforge.expression.model;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.expression.application.ExpressionDigestService;
import io.saasforge.expression.error.ExpressionErrorCode;
import io.saasforge.expression.error.ExpressionException;
import io.saasforge.expression.policy.ExpressionHardLimits;
import io.saasforge.expression.policy.ExpressionPolicy;
import io.saasforge.expression.policy.ExpressionTrustLevel;
import io.saasforge.expression.schema.ExpressionContextSchema;
import io.saasforge.expression.schema.ExpressionSchemaField;
import io.saasforge.expression.schema.ExpressionValueType;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PublishedExpressionPlanSerializationTest {
    private final ExpressionDigestService digests = new ExpressionDigestService();

    @Test
    void publishedPlanPersistsOnlyCanonicalDeclarationsAndNeverOpaqueOrRuntimeValues() throws Exception {
        ObjectMapper objectMapper = new tools.jackson.databind.json.JsonMapper().rebuild().findAndAddModules().build();
        PublishedExpressionPlan plan = publishedPlan(
                "input.amount >= 10",
                schema(false),
                policy(Set.of("include", "contains", "exists")));

        String json = objectMapper.writeValueAsString(plan);
        PublishedExpressionPlan decoded = objectMapper.readValue(json, PublishedExpressionPlan.class);

        assertThat(decoded).isEqualTo(plan);
        assertThat(decoded.definition().source()).isEqualTo("input.amount >= 10");
        assertThat(decoded.contextSchemaSnapshot()).isEqualTo(schema(false));
        assertThat(decoded.policySnapshot()).isEqualTo(
                policy(Set.of("include", "contains", "exists")));
        assertThat(json)
                .doesNotContain("compiledExpression")
                .doesNotContain("com.googlecode.aviator")
                .doesNotContain("runtimeContext")
                .doesNotContain("customer-value");
    }

    @Test
    void collectionElementTypeRoundTripsAndChangesTheSchemaDigest() throws Exception {
        ObjectMapper objectMapper = new tools.jackson.databind.json.JsonMapper().rebuild().findAndAddModules().build();
        ExpressionContextSchema numbers = new ExpressionContextSchema("list-v1", List.of(
                new ExpressionSchemaField(
                        "variables.values", ExpressionValueType.LIST, ExpressionValueType.NUMBER,
                        false, true, "INTERNAL")));
        ExpressionContextSchema strings = new ExpressionContextSchema("list-v1", List.of(
                new ExpressionSchemaField(
                        "variables.values", ExpressionValueType.LIST, ExpressionValueType.STRING,
                        false, true, "INTERNAL")));

        String json = objectMapper.writeValueAsString(numbers);
        ExpressionContextSchema decoded = objectMapper.readValue(json, ExpressionContextSchema.class);

        assertThat(decoded).isEqualTo(numbers);
        assertThat(json).contains("\"elementType\":\"NUMBER\"");
        assertThat(digests.contextSchemaDigest(numbers))
                .isNotEqualTo(digests.contextSchemaDigest(strings));
    }

    @Test
    void reportsTamperedPlanDigestsThroughTheStableErrorContract() {
        ExpressionContextSchema schema = schema(false);
        ExpressionPolicy policy = policy(Set.of("include", "contains", "exists"));

        assertThatThrownBy(() -> new PublishedExpressionPlan(
                new ExpressionDefinition("AVIATOR", "1", "SAFE_V1", "input.amount >= 10"),
                schema,
                policy,
                "5.4.4",
                "AVIATOR_SAFE_V1",
                "sha256:tampered",
                digests.functionRegistryDigest(policy.allowedFunctions()),
                digests.contextSchemaDigest(schema),
                digests.policyDigest(policy),
                ExpectedResultType.BOOLEAN))
                .isInstanceOf(ExpressionException.class)
                .extracting(exception -> ((ExpressionException) exception).code())
                .isEqualTo(ExpressionErrorCode.EXPRESSION_PLAN_DIGEST_MISMATCH);
    }

    @Test
    void rejectsAPlanWhoseAdvertisedProfileDiffersFromItsPolicySnapshot() {
        ExpressionContextSchema schema = schema(false);
        ExpressionPolicy policy = policy(Set.of("include", "contains", "exists"));

        assertThatThrownBy(() -> new PublishedExpressionPlan(
                new ExpressionDefinition("AVIATOR", "1", "SAFE_V1", "input.amount >= 10"),
                schema,
                policy,
                "5.4.4",
                "OTHER_PROFILE",
                digests.normalizedExpressionDigest("input.amount >= 10"),
                digests.functionRegistryDigest(policy.allowedFunctions()),
                digests.contextSchemaDigest(schema),
                digests.policyDigest(policy),
                ExpectedResultType.BOOLEAN))
                .isInstanceOf(ExpressionException.class)
                .extracting(exception -> ((ExpressionException) exception).code())
                .isEqualTo(ExpressionErrorCode.EXPRESSION_PLAN_DIGEST_MISMATCH);
    }

    private PublishedExpressionPlan publishedPlan(
            String canonicalSource,
            ExpressionContextSchema schema,
            ExpressionPolicy policy) {
        ExpressionDefinition definition =
                new ExpressionDefinition("AVIATOR", "1", "SAFE_V1", canonicalSource);
        return new PublishedExpressionPlan(
                definition,
                schema,
                policy,
                "5.4.4",
                "AVIATOR_SAFE_V1",
                digests.normalizedExpressionDigest(canonicalSource),
                digests.functionRegistryDigest(Set.of("include", "contains", "exists")),
                digests.contextSchemaDigest(schema),
                digests.policyDigest(policy),
                ExpectedResultType.BOOLEAN);
    }

    private static ExpressionContextSchema schema(boolean nullable) {
        return new ExpressionContextSchema("1", List.of(
                new ExpressionSchemaField(
                        "input.amount", ExpressionValueType.NUMBER, null,
                        nullable, true, "INTERNAL")));
    }

    private static ExpressionPolicy policy(Set<String> functions) {
        return new ExpressionPolicy(
                "AVIATOR_SAFE_V1",
                ExpressionTrustLevel.UNTRUSTED_AUTHOR,
                Set.of("input", "workflow", "variables", "evaluation"),
                functions,
                ExpressionHardLimits.defaults());
    }
}
