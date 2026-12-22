package io.saasforge.expression.port;

import io.saasforge.expression.error.ExpressionErrorCode;

import java.time.Duration;

public interface ExpressionMetrics {

    enum Outcome {
        SUCCESS,
        FAILURE
    }

    enum Error {
        NONE,
        EXPRESSION_PROVIDER_UNAVAILABLE,
        EXPRESSION_SCHEMA_UNSUPPORTED,
        EXPRESSION_SYNTAX_INVALID,
        EXPRESSION_OPERATOR_UNSUPPORTED,
        EXPRESSION_REFERENCE_INVALID,
        EXPRESSION_FUNCTION_FORBIDDEN,
        EXPRESSION_TYPE_MISMATCH,
        EXPRESSION_COMPLEXITY_EXCEEDED,
        EXPRESSION_POLICY_REJECTED,
        EXPRESSION_CONTEXT_INVALID,
        EXPRESSION_INPUT_LIMIT_EXCEEDED,
        EXPRESSION_EVALUATION_LIMIT_EXCEEDED,
        EXPRESSION_EVALUATION_TIMEOUT,
        EXPRESSION_RESULT_INVALID,
        EXPRESSION_PLAN_DIGEST_MISMATCH,
        EXPRESSION_VALIDATION_COMPILE_UNSUPPORTED,
        EXPRESSION_INTERNAL_ERROR;

        public static Error from(ExpressionErrorCode code) {
            return code == null ? NONE : valueOf(code.name());
        }
    }

    enum Phase {
        COMPILE,
        EVALUATE
    }

    enum CacheOutcome {
        HIT,
        MISS,
        LOAD_FAILURE,
        BYPASS
    }

    enum EvictionOutcome {
        SIZE,
        EXPIRED,
        EXPLICIT,
        REPLACED,
        OTHER
    }

    void compile(
            String provider,
            String dialect,
            String profile,
            Outcome outcome,
            Error error,
            Duration duration);

    void evaluate(
            String provider,
            String dialect,
            String profile,
            Outcome outcome,
            Error error,
            Duration duration);

    void rejected(
            String provider,
            String dialect,
            String profile,
            Phase phase,
            Error error);

    void cacheRequest(
            String provider,
            String dialect,
            String profile,
            CacheOutcome outcome);

    void cacheEviction(
            String provider,
            String dialect,
            String profile,
            EvictionOutcome outcome);
}
