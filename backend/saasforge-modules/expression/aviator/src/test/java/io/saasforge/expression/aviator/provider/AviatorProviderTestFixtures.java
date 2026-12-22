package io.saasforge.expression.aviator.provider;

import io.saasforge.expression.aviator.safev1.SafeV1CanonicalEmitter;
import io.saasforge.expression.aviator.safev1.SafeV1Parser;
import io.saasforge.expression.aviator.safev1.SafeV1TestFixtures;
import io.saasforge.expression.aviator.safev1.SafeV1TypeChecker;
import io.saasforge.expression.application.ExpressionDigestService;
import io.saasforge.expression.model.ExpectedResultType;
import io.saasforge.expression.model.ExpressionCompileRequest;
import io.saasforge.expression.model.ExpressionDefinition;
import io.saasforge.expression.model.ExpressionPlanIdentity;
import io.saasforge.expression.model.ExpressionScopeKey;
import io.saasforge.expression.model.PublishedExpressionPlan;
import io.saasforge.expression.policy.ExpressionPolicy;
import io.saasforge.expression.schema.ExpressionContextSchema;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

public final class AviatorProviderTestFixtures {
    public static AviatorSafeV1Provider provider() {
        return new AviatorSafeV1Provider(
                new AviatorSafeV1EvaluatorFactory(),
                new SafeV1Parser(),
                new SafeV1TypeChecker(),
                new SafeV1CanonicalEmitter(),
                new AviatorSafeV1FunctionRegistry(),
                new ExpressionDigestService());
    }

    public static ExpressionPlanIdentity requestIdentity() {
        return new ExpressionPlanIdentity(
                ExpressionScopeKey.app(11L), "template", "t-1", 1L,
                "component-a", "condition-a");
    }

    public static ExpressionCompileRequest request(String source) {
        return request(source, SafeV1TestFixtures.policy(), ExpectedResultType.BOOLEAN);
    }

    public static ExpressionCompileRequest request(
            String source,
            ExpressionPolicy policy,
            ExpectedResultType resultType) {
        return new ExpressionCompileRequest(
                requestIdentity(),
                new ExpressionDefinition("AVIATOR", "1", "SAFE_V1", source),
                SafeV1TestFixtures.schema(),
                policy,
                resultType);
    }

    public static Map<String, Object> validContext() {
        return Map.of(
                "input", Map.of(
                        "amount", new BigDecimal("10000"),
                        "applicantRegion", "HK"),
                "variables", Map.of("highRiskRegions", List.of("HK", "US")));
    }

    public static List<PublishedExpressionPlan> eachLockedFieldChanged(PublishedExpressionPlan plan) {
        ExpressionDefinition definition = plan.definition();
        return List.of(
                copy(plan, new ExpressionDefinition(
                        definition.providerCode(), definition.providerContractVersion(),
                        definition.dialectVersion(), definition.source() + " && true"),
                        plan.contextSchemaSnapshot(), plan.policySnapshot(),
                        plan.engineArtifactVersion(), plan.securityProfileVersion(),
                        plan.normalizedExpressionDigest(), plan.functionRegistryDigest(),
                        plan.contextSchemaDigest(), plan.policyDigest(), plan.resultType()),
                copy(plan, definition,
                        new ExpressionContextSchema(
                                "changed-schema-version", plan.contextSchemaSnapshot().fields()),
                        plan.policySnapshot(), plan.engineArtifactVersion(), plan.securityProfileVersion(),
                        plan.normalizedExpressionDigest(), plan.functionRegistryDigest(),
                        plan.contextSchemaDigest(), plan.policyDigest(), plan.resultType()),
                copy(plan, definition, plan.contextSchemaSnapshot(),
                        new ExpressionPolicy(
                                plan.policySnapshot().securityProfileVersion(),
                                plan.policySnapshot().trustLevel(),
                                plan.policySnapshot().allowedVariableRoots(),
                                Set.of("include", "contains"),
                                plan.policySnapshot().hardLimits()),
                        plan.engineArtifactVersion(), plan.securityProfileVersion(),
                        plan.normalizedExpressionDigest(), plan.functionRegistryDigest(),
                        plan.contextSchemaDigest(), plan.policyDigest(), plan.resultType()),
                copy(plan, new ExpressionDefinition(
                        "CEL", definition.providerContractVersion(),
                        definition.dialectVersion(), definition.source()),
                        plan.contextSchemaSnapshot(), plan.policySnapshot(),
                        plan.engineArtifactVersion(), plan.securityProfileVersion(),
                        plan.normalizedExpressionDigest(), plan.functionRegistryDigest(),
                        plan.contextSchemaDigest(), plan.policyDigest(), plan.resultType()),
                copy(plan, new ExpressionDefinition(
                        definition.providerCode(), "2", definition.dialectVersion(), definition.source()),
                        plan.contextSchemaSnapshot(), plan.policySnapshot(),
                        plan.engineArtifactVersion(), plan.securityProfileVersion(),
                        plan.normalizedExpressionDigest(), plan.functionRegistryDigest(),
                        plan.contextSchemaDigest(), plan.policyDigest(), plan.resultType()),
                copy(plan, new ExpressionDefinition(
                        definition.providerCode(), definition.providerContractVersion(),
                        "SAFE_V2", definition.source()),
                        plan.contextSchemaSnapshot(), plan.policySnapshot(),
                        plan.engineArtifactVersion(), plan.securityProfileVersion(),
                        plan.normalizedExpressionDigest(), plan.functionRegistryDigest(),
                        plan.contextSchemaDigest(), plan.policyDigest(), plan.resultType()),
                copy(plan, definition, plan.contextSchemaSnapshot(), plan.policySnapshot(),
                        "5.4.5", plan.securityProfileVersion(),
                        plan.normalizedExpressionDigest(), plan.functionRegistryDigest(),
                        plan.contextSchemaDigest(), plan.policyDigest(), plan.resultType()),
                copy(plan, definition, plan.contextSchemaSnapshot(), plan.policySnapshot(),
                        plan.engineArtifactVersion(), "AVIATOR_SAFE_V2",
                        plan.normalizedExpressionDigest(), plan.functionRegistryDigest(),
                        plan.contextSchemaDigest(), plan.policyDigest(), plan.resultType()),
                copy(plan, definition, plan.contextSchemaSnapshot(), plan.policySnapshot(),
                        plan.engineArtifactVersion(), plan.securityProfileVersion(),
                        "sha256:source-other", plan.functionRegistryDigest(),
                        plan.contextSchemaDigest(), plan.policyDigest(), plan.resultType()),
                copy(plan, definition, plan.contextSchemaSnapshot(), plan.policySnapshot(),
                        plan.engineArtifactVersion(), plan.securityProfileVersion(),
                        plan.normalizedExpressionDigest(), "sha256:functions-other",
                        plan.contextSchemaDigest(), plan.policyDigest(), plan.resultType()),
                copy(plan, definition, plan.contextSchemaSnapshot(), plan.policySnapshot(),
                        plan.engineArtifactVersion(), plan.securityProfileVersion(),
                        plan.normalizedExpressionDigest(), plan.functionRegistryDigest(),
                        "sha256:schema-other", plan.policyDigest(), plan.resultType()),
                copy(plan, definition, plan.contextSchemaSnapshot(), plan.policySnapshot(),
                        plan.engineArtifactVersion(), plan.securityProfileVersion(),
                        plan.normalizedExpressionDigest(), plan.functionRegistryDigest(),
                        plan.contextSchemaDigest(), "sha256:policy-other", plan.resultType()),
                copy(plan, definition, plan.contextSchemaSnapshot(), plan.policySnapshot(),
                        plan.engineArtifactVersion(), plan.securityProfileVersion(),
                        plan.normalizedExpressionDigest(), plan.functionRegistryDigest(),
                        plan.contextSchemaDigest(), plan.policyDigest(), ExpectedResultType.STRING));
    }

    private static PublishedExpressionPlan copy(
            PublishedExpressionPlan plan,
            ExpressionDefinition definition,
            ExpressionContextSchema schema,
            ExpressionPolicy policy,
            String artifact,
            String profile,
            String sourceDigest,
            String functionDigest,
            String schemaDigest,
            String policyDigest,
            ExpectedResultType resultType) {
        PublishedExpressionPlan copy = mock(PublishedExpressionPlan.class, delegatesTo(plan));
        when(copy.definition()).thenReturn(definition);
        when(copy.contextSchemaSnapshot()).thenReturn(schema);
        when(copy.policySnapshot()).thenReturn(policy);
        when(copy.engineArtifactVersion()).thenReturn(artifact);
        when(copy.securityProfileVersion()).thenReturn(profile);
        when(copy.normalizedExpressionDigest()).thenReturn(sourceDigest);
        when(copy.functionRegistryDigest()).thenReturn(functionDigest);
        when(copy.contextSchemaDigest()).thenReturn(schemaDigest);
        when(copy.policyDigest()).thenReturn(policyDigest);
        when(copy.resultType()).thenReturn(resultType);
        return copy;
    }

    private AviatorProviderTestFixtures() {
    }
}
