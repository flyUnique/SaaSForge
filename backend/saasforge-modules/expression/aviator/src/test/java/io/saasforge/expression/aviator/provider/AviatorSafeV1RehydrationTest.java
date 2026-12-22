package io.saasforge.expression.aviator.provider;

import io.saasforge.expression.aviator.safev1.SafeV1TestFixtures;
import io.saasforge.expression.application.ExpressionDigestService;
import io.saasforge.expression.error.ExpressionErrorCode;
import io.saasforge.expression.error.ExpressionException;
import io.saasforge.expression.model.CompiledExpression;
import io.saasforge.expression.model.ExpressionDefinition;
import io.saasforge.expression.model.ExpressionEvaluationRequest;
import io.saasforge.expression.model.PublishedExpressionPlan;
import io.saasforge.expression.policy.ExpressionPolicy;
import io.saasforge.expression.schema.ExpressionContextSchema;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static io.saasforge.expression.aviator.provider.AviatorProviderTestFixtures.eachLockedFieldChanged;
import static io.saasforge.expression.aviator.provider.AviatorProviderTestFixtures.provider;
import static io.saasforge.expression.aviator.provider.AviatorProviderTestFixtures.request;
import static io.saasforge.expression.aviator.provider.AviatorProviderTestFixtures.requestIdentity;
import static io.saasforge.expression.aviator.provider.AviatorProviderTestFixtures.validContext;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AviatorSafeV1RehydrationTest {
    private final ExpressionDigestService digests = new ExpressionDigestService();
    private final AviatorSafeV1Provider provider = provider();

    @Test
    void rehydratesOnlyExactSourceArtifactProfileAndDigests() {
        PublishedExpressionPlan plan = provider.compile(request("input.amount >= 10")).publishedPlan();
        assertThat(provider.rehydrate(plan).normalizedExpressionDigest())
                .isEqualTo(plan.normalizedExpressionDigest());

        for (PublishedExpressionPlan changed : eachLockedFieldChanged(plan)) {
            assertThatThrownBy(() -> provider.rehydrate(changed))
                    .isInstanceOf(ExpressionException.class)
                    .extracting(exception -> ((ExpressionException) exception).code())
                    .isEqualTo(ExpressionErrorCode.EXPRESSION_PLAN_DIGEST_MISMATCH);
        }
    }

    @Test
    void rehydratedPlanEvaluatesWithoutRuntimeOrAuthorConfiguration() {
        PublishedExpressionPlan plan = provider.compile(request(
                "input.amount >= 10000 && include(variables.highRiskRegions, input.applicantRegion)"))
                .publishedPlan();

        CompiledExpression rehydrated = provider.rehydrate(plan);

        assertThat(provider.evaluate(
                rehydrated, new ExpressionEvaluationRequest(requestIdentity(), validContext())).value())
                .isEqualTo(Boolean.TRUE);
    }

    @Test
    void functionDigestComesFromCurrentExactProviderRegistry() {
        PublishedExpressionPlan plan = provider.compile(request("input.amount >= 10")).publishedPlan();
        assertThat(plan.functionRegistryDigest())
                .isEqualTo(digests.functionRegistryDigest(Set.of("include", "contains", "exists")));

        ExpressionPolicy narrowedPolicy = new ExpressionPolicy(
                plan.policySnapshot().securityProfileVersion(),
                plan.policySnapshot().trustLevel(),
                plan.policySnapshot().allowedVariableRoots(),
                Set.of("include"),
                plan.policySnapshot().hardLimits());
        PublishedExpressionPlan staleRegistryPlan = new PublishedExpressionPlan(
                plan.definition(), plan.contextSchemaSnapshot(), narrowedPolicy,
                plan.engineArtifactVersion(), plan.securityProfileVersion(),
                plan.normalizedExpressionDigest(), digests.functionRegistryDigest(Set.of("include")),
                plan.contextSchemaDigest(), digests.policyDigest(narrowedPolicy), plan.resultType());

        assertThatThrownBy(() -> provider.rehydrate(staleRegistryPlan))
                .isInstanceOf(ExpressionException.class)
                .extracting(exception -> ((ExpressionException) exception).code())
                .isEqualTo(ExpressionErrorCode.EXPRESSION_PLAN_DIGEST_MISMATCH);
    }

    @Test
    void reparseAndTypeCheckPersistedCanonicalSourceAgainstSnapshots() {
        PublishedExpressionPlan plan = provider.compile(request("input.amount >= 10")).publishedPlan();
        ExpressionContextSchema missingFieldSchema = new ExpressionContextSchema(
                "missing-field", List.of());
        PublishedExpressionPlan incompatible = new PublishedExpressionPlan(
                plan.definition(), missingFieldSchema, plan.policySnapshot(),
                plan.engineArtifactVersion(), plan.securityProfileVersion(),
                plan.normalizedExpressionDigest(), plan.functionRegistryDigest(),
                digests.contextSchemaDigest(missingFieldSchema), plan.policyDigest(), plan.resultType());

        assertThatThrownBy(() -> provider.rehydrate(incompatible))
                .isInstanceOf(ExpressionException.class)
                .extracting(exception -> ((ExpressionException) exception).code())
                .isEqualTo(ExpressionErrorCode.EXPRESSION_REFERENCE_INVALID);
    }

    @Test
    void rejectsNonCanonicalPersistedSourceEvenWhenItsDigestMatches() {
        PublishedExpressionPlan plan = provider.compile(request("input.amount >= 10")).publishedPlan();
        ExpressionDefinition nonCanonical = new ExpressionDefinition(
                "AVIATOR", "1", "SAFE_V1", "input.amount>=10");
        PublishedExpressionPlan changed = new PublishedExpressionPlan(
                nonCanonical, SafeV1TestFixtures.schema(), SafeV1TestFixtures.policy(),
                plan.engineArtifactVersion(), plan.securityProfileVersion(),
                digests.normalizedExpressionDigest(nonCanonical.source()), plan.functionRegistryDigest(),
                plan.contextSchemaDigest(), plan.policyDigest(), plan.resultType());

        assertThatThrownBy(() -> provider.rehydrate(changed))
                .isInstanceOf(ExpressionException.class)
                .extracting(exception -> ((ExpressionException) exception).code())
                .isEqualTo(ExpressionErrorCode.EXPRESSION_PLAN_DIGEST_MISMATCH);
    }
}
