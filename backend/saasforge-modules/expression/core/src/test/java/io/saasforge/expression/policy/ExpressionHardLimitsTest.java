package io.saasforge.expression.policy;

import org.junit.jupiter.api.Test;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ExpressionHardLimitsTest {

    @Test
    void configurationCanLowerButCannotRaiseCodeHardLimits() {
        assertThat(ExpressionHardLimits.defaults().sourceBytes()).isEqualTo(4096);
        assertThat(ExpressionHardLimits.defaults().tokenCount()).isEqualTo(512);
        assertThat(ExpressionHardLimits.defaults().astDepth()).isEqualTo(32);
        assertThat(ExpressionHardLimits.defaults().evaluationDeadline()).isEqualTo(Duration.ofMillis(100));

        assertThatThrownBy(() -> ExpressionHardLimits.defaults().withSourceBytes(4097))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> ExpressionHardLimits.defaults().withEvaluationDeadline(Duration.ofMillis(101)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsSubMillisecondDurationsThatTheLockedRuntimeCannotRepresent() {
        ExpressionHardLimits maximum = ExpressionHardLimits.defaults();

        assertThatThrownBy(() -> new ExpressionHardLimits(
                maximum.sourceBytes(), maximum.tokenCount(), maximum.astNodes(), maximum.astDepth(),
                maximum.contextBytes(), maximum.contextDepth(), maximum.collectionEntries(),
                maximum.stringBytes(), maximum.aviatorLoopCount(), Duration.ofNanos(500_000),
                maximum.evaluationDeadline(), maximum.compileDeadline()))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
