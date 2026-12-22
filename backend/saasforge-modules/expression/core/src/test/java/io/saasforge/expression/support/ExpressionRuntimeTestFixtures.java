package io.saasforge.expression.support;

import io.saasforge.expression.application.ExpressionDigestService;
import io.saasforge.expression.model.ExpectedResultType;
import io.saasforge.expression.model.ExpressionCompileRequest;
import io.saasforge.expression.model.ExpressionDefinition;
import io.saasforge.expression.model.ExpressionEvaluationRequest;
import io.saasforge.expression.model.ExpressionPlanIdentity;
import io.saasforge.expression.model.ExpressionScopeKey;
import io.saasforge.expression.model.PublishedExpressionPlan;
import io.saasforge.expression.policy.ExpressionHardLimits;
import io.saasforge.expression.policy.ExpressionPolicy;
import io.saasforge.expression.policy.ExpressionTrustLevel;
import io.saasforge.expression.schema.ExpressionContextSchema;
import io.saasforge.expression.schema.ExpressionSchemaField;
import io.saasforge.expression.schema.ExpressionValueType;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class ExpressionRuntimeTestFixtures {

    public static ExpressionPlanIdentity identity() {
        return new ExpressionPlanIdentity(
                ExpressionScopeKey.app(11L), "template", "t-1", 1L,
                "component-a", "condition-a");
    }

    public static ExpressionCompileRequest compileRequest() {
        return new ExpressionCompileRequest(
                identity(),
                new ExpressionDefinition("AVIATOR", "1", "SAFE_V1", "input.amount >= 10"),
                schema(),
                new ExpressionPolicy(
                        "AVIATOR_SAFE_V1",
                        ExpressionTrustLevel.UNTRUSTED_AUTHOR,
                        Set.of("input"),
                        Set.of("include", "contains", "exists"),
                        ExpressionHardLimits.defaults()),
                ExpectedResultType.BOOLEAN);
    }

    public static ExpressionContextSchema schema() {
        return new ExpressionContextSchema(
                "schema-v1",
                List.of(new ExpressionSchemaField(
                        "input.amount", ExpressionValueType.NUMBER, null,
                        false, true, "PUBLIC")));
    }

    public static Map<String, Object> validContext() {
        return Map.of("input", Map.of("amount", new BigDecimal("10")));
    }

    public static ExpressionEvaluationRequest evaluationRequest() {
        return new ExpressionEvaluationRequest(identity(), validContext());
    }

    public static PublishedExpressionPlan publishedPlan() {
        ExpressionCompileRequest request = compileRequest();
        ExpressionDigestService digests = new ExpressionDigestService();
        return new PublishedExpressionPlan(
                request.definition(), request.contextSchema(), request.policy(),
                "5.4.4", request.policy().securityProfileVersion(),
                digests.normalizedExpressionDigest(request.definition().source()),
                digests.functionRegistryDigest(request.policy().allowedFunctions()),
                digests.contextSchemaDigest(request.contextSchema()),
                digests.policyDigest(request.policy()), request.expectedResultType());
    }

    private ExpressionRuntimeTestFixtures() {
    }
}
