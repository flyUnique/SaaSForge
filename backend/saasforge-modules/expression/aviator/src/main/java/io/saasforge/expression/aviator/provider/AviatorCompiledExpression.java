package io.saasforge.expression.aviator.provider;

import com.googlecode.aviator.AviatorEvaluatorInstance;
import com.googlecode.aviator.Expression;
import com.googlecode.aviator.Options;
import io.saasforge.expression.model.CompiledExpression;
import io.saasforge.expression.model.ExpectedResultType;
import io.saasforge.expression.model.ExpressionProviderCoordinates;

import java.util.Objects;

final class AviatorCompiledExpression implements CompiledExpression {
    private final ExpressionProviderCoordinates coordinates;
    private final String normalizedExpressionDigest;
    private final String securityProfileVersion;
    private final String engineArtifactVersion;
    private final String policyDigest;
    private final ExpectedResultType resultType;
    private final AviatorEvaluatorInstance evaluator;
    private final Expression expression;
    private final int estimatedWeightBytes;

    AviatorCompiledExpression(
            ExpressionProviderCoordinates coordinates,
            String normalizedExpressionDigest,
            String securityProfileVersion,
            String engineArtifactVersion,
            String policyDigest,
            ExpectedResultType resultType,
            AviatorEvaluatorInstance evaluator,
            Expression expression,
            int estimatedWeightBytes) {
        this.coordinates = Objects.requireNonNull(coordinates, "coordinates");
        this.normalizedExpressionDigest = Objects.requireNonNull(
                normalizedExpressionDigest, "normalizedExpressionDigest");
        this.securityProfileVersion = Objects.requireNonNull(
                securityProfileVersion, "securityProfileVersion");
        this.engineArtifactVersion = Objects.requireNonNull(
                engineArtifactVersion, "engineArtifactVersion");
        this.policyDigest = Objects.requireNonNull(policyDigest, "policyDigest");
        this.resultType = Objects.requireNonNull(resultType, "resultType");
        this.evaluator = Objects.requireNonNull(evaluator, "evaluator");
        this.expression = Objects.requireNonNull(expression, "expression");
        this.estimatedWeightBytes = estimatedWeightBytes;
    }

    @Override
    public ExpressionProviderCoordinates coordinates() {
        return coordinates;
    }

    @Override
    public String normalizedExpressionDigest() {
        return normalizedExpressionDigest;
    }

    @Override
    public int estimatedWeightBytes() {
        return estimatedWeightBytes;
    }

    String securityProfileVersion() {
        return securityProfileVersion;
    }

    String engineArtifactVersion() {
        return engineArtifactVersion;
    }

    String policyDigest() {
        return policyDigest;
    }

    ExpectedResultType resultType() {
        return resultType;
    }

    int aviatorLoopCount() {
        return ((Number) option(Options.MAX_LOOP_COUNT)).intValue();
    }

    long aviatorTimeoutMillis() {
        return ((Number) option(Options.EVAL_TIMEOUT_MS)).longValue();
    }

    Expression expression() {
        return expression;
    }

    private Object option(Options option) {
        return option.intoObject(evaluator.getOptionValue(option));
    }
}
