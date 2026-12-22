package io.saasforge.expression.model;

import io.saasforge.expression.schema.ExpressionValueType;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ExpressionCapabilitiesTest {
    @Test void implementationAndSignatureChangesAlterTheFrozenCapabilityDigest() {
        var code = new LinkedHashMap<String, String>(Map.of("engine", "sha256:" + "a".repeat(64)));
        var first = new ExpressionImplementationManifest(code, Map.of("runtime", "sha256:" + "b".repeat(64)), Map.of("policy", "sha256:" + "c".repeat(64)));
        code.put("engine", "sha256:" + "d".repeat(64));
        var changed = new ExpressionImplementationManifest(code, first.algorithmDependencies(), first.configuration());
        var capability = new ExpressionCapabilities(Set.of(ExpectedResultType.BOOLEAN), true, Set.of(signature(false)), first);
        assertThat(first.codeArtifacts().get("engine")).isEqualTo("sha256:" + "a".repeat(64));
        assertThat(capability.digest()).isNotEqualTo(new ExpressionCapabilities(Set.of(ExpectedResultType.BOOLEAN), true, Set.of(signature(false)), changed).digest());
        assertThat(capability.digest()).isNotEqualTo(new ExpressionCapabilities(Set.of(ExpectedResultType.BOOLEAN), true, Set.of(signature(true)), first).digest());
        assertThatThrownBy(() -> first.codeArtifacts().clear()).isInstanceOf(UnsupportedOperationException.class);
    }

    @Test void capabilitiesRequireAnActualImplementationAndNonemptyResultTypes() {
        assertThatThrownBy(() -> new ExpressionImplementationManifest(Map.of(), Map.of(), Map.of())).isInstanceOf(IllegalArgumentException.class);
        var implementation = new ExpressionImplementationManifest(Map.of("engine", "sha256:" + "a".repeat(64)), Map.of(), Map.of());
        assertThatThrownBy(() -> new ExpressionCapabilities(Set.of(), true, Set.of(), implementation)).isInstanceOf(IllegalArgumentException.class);
        var scalarExtension = new ExpressionCapabilities(Set.of(ExpectedResultType.NUMBER, ExpectedResultType.STRING), true, Set.of(), implementation);
        assertThat(scalarExtension.supportedResultTypes()).containsExactlyInAnyOrder(ExpectedResultType.NUMBER, ExpectedResultType.STRING);
    }

    @Test void aScalarProviderCompilesRehydratesAndEvaluatesThroughTheSharedRuntime() {
        var provider = new LiteralProvider();
        var registry = io.saasforge.expression.registry.ExpressionEngineRegistry.from(List.of(provider));
        var cache = new io.saasforge.expression.adapter.cache.CaffeineExpressionPlanCache(
                io.saasforge.expression.adapter.cache.ExpressionCacheLimits.DEFAULTS);
        try (var compileExecutor = io.saasforge.expression.runtime.BoundedExpressionExecutor.compile(
                io.saasforge.expression.runtime.ExpressionExecutionLimits.compileDefaults());
             var evaluationExecutor = io.saasforge.expression.runtime.BoundedExpressionExecutor.evaluation(
                     io.saasforge.expression.runtime.ExpressionExecutionLimits.evaluationDefaults())) {
            var metrics = org.mockito.Mockito.mock(io.saasforge.expression.port.ExpressionMetrics.class);
            var compiler = new io.saasforge.expression.application.DefaultExpressionCompiler(registry, cache, compileExecutor, metrics);
            var evaluator = new io.saasforge.expression.application.DefaultExpressionEvaluator(registry, cache,
                    new io.saasforge.expression.application.ExpressionContextSanitizer(), compileExecutor, evaluationExecutor, metrics);
            var identity = new ExpressionPlanIdentity(ExpressionScopeKey.app(21L), "test-literal", "literal", 1L, "value", "result");
            var policy = new io.saasforge.expression.policy.ExpressionPolicy("LITERAL_V1",
                    io.saasforge.expression.policy.ExpressionTrustLevel.UNTRUSTED_AUTHOR, Set.of("input"), Set.of(),
                    io.saasforge.expression.policy.ExpressionHardLimits.defaults());
            for (var type : List.of(ExpectedResultType.NUMBER, ExpectedResultType.STRING)) {
                String source = type == ExpectedResultType.NUMBER ? "12.50" : "value";
                var plan = compiler.compile(new ExpressionCompileRequest(identity,
                        new ExpressionDefinition("TEST_LITERAL", "1", "LITERAL_V1", source),
                        new io.saasforge.expression.schema.ExpressionContextSchema("1", List.of()), policy, type));
                cache.invalidateIdentity(identity);
                Object expected = type == ExpectedResultType.NUMBER ? new java.math.BigDecimal("12.50") : "value";
                assertThat(evaluator.evaluate(plan, new ExpressionEvaluationRequest(identity, Map.of())).value()).isEqualTo(expected);
            }
        }
    }

    private static final class LiteralProvider implements io.saasforge.expression.port.ExpressionEngineProvider {
        private final io.saasforge.expression.application.ExpressionDigestService digests = new io.saasforge.expression.application.ExpressionDigestService();
        @Override public ExpressionProviderDescriptor descriptor() {
            return new ExpressionProviderDescriptor(new ExpressionProviderCoordinates("TEST_LITERAL", "1", "LITERAL_V1"),
                    "LITERAL_V1", "test-1", java.util.Optional.empty(),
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
            Object value = plan.resultType() == ExpectedResultType.NUMBER ? new java.math.BigDecimal(plan.definition().source()) : plan.definition().source();
            return new LiteralCompiled(descriptor().coordinates(), plan.normalizedExpressionDigest(), value);
        }
        @Override public ExpressionEvaluationResult evaluate(CompiledExpression compiled, ExpressionEvaluationRequest request) {
            return new ExpressionEvaluationResult(((LiteralCompiled) compiled).value(), new ExpressionEvaluationReceipt("TEST_LITERAL", "LITERAL_V1", "LITERAL_V1",
                    compiled.normalizedExpressionDigest(), "test-policy", 0, "SUCCESS"));
        }
    }
    private record LiteralCompiled(ExpressionProviderCoordinates coordinates, String normalizedExpressionDigest, Object value) implements CompiledExpression {
        @Override public int estimatedWeightBytes() { return 128; }
    }

    private static ExpressionFunctionSignature signature(boolean nullable) {
        return new ExpressionFunctionSignature("exists", List.of(new ExpressionFunctionSignature.Parameter("value", Set.of(ExpressionValueType.STRING), Set.of(), nullable, null)), ExpectedResultType.BOOLEAN, true);
    }
}
