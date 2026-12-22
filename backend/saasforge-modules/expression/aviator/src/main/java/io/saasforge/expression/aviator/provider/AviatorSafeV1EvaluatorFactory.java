package io.saasforge.expression.aviator.provider;

import com.googlecode.aviator.AviatorEvaluator;
import com.googlecode.aviator.AviatorEvaluatorInstance;
import com.googlecode.aviator.EvalMode;
import com.googlecode.aviator.Feature;
import com.googlecode.aviator.Options;
import io.saasforge.expression.policy.ExpressionHardLimits;

import java.math.MathContext;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Objects;

public final class AviatorSafeV1EvaluatorFactory {
    private static final EnumSet<Feature> FORBIDDEN_FEATURES = EnumSet.of(
            Feature.Assignment,
            Feature.Return,
            Feature.If,
            Feature.ForLoop,
            Feature.WhileLoop,
            Feature.Let,
            Feature.LexicalScope,
            Feature.Lambda,
            Feature.Fn,
            Feature.InternalVars,
            Feature.Module,
            Feature.ExceptionHandle,
            Feature.NewInstance,
            Feature.StringInterpolation,
            Feature.Use,
            Feature.StaticFields,
            Feature.StaticMethods);

    AviatorEvaluatorInstance create(AviatorSafeV1FunctionRegistry functionRegistry) {
        return create(functionRegistry, ExpressionHardLimits.defaults());
    }

    AviatorEvaluatorInstance create(
            AviatorSafeV1FunctionRegistry functionRegistry,
            ExpressionHardLimits limits) {
        Objects.requireNonNull(functionRegistry, "functionRegistry");
        Objects.requireNonNull(limits, "limits");
        AviatorEvaluatorInstance evaluator = AviatorEvaluator.newInstance(EvalMode.INTERPRETER);
        evaluator.enableSandboxMode();
        FORBIDDEN_FEATURES.forEach(evaluator::disableFeature);
        evaluator.setFunctionMissing(null);
        evaluator.setOption(Options.ALLOWED_CLASS_SET, Collections.emptySet());
        evaluator.setOption(Options.ASSIGNABLE_ALLOWED_CLASS_SET, Collections.emptySet());
        evaluator.setOption(Options.MAX_LOOP_COUNT, limits.aviatorLoopCount());
        evaluator.setOption(Options.EVAL_TIMEOUT_MS, limits.aviatorTimeout().toMillis());
        evaluator.setOption(Options.TRACE_EVAL, false);
        evaluator.setOption(Options.SERIALIZABLE, false);
        evaluator.setOption(Options.MATH_CONTEXT, MathContext.UNLIMITED);
        evaluator.setOption(Options.ALWAYS_PARSE_FLOATING_POINT_NUMBER_INTO_DECIMAL, true);
        evaluator.setOption(Options.ALWAYS_PARSE_INTEGRAL_NUMBER_INTO_DECIMAL, true);
        evaluator.setOption(Options.USE_USER_ENV_AS_TOP_ENV_DIRECTLY, false);
        evaluator.setOption(Options.PUT_CAPTURING_GROUPS_INTO_ENV, false);
        evaluator.setOption(Options.CAPTURE_FUNCTION_ARGS, false);
        evaluator.setCachedExpressionByDefault(false);

        List.copyOf(evaluator.getModuleCache().keySet()).forEach(evaluator::removeModule);
        evaluator.removeModule("io");
        List.copyOf(evaluator.getFuncMap().keySet()).forEach(evaluator::removeFunction);
        functionRegistry.register(evaluator);
        return evaluator;
    }
}
