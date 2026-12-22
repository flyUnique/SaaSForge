package io.saasforge.expression.support;

import io.saasforge.expression.model.CompiledExpression;
import io.saasforge.expression.model.ExpressionCompilation;
import io.saasforge.expression.model.ExpressionCompileRequest;
import io.saasforge.expression.model.ExpressionEvaluationRequest;
import io.saasforge.expression.model.ExpressionEvaluationResult;
import io.saasforge.expression.model.ExpressionPlanCacheKey;
import io.saasforge.expression.model.ExpressionPlanIdentity;
import io.saasforge.expression.model.ExpressionProviderCoordinates;
import io.saasforge.expression.model.ExpressionProviderDescriptor;
import io.saasforge.expression.model.PublishedExpressionPlan;
import io.saasforge.expression.model.ExpressionScopeKey;
import io.saasforge.expression.port.ExpressionEngineProvider;

import java.util.List;

public final class ExpressionTestFixtures {

    public static ExpressionPlanCacheKey cacheKey(ExpressionScopeKey scope) {
        return new ExpressionPlanCacheKey(
                new ExpressionPlanIdentity(scope, "template", "t-1", 1L, "component-a", "expression-a"),
                "AVIATOR", "1", "SAFE_V1", "AVIATOR_SAFE_V1", "5.4.4",
                "sha256:functions", "sha256:schema", "sha256:policy", "sha256:source");
    }

    public static List<ExpressionPlanCacheKey> eachSingleFieldChanged(ExpressionPlanCacheKey key) {
        return List.of(
                copy(identity(ExpressionScopeKey.app(99L), "template", "t-1", 1L, "component-a", "expression-a"), key),
                copy(identity(key.identity().scope(), "other", "t-1", 1L, "component-a", "expression-a"), key),
                copy(identity(key.identity().scope(), "template", "t-2", 1L, "component-a", "expression-a"), key),
                copy(identity(key.identity().scope(), "template", "t-1", 2L, "component-a", "expression-a"), key),
                copy(identity(key.identity().scope(), "template", "t-1", 1L, "component-b", "expression-a"), key),
                copy(identity(key.identity().scope(), "template", "t-1", 1L, "component-a", "expression-b"), key),
                semantic(key, "CEL", key.providerContractVersion(), key.dialectVersion(), key.securityProfileVersion(), key.engineArtifactVersion(), key.functionRegistryDigest(), key.contextSchemaDigest(), key.policyDigest(), key.normalizedExpressionDigest()),
                semantic(key, key.providerCode(), "2", key.dialectVersion(), key.securityProfileVersion(), key.engineArtifactVersion(), key.functionRegistryDigest(), key.contextSchemaDigest(), key.policyDigest(), key.normalizedExpressionDigest()),
                semantic(key, key.providerCode(), key.providerContractVersion(), "SAFE_V2", key.securityProfileVersion(), key.engineArtifactVersion(), key.functionRegistryDigest(), key.contextSchemaDigest(), key.policyDigest(), key.normalizedExpressionDigest()),
                semantic(key, key.providerCode(), key.providerContractVersion(), key.dialectVersion(), "PROFILE_V2", key.engineArtifactVersion(), key.functionRegistryDigest(), key.contextSchemaDigest(), key.policyDigest(), key.normalizedExpressionDigest()),
                semantic(key, key.providerCode(), key.providerContractVersion(), key.dialectVersion(), key.securityProfileVersion(), "5.4.5", key.functionRegistryDigest(), key.contextSchemaDigest(), key.policyDigest(), key.normalizedExpressionDigest()),
                semantic(key, key.providerCode(), key.providerContractVersion(), key.dialectVersion(), key.securityProfileVersion(), key.engineArtifactVersion(), "sha256:functions-2", key.contextSchemaDigest(), key.policyDigest(), key.normalizedExpressionDigest()),
                semantic(key, key.providerCode(), key.providerContractVersion(), key.dialectVersion(), key.securityProfileVersion(), key.engineArtifactVersion(), key.functionRegistryDigest(), "sha256:schema-2", key.policyDigest(), key.normalizedExpressionDigest()),
                semantic(key, key.providerCode(), key.providerContractVersion(), key.dialectVersion(), key.securityProfileVersion(), key.engineArtifactVersion(), key.functionRegistryDigest(), key.contextSchemaDigest(), "sha256:policy-2", key.normalizedExpressionDigest()),
                semantic(key, key.providerCode(), key.providerContractVersion(), key.dialectVersion(), key.securityProfileVersion(), key.engineArtifactVersion(), key.functionRegistryDigest(), key.contextSchemaDigest(), key.policyDigest(), "sha256:source-2"));
    }

    public static CompiledExpression compiled(String digest) {
        return new CompiledExpression() {
            @Override
            public ExpressionProviderCoordinates coordinates() {
                return new ExpressionProviderCoordinates("AVIATOR", "1", "SAFE_V1");
            }

            @Override
            public String normalizedExpressionDigest() {
                return digest;
            }

            @Override
            public int estimatedWeightBytes() {
                return 1024;
            }
        };
    }

    public static ExpressionEngineProvider provider(String provider, String contract, String dialect) {
        ExpressionProviderDescriptor descriptor = new ExpressionProviderDescriptor(
                new ExpressionProviderCoordinates(provider, contract, dialect),
                "TEST_PROFILE",
                "test-artifact", java.util.Optional.empty(), testCapabilities());
        return new ExpressionEngineProvider() {
            @Override
            public ExpressionProviderDescriptor descriptor() {
                return descriptor;
            }

            @Override
            public ExpressionCompilation compile(ExpressionCompileRequest request) {
                throw new UnsupportedOperationException("registry fixture");
            }

            @Override
            public CompiledExpression rehydrate(PublishedExpressionPlan plan) {
                throw new UnsupportedOperationException("registry fixture");
            }

            @Override
            public ExpressionEvaluationResult evaluate(
                    CompiledExpression compiled,
                    ExpressionEvaluationRequest request) {
                throw new UnsupportedOperationException("registry fixture");
            }
        };
    }

    private static ExpressionPlanCacheKey copy(ExpressionPlanIdentity identity, ExpressionPlanCacheKey key) {
        return semantic(key, identity, key.providerCode(), key.providerContractVersion(), key.dialectVersion(),
                key.securityProfileVersion(), key.engineArtifactVersion(), key.functionRegistryDigest(),
                key.contextSchemaDigest(), key.policyDigest(), key.normalizedExpressionDigest());
    }

    private static ExpressionPlanCacheKey semantic(
            ExpressionPlanCacheKey key, String provider, String contract, String dialect, String profile,
            String artifact, String functions, String schema, String policy, String source) {
        return semantic(key, key.identity(), provider, contract, dialect, profile, artifact, functions, schema, policy, source);
    }

    private static ExpressionPlanCacheKey semantic(
            ExpressionPlanCacheKey ignored, ExpressionPlanIdentity identity, String provider, String contract,
            String dialect, String profile, String artifact, String functions, String schema, String policy,
            String source) {
        return new ExpressionPlanCacheKey(identity, provider, contract, dialect, profile, artifact, functions, schema, policy, source);
    }

    private static ExpressionPlanIdentity identity(ExpressionScopeKey scope, String namespace, String id,
                                                     long version, String component, String expression) {
        return new ExpressionPlanIdentity(scope, namespace, id, version, component, expression);
    }

    private ExpressionTestFixtures() {
    }

    private static io.saasforge.expression.model.ExpressionCapabilities testCapabilities() {
        return new io.saasforge.expression.model.ExpressionCapabilities(
                java.util.Set.of(io.saasforge.expression.model.ExpectedResultType.BOOLEAN), true, java.util.Set.of(),
                new io.saasforge.expression.model.ExpressionImplementationManifest(
                        java.util.Map.of("test-provider", "sha256:" + "a".repeat(64)), java.util.Map.of(), java.util.Map.of()));
    }
}
