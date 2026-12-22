package io.saasforge.expression.runtime;

import io.saasforge.expression.error.ExpressionErrorCode;
import io.saasforge.expression.error.ExpressionException;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class BoundedExpressionExecutorTest {

    @Test
    void rejectsEvaluationSaturationAndConvertsDeadlinesToStableCodes() throws Exception {
        try (BoundedExpressionExecutor executor = BoundedExpressionExecutor.evaluation(
                new ExpressionExecutionLimits(1, 1, Duration.ofMillis(25)))) {
            CountDownLatch blocker = new CountDownLatch(1);
            Future<?> running = executor.submit(() -> await(blocker));
            executor.submit(() -> await(blocker));

            assertThatThrownBy(() -> executor.submit(() -> true))
                    .isInstanceOf(ExpressionException.class)
                    .satisfies(throwable -> {
                        ExpressionException exception = (ExpressionException) throwable;
                        assertThat(exception.code())
                                .isEqualTo(ExpressionErrorCode.EXPRESSION_EVALUATION_LIMIT_EXCEEDED);
                        assertThat(exception.retryable()).isFalse();
                    });
            blocker.countDown();
            running.get(5, TimeUnit.SECONDS);

            assertThatThrownBy(() -> executor.invoke(() -> {
                await(new CountDownLatch(1));
                return true;
            })).isInstanceOf(ExpressionException.class)
                    .satisfies(throwable -> {
                        ExpressionException exception = (ExpressionException) throwable;
                        assertThat(exception.code())
                                .isEqualTo(ExpressionErrorCode.EXPRESSION_EVALUATION_TIMEOUT);
                        assertThat(exception.retryable()).isFalse();
                    });
        }
    }

    @Test
    void mapsCompileSaturationAndTimeoutToRetryableProviderUnavailable() throws Exception {
        try (BoundedExpressionExecutor executor = BoundedExpressionExecutor.compile(
                new ExpressionExecutionLimits(1, 1, Duration.ofMillis(25)))) {
            CountDownLatch blocker = new CountDownLatch(1);
            Future<?> running = executor.submit(() -> await(blocker));
            executor.submit(() -> await(blocker));

            assertThatThrownBy(() -> executor.submit(() -> true))
                    .isInstanceOf(ExpressionException.class)
                    .satisfies(throwable -> {
                        ExpressionException exception = (ExpressionException) throwable;
                        assertThat(exception.code())
                                .isEqualTo(ExpressionErrorCode.EXPRESSION_PROVIDER_UNAVAILABLE);
                        assertThat(exception.retryable()).isTrue();
                    });
            blocker.countDown();
            running.get(5, TimeUnit.SECONDS);

            assertThatThrownBy(() -> executor.invoke(() -> {
                await(new CountDownLatch(1));
                return true;
            })).isInstanceOf(ExpressionException.class)
                    .satisfies(throwable -> {
                        ExpressionException exception = (ExpressionException) throwable;
                        assertThat(exception.code())
                                .isEqualTo(ExpressionErrorCode.EXPRESSION_PROVIDER_UNAVAILABLE);
                        assertThat(exception.retryable()).isTrue();
                    });
        }
    }

    @Test
    void validatesFactoryBoundsBeforeAcceptingExecutors() {
        assertThatThrownBy(() -> BoundedExpressionExecutor.compile(
                new ExpressionExecutionLimits(3, 1, Duration.ofMillis(1))))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> BoundedExpressionExecutor.compile(
                new ExpressionExecutionLimits(1, 33, Duration.ofMillis(1))))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> BoundedExpressionExecutor.evaluation(
                new ExpressionExecutionLimits(
                        ExpressionExecutionLimits.maximumEvaluationThreads() + 1,
                        1, Duration.ofMillis(1))))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> BoundedExpressionExecutor.evaluation(
                new ExpressionExecutionLimits(1, 257, Duration.ofMillis(1))))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void supportsVoidInterruptibleActionsUnderTheSameDeadline() {
        try (BoundedExpressionExecutor executor = BoundedExpressionExecutor.evaluation(
                new ExpressionExecutionLimits(1, 1, Duration.ofMillis(25)))) {
            assertThatThrownBy(() -> executor.invoke(() -> new CountDownLatch(1).await()))
                    .isInstanceOf(ExpressionException.class)
                    .extracting(throwable -> ((ExpressionException) throwable).code())
                    .isEqualTo(ExpressionErrorCode.EXPRESSION_EVALUATION_TIMEOUT);
        }
    }

    @Test
    void aRequestedDeadlineCanLowerButNeverRaiseTheConfiguredRuntimeCap() {
        try (BoundedExpressionExecutor executor = BoundedExpressionExecutor.evaluation(
                new ExpressionExecutionLimits(1, 1, Duration.ofMillis(25)))) {
            assertThatThrownBy(() -> executor.invoke(() -> {
                await(new CountDownLatch(1));
                return true;
            }, Duration.ofMillis(100)))
                    .isInstanceOf(ExpressionException.class)
                    .extracting(throwable -> ((ExpressionException) throwable).code())
                    .isEqualTo(ExpressionErrorCode.EXPRESSION_EVALUATION_TIMEOUT);
        }
    }

    private static boolean await(CountDownLatch latch) {
        try {
            return latch.await(5, TimeUnit.SECONDS);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new AssertionError("interrupted while awaiting test latch", exception);
        }
    }
}
