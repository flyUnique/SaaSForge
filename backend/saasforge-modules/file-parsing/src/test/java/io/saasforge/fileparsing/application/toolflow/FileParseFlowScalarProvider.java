package io.saasforge.fileparsing.application.toolflow;

import io.saasforge.expression.application.ExpressionDigestService;
import io.saasforge.expression.model.CompiledExpression;
import io.saasforge.expression.model.ExpectedResultType;
import io.saasforge.expression.model.ExpressionAuthoringProfile;
import io.saasforge.expression.model.ExpressionCapabilities;
import io.saasforge.expression.model.ExpressionCompilation;
import io.saasforge.expression.model.ExpressionCompileRequest;
import io.saasforge.expression.model.ExpressionEvaluationReceipt;
import io.saasforge.expression.model.ExpressionEvaluationRequest;
import io.saasforge.expression.model.ExpressionEvaluationResult;
import io.saasforge.expression.model.ExpressionExecutionMode;
import io.saasforge.expression.model.ExpressionImplementationManifest;
import io.saasforge.expression.model.ExpressionProviderCoordinates;
import io.saasforge.expression.model.ExpressionProviderDescriptor;
import io.saasforge.expression.model.PublishedExpressionPlan;
import io.saasforge.expression.policy.ExpressionHardLimits;
import io.saasforge.expression.policy.ExpressionPolicy;
import io.saasforge.expression.policy.ExpressionTrustLevel;
import io.saasforge.expression.port.ExpressionEngineProvider;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/** Actual literal-only scalar provider for extension contract tests. */
final class FileParseFlowScalarProvider implements ExpressionEngineProvider {
    private final ExpressionDigestService digests = new ExpressionDigestService();
    @Override public ExpressionProviderDescriptor descriptor() {
        var policy = new ExpressionPolicy("LITERAL_V1", ExpressionTrustLevel.UNTRUSTED_AUTHOR,
                Set.of("input"), Set.of(), ExpressionHardLimits.defaults());
        return new ExpressionProviderDescriptor(new ExpressionProviderCoordinates("TEST_LITERAL", "1", "LITERAL_V1"),
                "LITERAL_V1", "test-1", Optional.of(new ExpressionAuthoringProfile(policy, Set.of("LITERAL"), ExpressionExecutionMode.IN_PROCESS_SYNCHRONOUS)),
                new ExpressionCapabilities(Set.of(ExpectedResultType.NUMBER, ExpectedResultType.STRING), true, Set.of(),
                        new ExpressionImplementationManifest(Map.of("test-literal", "sha256:" + "a".repeat(64)), Map.of(), Map.of())));
    }
    @Override public ExpressionCompilation compile(ExpressionCompileRequest request) {
        if (!descriptor().capabilities().supportedResultTypes().contains(request.expectedResultType())) throw new IllegalArgumentException("unsupported literal result");
        var plan = new PublishedExpressionPlan(request.definition(), request.contextSchema(), request.policy(), "test-1", "LITERAL_V1",
                digests.normalizedExpressionDigest(request.definition().source()), digests.functionRegistryDigest(request.policy().allowedFunctions()),
                digests.contextSchemaDigest(request.contextSchema()), digests.policyDigest(request.policy()), request.expectedResultType());
        return new ExpressionCompilation(plan, rehydrate(plan), List.of());
    }
    @Override public CompiledExpression rehydrate(PublishedExpressionPlan plan) {
        Object value = plan.resultType() == ExpectedResultType.NUMBER ? new BigDecimal(plan.definition().source()) : plan.definition().source();
        return new Literal(descriptor().coordinates(), plan.normalizedExpressionDigest(), plan.policyDigest(), value);
    }
    @Override public ExpressionEvaluationResult evaluate(CompiledExpression compiled, ExpressionEvaluationRequest request) {
        var literal = (Literal) compiled;
        return new ExpressionEvaluationResult(literal.value(), new ExpressionEvaluationReceipt("TEST_LITERAL", "LITERAL_V1", "LITERAL_V1",
                literal.normalizedExpressionDigest(), literal.policyDigest(), 0, "SUCCESS"));
    }
    private record Literal(ExpressionProviderCoordinates coordinates, String normalizedExpressionDigest, String policyDigest, Object value) implements CompiledExpression {
        @Override public int estimatedWeightBytes() { return 128; }
    }
}
