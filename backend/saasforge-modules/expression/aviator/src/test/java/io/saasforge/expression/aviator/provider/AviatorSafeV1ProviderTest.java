package io.saasforge.expression.aviator.provider;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.expression.error.ExpressionErrorCode;
import io.saasforge.expression.error.ExpressionException;
import io.saasforge.expression.model.CompiledExpression;
import io.saasforge.expression.model.ExpectedResultType;
import io.saasforge.expression.model.ExpressionCompilation;
import io.saasforge.expression.model.ExpressionCompileRequest;
import io.saasforge.expression.model.ExpressionAuthoringProfile;
import io.saasforge.expression.model.ExpressionDefinition;
import io.saasforge.expression.model.ExpressionExecutionMode;
import io.saasforge.expression.model.ExpressionEvaluationRequest;
import io.saasforge.expression.model.ExpressionEvaluationResult;
import io.saasforge.expression.model.ExpressionProviderCoordinates;
import io.saasforge.expression.model.ExpressionProviderDescriptor;
import io.saasforge.expression.model.PublishedExpressionPlan;
import io.saasforge.expression.policy.ExpressionHardLimits;
import io.saasforge.expression.policy.ExpressionPolicy;
import io.saasforge.expression.policy.ExpressionTrustLevel;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.io.Serializable;
import java.lang.reflect.Modifier;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

import static io.saasforge.expression.aviator.provider.AviatorProviderTestFixtures.provider;
import static io.saasforge.expression.aviator.provider.AviatorProviderTestFixtures.request;
import static io.saasforge.expression.aviator.provider.AviatorProviderTestFixtures.requestIdentity;
import static io.saasforge.expression.aviator.provider.AviatorProviderTestFixtures.validContext;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AviatorSafeV1ProviderTest {
    private final AviatorSafeV1Provider provider = provider();

    @Test
    void advertisesOnlyImplementedTypesAndExactPureFunctionSignatures() {
        var capabilities = provider.descriptor().capabilities();
        assertThat(capabilities.supportedResultTypes()).containsExactly(ExpectedResultType.BOOLEAN);
        assertThat(capabilities.deterministic()).isTrue();
        assertThat(capabilities.functions()).extracting(io.saasforge.expression.model.ExpressionFunctionSignature::name)
                .containsExactlyInAnyOrder("include", "contains", "exists");
        assertThat(capabilities.functions()).allSatisfy(signature -> assertThat(signature.pure()).isTrue());
        var include = capabilities.functions().stream().filter(signature -> signature.name().equals("include")).findFirst().orElseThrow();
        assertThat(include.parameters().getFirst().types()).containsExactly(io.saasforge.expression.schema.ExpressionValueType.LIST);
        assertThat(include.parameters().getFirst().typeVariable()).isEqualTo(include.parameters().getLast().typeVariable());
        assertThat(capabilities.implementation().codeArtifacts()).containsKeys("expression-core", "expression-aviator");
        assertThat(capabilities.implementation().algorithmDependencies()).containsKeys("aviator", "java-runtime");
        for (var type : List.of(ExpectedResultType.NUMBER, ExpectedResultType.STRING)) {
            assertThatThrownBy(() -> provider.compile(request("true", provider.descriptor().authoringProfile().orElseThrow().policy(), type)))
                    .isInstanceOf(ExpressionException.class)
                    .extracting(exception -> ((ExpressionException) exception).code()).isEqualTo(ExpressionErrorCode.EXPRESSION_TYPE_MISMATCH);
        }
    }

    @Test
    void exposesExactProviderDescriptor() {
        ExpressionProviderDescriptor descriptor = provider.descriptor();
        assertThat(descriptor.coordinates()).isEqualTo(
                new ExpressionProviderCoordinates("AVIATOR", "1", "SAFE_V1"));
        assertThat(descriptor.securityProfileVersion()).isEqualTo("AVIATOR_SAFE_V1");
        assertThat(descriptor.engineArtifactVersion()).isEqualTo("5.4.4");
        ExpressionAuthoringProfile profile = descriptor.authoringProfile().orElseThrow();
        assertThat(profile.executionMode()).isEqualTo(
                ExpressionExecutionMode.IN_PROCESS_SYNCHRONOUS);
        assertThat(profile.supportedOperators()).containsExactlyInAnyOrder(
                "EQUALS", "NOT_EQUALS",
                "GREATER_THAN", "GREATER_THAN_OR_EQUALS",
                "LESS_THAN", "LESS_THAN_OR_EQUALS",
                "IN", "NOT_IN", "CONTAINS",
                "IS_NULL", "IS_NOT_NULL", "EXISTS", "NOT_EXISTS",
                "AND", "OR", "NOT");
        assertThat(profile.policy()).isEqualTo(new ExpressionPolicy(
                "AVIATOR_SAFE_V1",
                ExpressionTrustLevel.UNTRUSTED_AUTHOR,
                Set.of("input", "workflow", "variables", "evaluation"),
                Set.of("include", "contains", "exists"),
                ExpressionHardLimits.defaults()));
        assertThat(descriptor.toString())
                .doesNotContain("AviatorEvaluator", "AviatorSafeV1Provider", "class ",
                        "bean", ".jar", "file:", "http:", "https:");
    }

    @Test
    void compilesAndEvaluatesBooleanWithExactPublishedCoordinates() {
        ExpressionCompilation result = provider.compile(request(
                "input.amount >= 10000 && include(variables.highRiskRegions, input.applicantRegion)"));

        assertThat(result.publishedPlan().definition())
                .extracting(ExpressionDefinition::providerCode,
                        ExpressionDefinition::providerContractVersion,
                        ExpressionDefinition::dialectVersion)
                .containsExactly("AVIATOR", "1", "SAFE_V1");
        assertThat(result.publishedPlan().engineArtifactVersion()).isEqualTo("5.4.4");
        assertThat(result.publishedPlan().securityProfileVersion()).isEqualTo("AVIATOR_SAFE_V1");
        assertThat(result.compiledExpression()).isInstanceOf(CompiledExpression.class);
        assertThat(result.compiledExpression()).isNotInstanceOf(Serializable.class);
        assertThat(Modifier.isPublic(AviatorCompiledExpression.class.getModifiers())).isFalse();

        ExpressionEvaluationResult evaluated = provider.evaluate(
                result.compiledExpression(),
                new ExpressionEvaluationRequest(requestIdentity(), validContext()));
        assertThat(evaluated.value()).isEqualTo(Boolean.TRUE);
        assertThat(evaluated.receipt().outcome()).isEqualTo("SUCCESS");
        assertThat(evaluated.receipt().providerCode()).isEqualTo("AVIATOR");
    }

    @ParameterizedTest(name = "compiles, rehydrates, and evaluates numeric literal {0}")
    @MethodSource("numericLiteralComparisons")
    void compilesRehydratesAndEvaluatesNumericLiteralComparisons(
            String source,
            String canonicalSource,
            BigDecimal amount,
            boolean expected) {
        ExpressionCompilation compilation = provider.compile(request(source));
        PublishedExpressionPlan plan = compilation.publishedPlan();
        CompiledExpression rehydrated = provider.rehydrate(plan);
        ExpressionCompilation canonicalCompilation = provider.compile(request(plan.definition().source()));

        ExpressionEvaluationResult result = provider.evaluate(
                rehydrated,
                new ExpressionEvaluationRequest(
                        requestIdentity(), Map.of("input", Map.of("amount", amount))));

        assertThat(plan.definition().source()).isEqualTo(canonicalSource);
        assertThat(rehydrated.normalizedExpressionDigest()).isEqualTo(plan.normalizedExpressionDigest());
        assertThat(canonicalCompilation.publishedPlan().normalizedExpressionDigest())
                .isEqualTo(plan.normalizedExpressionDigest());
        assertThat(result.value()).isEqualTo(expected);
    }

    private static Stream<Arguments> numericLiteralComparisons() {
        return Stream.of(
                Arguments.of("input.amount < -1", "input.amount < -1", new BigDecimal("-2"), true),
                Arguments.of("input.amount == -1.2300", "input.amount == -1.23", new BigDecimal("-1.24"), false),
                Arguments.of(
                        "input.amount == -12345678901234567890.12345678901234567890123456789",
                        "input.amount == -12345678901234567890.12345678901234567890123456789",
                        new BigDecimal("-12345678901234567890.12345678901234567890123456789"),
                        true),
                Arguments.of(
                        "input.amount == 12345678901234567890.12345678901234567890123456789",
                        "input.amount == 12345678901234567890.12345678901234567890123456789",
                        new BigDecimal("12345678901234567890.12345678901234567890123456789"),
                        true));
    }

    @Test
    void freezesLowerAviatorBudgetsIntoWarmAndRehydratedCompiledPlans() {
        ExpressionPolicy maximum =
                io.saasforge.expression.aviator.safev1.SafeV1TestFixtures.policy();
        ExpressionHardLimits limits = maximum.hardLimits();
        ExpressionHardLimits lower = new ExpressionHardLimits(
                limits.sourceBytes(), limits.tokenCount(), limits.astNodes(), limits.astDepth(),
                limits.contextBytes(), limits.contextDepth(), limits.collectionEntries(),
                limits.stringBytes(), 7, Duration.ofMillis(5),
                limits.evaluationDeadline(), limits.compileDeadline());
        ExpressionPolicy policy = new ExpressionPolicy(
                maximum.securityProfileVersion(), maximum.trustLevel(),
                maximum.allowedVariableRoots(), maximum.allowedFunctions(), lower);

        ExpressionCompilation compilation = provider.compile(request(
                "input.amount >= 10", policy, ExpectedResultType.BOOLEAN));
        AviatorCompiledExpression warm =
                (AviatorCompiledExpression) compilation.compiledExpression();
        AviatorCompiledExpression cold =
                (AviatorCompiledExpression) provider.rehydrate(compilation.publishedPlan());

        assertThat(warm.aviatorLoopCount()).isEqualTo(7);
        assertThat(warm.aviatorTimeoutMillis()).isEqualTo(5L);
        assertThat(cold.aviatorLoopCount()).isEqualTo(7);
        assertThat(cold.aviatorTimeoutMillis()).isEqualTo(5L);
    }

    @Test
    void publishesOnlyCanonicalDeclarationsAndNoEngineObjectReference() throws Exception {
        PublishedExpressionPlan plan = provider.compile(request(
                " input.amount>=10000&&include(variables.highRiskRegions,input.applicantRegion) "))
                .publishedPlan();

        assertThat(plan.definition().source()).isEqualTo(
                "input.amount >= 10000 && include(variables.highRiskRegions, input.applicantRegion)");
        String json = new tools.jackson.databind.json.JsonMapper().rebuild().findAndAddModules().build().writeValueAsString(plan);
        assertThat(json)
                .contains("\"source\"")
                .doesNotContain("compiledExpression", "serialized", "bytecode", "className", "beanName",
                        "runtimeContext", "com.googlecode.aviator", "\"HK\"", "\"US\"");
        assertThat(PublishedExpressionPlan.class.getRecordComponents())
                .extracting(component -> component.getName())
                .doesNotContain("compiledExpression", "serializedBytes", "providerClassName", "providerBeanName");
    }

    @Test
    void rejectsAnyExpectedResultOtherThanBoolean() {
        ExpressionCompileRequest invalid = request(
                "input.applicantRegion == 'HK'",
                io.saasforge.expression.aviator.safev1.SafeV1TestFixtures.policy(),
                ExpectedResultType.STRING);

        assertThatThrownBy(() -> provider.compile(invalid))
                .isInstanceOf(ExpressionException.class)
                .extracting(exception -> ((ExpressionException) exception).code())
                .isEqualTo(ExpressionErrorCode.EXPRESSION_TYPE_MISMATCH);
    }

    @Test
    void rejectsPoliciesThatDoNotMatchTheAuthoringProfileRoots() {
        ExpressionPolicy profile = provider.descriptor().authoringProfile()
                .orElseThrow()
                .policy();
        ExpressionPolicy narrowed = new ExpressionPolicy(
                profile.securityProfileVersion(),
                profile.trustLevel(),
                Set.of("input"),
                profile.allowedFunctions(),
                profile.hardLimits());

        assertThatThrownBy(() -> provider.compile(request(
                "input.amount >= 10", narrowed, ExpectedResultType.BOOLEAN)))
                .isInstanceOf(ExpressionException.class)
                .extracting(exception -> ((ExpressionException) exception).code())
                .isEqualTo(ExpressionErrorCode.EXPRESSION_POLICY_REJECTED);
    }

    @Test
    void rejectsEveryNonExactProviderCoordinate() {
        for (ExpressionDefinition definition : List.of(
                new ExpressionDefinition("CEL", "1", "SAFE_V1", "true"),
                new ExpressionDefinition("AVIATOR", "2", "SAFE_V1", "true"),
                new ExpressionDefinition("AVIATOR", "1", "SAFE_V2", "true"))) {
            ExpressionCompileRequest invalid = new ExpressionCompileRequest(
                    requestIdentity(), definition,
                    io.saasforge.expression.aviator.safev1.SafeV1TestFixtures.schema(),
                    io.saasforge.expression.aviator.safev1.SafeV1TestFixtures.policy(),
                    ExpectedResultType.BOOLEAN);

            assertThatThrownBy(() -> provider.compile(invalid))
                    .isInstanceOf(ExpressionException.class)
                    .extracting(exception -> ((ExpressionException) exception).code())
                    .isEqualTo(ExpressionErrorCode.EXPRESSION_PROVIDER_UNAVAILABLE);
        }
    }

    @Test
    void evaluatesOnlyPlatformOwnedPureFunctions() {
        Map<String, Object> input = new LinkedHashMap<>();
        input.put("amount", 10000);
        input.put("applicantRegion", "HK");
        Map<String, Object> context = Map.of(
                "input", input,
                "variables", Map.of("highRiskRegions", java.util.List.of("HK", "US")));
        CompiledExpression compiled = provider.compile(request(
                "include(variables.highRiskRegions, input.applicantRegion)"
                        + " && contains(input.applicantRegion, 'H') && !exists(input.optionalValue)"))
                .compiledExpression();

        assertThat(provider.evaluate(compiled, new ExpressionEvaluationRequest(requestIdentity(), context)).value())
                .isEqualTo(Boolean.TRUE);
        assertThat(provider.evaluate(compiled, new ExpressionEvaluationRequest(requestIdentity(), context)).value())
                .isEqualTo(Boolean.TRUE);
    }

    @Test
    void rejectsHeterogeneousIncludeListsInsteadOfReturningABoolean() {
        CompiledExpression compiled = provider.compile(request(
                "include(variables.highRiskRegions, input.applicantRegion)"))
                .compiledExpression();
        Map<String, Object> context = Map.of(
                "input", Map.of("applicantRegion", "HK"),
                "variables", Map.of("highRiskRegions", List.of("HK", 1)));

        assertThatThrownBy(() -> provider.evaluate(
                compiled, new ExpressionEvaluationRequest(requestIdentity(), context)))
                .isInstanceOf(ExpressionException.class)
                .extracting(throwable -> ((ExpressionException) throwable).code())
                .isEqualTo(ExpressionErrorCode.EXPRESSION_CONTEXT_INVALID);
    }

    @ParameterizedTest(name = "evaluates {0} for null={1}")
    @MethodSource("nullPredicates")
    void compilesRehydratesAndEvaluatesNullPredicates(
            String source,
            boolean expected) {
        ExpressionCompilation compilation = provider.compile(request(source));
        PublishedExpressionPlan plan = compilation.publishedPlan();
        CompiledExpression rehydrated = provider.rehydrate(plan);
        Map<String, Object> input = new LinkedHashMap<>();
        input.put("optionalValue", null);

        ExpressionEvaluationResult result = provider.evaluate(
                rehydrated,
                new ExpressionEvaluationRequest(
                        requestIdentity(), Map.of("input", input)));

        assertThat(plan.definition().source())
                .isIn("input.optionalValue == nil", "input.optionalValue != nil");
        assertThat(result.value()).isEqualTo(expected);
    }

    @ParameterizedTest
    @MethodSource("unpairedSurrogateSources")
    void rejectsUnpairedUtf16DuringSourceCompilation(String source) {
        assertThatThrownBy(() -> provider.compile(request(source)))
                .isInstanceOf(ExpressionException.class)
                .satisfies(throwable -> {
                    ExpressionException exception = (ExpressionException) throwable;
                    assertThat(exception.code()).isEqualTo(ExpressionErrorCode.EXPRESSION_SYNTAX_INVALID);
                    assertThat(exception.getMessage()).isEqualTo("SAFE_V1 syntax is invalid");
                    assertThat(exception.diagnostics()).hasSize(1);
                });
    }

    @Test
    void rejectsCompiledObjectsFromAnotherProviderBeforeExecution() {
        CompiledExpression foreign = new CompiledExpression() {
            @Override
            public ExpressionProviderCoordinates coordinates() {
                return new ExpressionProviderCoordinates("OTHER", "1", "SAFE_V1");
            }

            @Override
            public String normalizedExpressionDigest() {
                return "sha256:foreign";
            }

            @Override
            public int estimatedWeightBytes() {
                return 1;
            }
        };

        assertThatThrownBy(() -> provider.evaluate(
                foreign, new ExpressionEvaluationRequest(requestIdentity(), validContext())))
                .isInstanceOf(ExpressionException.class)
                .extracting(exception -> ((ExpressionException) exception).code())
                .isEqualTo(ExpressionErrorCode.EXPRESSION_PLAN_DIGEST_MISMATCH);
    }

    @Test
    void selfCheckVerifiesTheFrozenRuntime() {
        provider.selfCheck();
    }

    private static Stream<Arguments> nullPredicates() {
        return Stream.of(
                Arguments.of("input.optionalValue == null", true),
                Arguments.of("input.optionalValue != null", false));
    }

    private static Stream<String> unpairedSurrogateSources() {
        return Stream.of(
                "input.applicantRegion == '" + Character.MIN_HIGH_SURROGATE + "'",
                "input.applicantRegion == '" + Character.MIN_LOW_SURROGATE + "'");
    }
}
