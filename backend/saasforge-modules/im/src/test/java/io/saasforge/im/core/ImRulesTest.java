package io.saasforge.im.core;

import org.junit.jupiter.api.Test;
import java.time.Instant;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ImRulesTest {
    @Test
    void takeoverMustBeClaimedBeforeReturningToBot() {
        assertThat(ImMode.BOT.transition(ImMode.WAIT_HUMAN)).isEqualTo(ImMode.WAIT_HUMAN);
        assertThat(ImMode.WAIT_HUMAN.transition(ImMode.HUMAN)).isEqualTo(ImMode.HUMAN);
        assertThat(ImMode.HUMAN.transition(ImMode.BOT)).isEqualTo(ImMode.BOT);
        assertThatThrownBy(() -> ImMode.BOT.transition(ImMode.HUMAN)).isInstanceOf(ImException.class);
    }
    @Test
    void approvalAndCancellationAreNonTerminal() {
        assertThat(ImAgentState.WAITING_APPROVAL.terminal()).isFalse();
        assertThat(ImAgentState.CANCEL_REQUESTED.terminal()).isFalse();
        assertThat(ImAgentState.CANCELLED.terminal()).isTrue();
    }
    @Test
    void replayAndExpiredActionsAreRejected() {
        Instant now = Instant.parse("2026-09-08T00:00:00Z");
        assertThatThrownBy(() -> ImRules.action(11L, 12L, now.plusSeconds(1), false, now))
                .isInstanceOf(ImException.class);
        assertThatThrownBy(() -> ImRules.action(11L, 11L, now, false, now)).isInstanceOf(ImException.class);
        assertThatThrownBy(() -> ImRules.action(11L, 11L, now.plusSeconds(1), true, now))
                .isInstanceOf(ImException.class);
    }
}
