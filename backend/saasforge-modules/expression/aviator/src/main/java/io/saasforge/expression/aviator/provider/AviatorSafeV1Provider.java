package io.saasforge.expression.aviator.provider;

import com.googlecode.aviator.AviatorEvaluator;
import com.googlecode.aviator.AviatorEvaluatorInstance;
import com.googlecode.aviator.EvalMode;
import com.googlecode.aviator.Expression;
import com.googlecode.aviator.Feature;
import com.googlecode.aviator.Options;
import com.googlecode.aviator.exception.CompareNotSupportedException;
import com.googlecode.aviator.exception.NoSuchPropertyException;
import com.googlecode.aviator.exception.TimeoutException;
import io.saasforge.expression.application.ExpressionDigestService;
import io.saasforge.expression.application.ExpressionImplementationDigests;
import io.saasforge.expression.aviator.safev1.SafeV1Ast;
import io.saasforge.expression.aviator.safev1.SafeV1CanonicalEmitter;
import io.saasforge.expression.aviator.safev1.SafeV1Inspection;
import io.saasforge.expression.aviator.safev1.SafeV1Parser;
import io.saasforge.expression.aviator.safev1.SafeV1TypeChecker;
import io.saasforge.expression.error.ExpressionErrorCode;
import io.saasforge.expression.error.ExpressionException;
import io.saasforge.expression.model.CompiledExpression;
import io.saasforge.expression.model.ExpectedResultType;
import io.saasforge.expression.model.ExpressionAuthoringProfile;
import io.saasforge.expression.model.ExpressionCapabilities;
import io.saasforge.expression.model.ExpressionCompilation;
import io.saasforge.expression.model.ExpressionCompileRequest;
import io.saasforge.expression.model.ExpressionDefinition;
import io.saasforge.expression.model.ExpressionEvaluationReceipt;
import io.saasforge.expression.model.ExpressionEvaluationRequest;
import io.saasforge.expression.model.ExpressionEvaluationResult;
import io.saasforge.expression.model.ExpressionExecutionMode;
import io.saasforge.expression.model.ExpressionImplementationManifest;
import io.saasforge.expression.model.ExpressionPlanIdentity;
import io.saasforge.expression.model.ExpressionProviderCoordinates;
import io.saasforge.expression.model.ExpressionProviderDescriptor;
import io.saasforge.expression.model.ExpressionScopeKey;
import io.saasforge.expression.model.PublishedExpressionPlan;
import io.saasforge.expression.policy.ExpressionHardLimits;
import io.saasforge.expression.policy.ExpressionPolicy;
import io.saasforge.expression.policy.ExpressionTrustLevel;
import io.saasforge.expression.port.ExpressionEngineProvider;
import io.saasforge.expression.schema.ExpressionContextSchema;
import io.saasforge.expression.schema.ExpressionSchemaField;
import io.saasforge.expression.schema.ExpressionValueType;
import java.math.MathContext;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

public final class AviatorSafeV1Provider implements ExpressionEngineProvider {
    private static final String PROVIDER_CODE = "AVIATOR";
    private static final String PROVIDER_CONTRACT_VERSION = "1";
    private static final String DIALECT_VERSION = "SAFE_V1";
    private static final String SECURITY_PROFILE_VERSION = "AVIATOR_SAFE_V1";
    private static final String ENGINE_ARTIFACT_VERSION = "5.4.4";
    private static final String SELF_CHECK_FAILURE = "AVIATOR_SAFE_V1 self-check failed";
    private static final Pattern SHA_256 = Pattern.compile("sha256:[0-9a-f]{64}");
    private static final ExpressionProviderCoordinates COORDINATES = new ExpressionProviderCoordinates(
            PROVIDER_CODE, PROVIDER_CONTRACT_VERSION, DIALECT_VERSION);
    private static final Set<String> SAFE_V1_ROOTS = Set.of(
            "input", "workflow", "variables", "evaluation");
    private static final Set<String> SAFE_V1_FUNCTIONS = Set.of(
            "include", "contains", "exists");
    private static final Set<String> SAFE_V1_OPERATORS = Set.of(
            "EQUALS", "NOT_EQUALS",
            "GREATER_THAN", "GREATER_THAN_OR_EQUALS",
            "LESS_THAN", "LESS_THAN_OR_EQUALS",
            "IN", "NOT_IN", "CONTAINS",
            "IS_NULL", "IS_NOT_NULL", "EXISTS", "NOT_EXISTS",
            "AND", "OR", "NOT");
    private static final ExpressionPolicy AUTHORING_POLICY = new ExpressionPolicy(
            SECURITY_PROFILE_VERSION,
            ExpressionTrustLevel.UNTRUSTED_AUTHOR,
            SAFE_V1_ROOTS,
            SAFE_V1_FUNCTIONS,
            ExpressionHardLimits.defaults());
    private static final ExpressionProviderDescriptor DESCRIPTOR = new ExpressionProviderDescriptor(
            COORDINATES,
            SECURITY_PROFILE_VERSION,
            ENGINE_ARTIFACT_VERSION,
            Optional.of(new ExpressionAuthoringProfile(
                    AUTHORING_POLICY,
                    SAFE_V1_OPERATORS,
                    ExpressionExecutionMode.IN_PROCESS_SYNCHRONOUS)), capabilities());

    private static ExpressionCapabilities capabilities() {
        var implementation = new ExpressionImplementationManifest(
                java.util.Map.of(
                        "expression-core", ExpressionImplementationDigests.artifact(ExpressionDigestService.class),
                        "expression-aviator", ExpressionImplementationDigests.artifact(AviatorSafeV1Provider.class)),
                java.util.Map.of(
                        "aviator", ExpressionImplementationDigests.artifact(AviatorEvaluator.class),
                        "java-runtime", ExpressionImplementationDigests.javaRuntime()),
                java.util.Map.of("authoring-policy", new ExpressionDigestService().policyDigest(AUTHORING_POLICY)));
        return new ExpressionCapabilities(Set.of(ExpectedResultType.BOOLEAN), true,
                new AviatorSafeV1FunctionRegistry().signatures(), implementation);
    }

    private final AviatorSafeV1EvaluatorFactory evaluatorFactory;
    private final AviatorEvaluatorInstance baselineEvaluator;
    private final SafeV1Parser parser;
    private final SafeV1TypeChecker typeChecker;
    private final SafeV1CanonicalEmitter emitter;
    private final AviatorSafeV1FunctionRegistry functionRegistry;
    private final ExpressionDigestService digestService;

    public AviatorSafeV1Provider(
            AviatorSafeV1EvaluatorFactory evaluatorFactory,
            SafeV1Parser parser,
            SafeV1TypeChecker typeChecker,
            SafeV1CanonicalEmitter emitter,
            AviatorSafeV1FunctionRegistry functionRegistry,
            ExpressionDigestService digestService) {
        this.functionRegistry = Objects.requireNonNull(functionRegistry, "functionRegistry");
        this.evaluatorFactory = Objects.requireNonNull(evaluatorFactory, "evaluatorFactory");
        this.baselineEvaluator = evaluatorFactory.create(functionRegistry);
        this.parser = Objects.requireNonNull(parser, "parser");
        this.typeChecker = Objects.requireNonNull(typeChecker, "typeChecker");
        this.emitter = Objects.requireNonNull(emitter, "emitter");
        this.digestService = Objects.requireNonNull(digestService, "digestService");
    }

    @Override
    public ExpressionProviderDescriptor descriptor() {
        return DESCRIPTOR;
    }

    @Override
    public ExpressionCompilation compile(ExpressionCompileRequest request) {
        Objects.requireNonNull(request, "request");
        requireRuntimeVersion();
        requireCompileContract(request);
        ExpressionContextSchema schema = freezeSchema(request.contextSchema());
        ExpressionPolicy policy = freezePolicy(request.policy());
        SafeV1Inspection inspection = inspect(request.definition().source(), schema, policy);
        CompiledArtifact artifact = compileAndInspect(inspection, policy.hardLimits());
        String sourceDigest = digestService.normalizedExpressionDigest(inspection.canonicalSource());
        String functionDigest = digestService.functionRegistryDigest(functionRegistry.functionNames());
        String schemaDigest = digestService.contextSchemaDigest(schema);
        String policyDigest = digestService.policyDigest(policy);
        PublishedExpressionPlan plan = new PublishedExpressionPlan(
                new ExpressionDefinition(PROVIDER_CODE, PROVIDER_CONTRACT_VERSION,
                        DIALECT_VERSION, inspection.canonicalSource()),
                schema,
                policy,
                ENGINE_ARTIFACT_VERSION,
                SECURITY_PROFILE_VERSION,
                sourceDigest,
                functionDigest,
                schemaDigest,
                policyDigest,
                ExpectedResultType.BOOLEAN);
        return new ExpressionCompilation(
                plan,
                compiled(artifact, sourceDigest, policyDigest, inspection.canonicalSource()),
                List.of());
    }

    @Override
    public CompiledExpression rehydrate(PublishedExpressionPlan plan) {
        Objects.requireNonNull(plan, "plan");
        requireRuntimeVersion();
        verifyLockedPlan(plan);
        SafeV1Inspection inspection = inspect(
                plan.definition().source(), plan.contextSchemaSnapshot(), plan.policySnapshot());
        if (!inspection.canonicalSource().equals(plan.definition().source())) {
            throw planMismatch();
        }
        CompiledArtifact artifact = compileAndInspect(
                inspection, plan.policySnapshot().hardLimits());
        return compiled(
                artifact,
                plan.normalizedExpressionDigest(),
                plan.policyDigest(),
                inspection.canonicalSource());
    }

    @Override
    public ExpressionEvaluationResult evaluate(
            CompiledExpression compiled,
            ExpressionEvaluationRequest request) {
        Objects.requireNonNull(request, "request");
        AviatorCompiledExpression aviator = requireCompiledPlan(compiled);
        long startedAt = System.nanoTime();
        Object value;
        try {
            value = aviator.expression().execute(request.context());
        } catch (TimeoutException exception) {
            throw new ExpressionException(
                    ExpressionErrorCode.EXPRESSION_EVALUATION_TIMEOUT,
                    "Expression evaluation timed out");
        } catch (NoSuchPropertyException | CompareNotSupportedException | ClassCastException
                 | IllegalArgumentException exception) {
            throw new ExpressionException(
                    ExpressionErrorCode.EXPRESSION_CONTEXT_INVALID,
                    "Expression context is invalid");
        } catch (RuntimeException exception) {
            throw new ExpressionException(
                    ExpressionErrorCode.EXPRESSION_INTERNAL_ERROR,
                    "Expression evaluation failed");
        }
        if (!(value instanceof Boolean)) {
            throw new ExpressionException(
                    ExpressionErrorCode.EXPRESSION_RESULT_INVALID,
                    "Expression result is invalid");
        }
        long durationMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt);
        ExpressionEvaluationReceipt receipt = new ExpressionEvaluationReceipt(
                PROVIDER_CODE,
                DIALECT_VERSION,
                SECURITY_PROFILE_VERSION,
                aviator.normalizedExpressionDigest(),
                aviator.policyDigest(),
                durationMs,
                "SUCCESS");
        return new ExpressionEvaluationResult(value, receipt);
    }

    public void selfCheck() {
        try {
            requireRuntimeVersion();
            verifyEvaluatorInvariants(baselineEvaluator, ExpressionHardLimits.defaults());
            ExpressionCompilation compilation = compile(selfCheckRequest("true && !false"));
            ExpressionEvaluationResult result = evaluate(
                    compilation.compiledExpression(),
                    new ExpressionEvaluationRequest(selfCheckIdentity(), java.util.Map.of()));
            if (!Boolean.TRUE.equals(result.value())) {
                throw new IllegalStateException(SELF_CHECK_FAILURE);
            }
            requireSelfCheckRejection("io.slurp('/etc/passwd') != nil");
            requireSelfCheckRejection("eval('true')");
            requireSelfCheckRejection("now() > 0");
            requireSelfCheckRejection("unknown_function() == true");
        } catch (RuntimeException exception) {
            throw new IllegalStateException(SELF_CHECK_FAILURE);
        }
    }

    private SafeV1Inspection inspect(
            String source,
            ExpressionContextSchema schema,
            ExpressionPolicy policy) {
        SafeV1Ast ast = parser.parse(source, policy.hardLimits());
        ExpressionValueType resultType = typeChecker.check(ast, schema, policy);
        String canonicalSource = emitter.emit(ast);
        SafeV1Inspection inspection = parser.inspect(canonicalSource, schema, policy);
        if (resultType != ExpressionValueType.BOOLEAN
                || inspection.resultType() != ExpressionValueType.BOOLEAN
                || !canonicalSource.equals(inspection.canonicalSource())) {
            throw new ExpressionException(
                    ExpressionErrorCode.EXPRESSION_INTERNAL_ERROR,
                    "SAFE_V1 inspection failed");
        }
        return inspection;
    }

    private CompiledArtifact compileAndInspect(
            SafeV1Inspection inspection,
            ExpressionHardLimits limits) {
        try {
            AviatorEvaluatorInstance evaluator = evaluatorFactory.create(functionRegistry, limits);
            verifyEvaluatorInvariants(evaluator, limits);
            Expression expression = evaluator.compile(inspection.canonicalSource(), false);
            Set<String> actualVariables = Set.copyOf(expression.getVariableFullNames());
            Set<String> actualFunctions = Set.copyOf(expression.getFunctionNames());
            if (!actualVariables.equals(Set.copyOf(inspection.variablePaths()))
                    || !actualFunctions.equals(Set.copyOf(inspection.functionNames()))) {
                throw new ExpressionException(
                        ExpressionErrorCode.EXPRESSION_POLICY_REJECTED,
                        "Compiled expression inspection is inconsistent");
            }
            return new CompiledArtifact(evaluator, expression);
        } catch (ExpressionException exception) {
            throw exception;
        } catch (RuntimeException exception) {
            throw new ExpressionException(
                    ExpressionErrorCode.EXPRESSION_INTERNAL_ERROR,
                    "Expression compilation failed");
        }
    }

    private void requireCompileContract(ExpressionCompileRequest request) {
        ExpressionDefinition definition = request.definition();
        if (definition == null
                || !PROVIDER_CODE.equals(definition.providerCode())
                || !PROVIDER_CONTRACT_VERSION.equals(definition.providerContractVersion())
                || !DIALECT_VERSION.equals(definition.dialectVersion())) {
            throw new ExpressionException(
                    ExpressionErrorCode.EXPRESSION_PROVIDER_UNAVAILABLE,
                    "Expression Provider coordinates are unsupported");
        }
        if (request.expectedResultType() != ExpectedResultType.BOOLEAN) {
            throw new ExpressionException(
                    ExpressionErrorCode.EXPRESSION_TYPE_MISMATCH,
                    "SAFE_V1 expression result must be BOOLEAN");
        }
        if (!SECURITY_PROFILE_VERSION.equals(request.policy().securityProfileVersion())
                || request.policy().trustLevel() != ExpressionTrustLevel.UNTRUSTED_AUTHOR
                || !SAFE_V1_ROOTS.equals(request.policy().allowedVariableRoots())
                || !functionRegistry.functionNames().equals(request.policy().allowedFunctions())) {
            throw new ExpressionException(
                    ExpressionErrorCode.EXPRESSION_POLICY_REJECTED,
                    "AVIATOR_SAFE_V1 policy is required");
        }
    }

    private void verifyLockedPlan(PublishedExpressionPlan plan) {
        try {
            boolean matches = PROVIDER_CODE.equals(plan.definition().providerCode())
                    && PROVIDER_CONTRACT_VERSION.equals(plan.definition().providerContractVersion())
                    && DIALECT_VERSION.equals(plan.definition().dialectVersion())
                    && ENGINE_ARTIFACT_VERSION.equals(plan.engineArtifactVersion())
                    && SECURITY_PROFILE_VERSION.equals(plan.securityProfileVersion())
                    && ExpectedResultType.BOOLEAN == plan.resultType()
                    && SECURITY_PROFILE_VERSION.equals(plan.policySnapshot().securityProfileVersion())
                    && functionRegistry.functionNames().equals(plan.policySnapshot().allowedFunctions())
                    && plan.normalizedExpressionDigest().equals(
                    digestService.normalizedExpressionDigest(plan.definition().source()))
                    && plan.functionRegistryDigest().equals(
                    digestService.functionRegistryDigest(functionRegistry.functionNames()))
                    && plan.contextSchemaDigest().equals(
                    digestService.contextSchemaDigest(plan.contextSchemaSnapshot()))
                    && plan.policyDigest().equals(digestService.policyDigest(plan.policySnapshot()));
            if (!matches) {
                throw planMismatch();
            }
        } catch (ExpressionException exception) {
            throw exception;
        } catch (RuntimeException exception) {
            throw planMismatch();
        }
    }

    private AviatorCompiledExpression compiled(
            CompiledArtifact artifact,
            String sourceDigest,
            String policyDigest,
            String canonicalSource) {
        int weight = Math.max(1, canonicalSource.getBytes(StandardCharsets.UTF_8).length + 256);
        return new AviatorCompiledExpression(
                COORDINATES,
                sourceDigest,
                SECURITY_PROFILE_VERSION,
                ENGINE_ARTIFACT_VERSION,
                policyDigest,
                ExpectedResultType.BOOLEAN,
                artifact.evaluator(),
                artifact.expression(),
                weight);
    }

    private AviatorCompiledExpression requireCompiledPlan(CompiledExpression compiled) {
        if (!(compiled instanceof AviatorCompiledExpression aviator)
                || !COORDINATES.equals(aviator.coordinates())
                || !SECURITY_PROFILE_VERSION.equals(aviator.securityProfileVersion())
                || !ENGINE_ARTIFACT_VERSION.equals(aviator.engineArtifactVersion())
                || aviator.resultType() != ExpectedResultType.BOOLEAN
                || !SHA_256.matcher(aviator.normalizedExpressionDigest()).matches()
                || !SHA_256.matcher(aviator.policyDigest()).matches()
                || aviator.aviatorLoopCount() <= 0
                || aviator.aviatorLoopCount() > ExpressionHardLimits.CODE_MAXIMUM.aviatorLoopCount()
                || aviator.aviatorTimeoutMillis() <= 0L
                || aviator.aviatorTimeoutMillis()
                > ExpressionHardLimits.CODE_MAXIMUM.aviatorTimeout().toMillis()
                || aviator.estimatedWeightBytes() <= 0) {
            throw planMismatch();
        }
        return aviator;
    }

    private static ExpressionContextSchema freezeSchema(ExpressionContextSchema schema) {
        Objects.requireNonNull(schema, "schema");
        List<ExpressionSchemaField> fields = schema.fields().stream()
                .map(field -> new ExpressionSchemaField(
                        field.path(), field.type(), field.elementType(), field.nullable(),
                        field.required(), field.dataClassification()))
                .toList();
        return new ExpressionContextSchema(schema.schemaVersion(), fields);
    }

    private static ExpressionPolicy freezePolicy(ExpressionPolicy policy) {
        Objects.requireNonNull(policy, "policy");
        ExpressionHardLimits limits = policy.hardLimits();
        ExpressionHardLimits limitsSnapshot = new ExpressionHardLimits(
                limits.sourceBytes(), limits.tokenCount(), limits.astNodes(), limits.astDepth(),
                limits.contextBytes(), limits.contextDepth(), limits.collectionEntries(), limits.stringBytes(),
                limits.aviatorLoopCount(), limits.aviatorTimeout(),
                limits.evaluationDeadline(), limits.compileDeadline());
        return new ExpressionPolicy(
                policy.securityProfileVersion(), policy.trustLevel(),
                Set.copyOf(policy.allowedVariableRoots()), Set.copyOf(policy.allowedFunctions()),
                limitsSnapshot);
    }

    private static void requireRuntimeVersion() {
        if (!ENGINE_ARTIFACT_VERSION.equals(AviatorEvaluator.VERSION)) {
            throw new ExpressionException(
                    ExpressionErrorCode.EXPRESSION_PROVIDER_UNAVAILABLE,
                    "Aviator runtime version is unsupported");
        }
    }

    private void verifyEvaluatorInvariants(
            AviatorEvaluatorInstance evaluator,
            ExpressionHardLimits limits) {
        Object evalMode = option(evaluator, Options.EVAL_MODE);
        Object timeoutMs = option(evaluator, Options.EVAL_TIMEOUT_MS);
        Object maxLoopCount = option(evaluator, Options.MAX_LOOP_COUNT);
        Object serializable = option(evaluator, Options.SERIALIZABLE);
        boolean valid = evalMode == EvalMode.INTERPRETER
                && Arrays.stream(Feature.values()).noneMatch(evaluator::isFeatureEnabled)
                && ((Set<?>) option(evaluator, Options.ALLOWED_CLASS_SET)).isEmpty()
                && ((Set<?>) option(evaluator, Options.ASSIGNABLE_ALLOWED_CLASS_SET)).isEmpty()
                && evaluator.getFunctionMissing() == null
                && !evaluator.getModuleCache().containsKey("io")
                && evaluator.getFuncMap().keySet().equals(functionRegistry.functionNames())
                && timeoutMs instanceof Number timeout
                && timeout.longValue() == limits.aviatorTimeout().toMillis()
                && Integer.valueOf(limits.aviatorLoopCount()).equals(maxLoopCount)
                && Boolean.FALSE.equals(serializable)
                && Boolean.FALSE.equals(option(evaluator, Options.TRACE_EVAL))
                && Boolean.TRUE.equals(option(
                        evaluator, Options.ALWAYS_PARSE_FLOATING_POINT_NUMBER_INTO_DECIMAL))
                && Boolean.TRUE.equals(option(
                        evaluator, Options.ALWAYS_PARSE_INTEGRAL_NUMBER_INTO_DECIMAL))
                && MathContext.UNLIMITED.equals(option(evaluator, Options.MATH_CONTEXT))
                && Boolean.FALSE.equals(option(evaluator, Options.USE_USER_ENV_AS_TOP_ENV_DIRECTLY))
                && Boolean.FALSE.equals(option(evaluator, Options.PUT_CAPTURING_GROUPS_INTO_ENV))
                && Boolean.FALSE.equals(option(evaluator, Options.CAPTURE_FUNCTION_ARGS))
                && !evaluator.isCachedExpressionByDefault();
        if (!valid) {
            throw new IllegalStateException(SELF_CHECK_FAILURE);
        }
    }

    private static Object option(AviatorEvaluatorInstance evaluator, Options option) {
        return option.intoObject(evaluator.getOptionValue(option));
    }

    private record CompiledArtifact(
            AviatorEvaluatorInstance evaluator,
            Expression expression) {
    }

    private void requireSelfCheckRejection(String source) {
        try {
            compile(selfCheckRequest(source));
        } catch (ExpressionException expected) {
            return;
        }
        throw new IllegalStateException(SELF_CHECK_FAILURE);
    }

    private static ExpressionCompileRequest selfCheckRequest(String source) {
        return new ExpressionCompileRequest(
                selfCheckIdentity(),
                new ExpressionDefinition(PROVIDER_CODE, PROVIDER_CONTRACT_VERSION, DIALECT_VERSION, source),
                new ExpressionContextSchema("self-check", List.of()),
                new ExpressionPolicy(
                        SECURITY_PROFILE_VERSION,
                        ExpressionTrustLevel.UNTRUSTED_AUTHOR,
                        Set.of("input", "workflow", "variables", "evaluation"),
                        Set.of("include", "contains", "exists"),
                        new ExpressionHardLimits(
                                4096, 512, 512, 32, 65536, 16, 512, 8192,
                                1000, Duration.ofMillis(50),
                                Duration.ofMillis(100), Duration.ofMillis(200))),
                ExpectedResultType.BOOLEAN);
    }

    private static ExpressionPlanIdentity selfCheckIdentity() {
        return new ExpressionPlanIdentity(
                ExpressionScopeKey.global(), "provider", "aviator-safe-v1", 1L,
                "self-check", "invariants");
    }

    private static ExpressionException planMismatch() {
        return new ExpressionException(
                ExpressionErrorCode.EXPRESSION_PLAN_DIGEST_MISMATCH,
                "Expression plan does not match the Provider contract");
    }
}
