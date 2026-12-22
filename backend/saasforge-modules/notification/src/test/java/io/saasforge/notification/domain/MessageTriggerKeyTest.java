package io.saasforge.notification.domain;

import io.saasforge.event.action.ActionOutcome;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class MessageTriggerKeyTest {

    @Test
    void buildsCanonicalKeys() {
        assertThat(MessageTriggerKey.event("payment.succeeded", 1))
                .isEqualTo(new MessageTriggerKey(
                        MessageTriggerKind.EVENT,
                        "payment.succeeded",
                        1,
                        null
                ));
        assertThat(MessageTriggerKey.action("workflow.node.submit", ActionOutcome.SUCCEEDED, 1))
                .isEqualTo(new MessageTriggerKey(
                        MessageTriggerKind.ACTION,
                        "workflow.node.submit",
                        1,
                        "SUCCEEDED"
                ));
    }

    @Test
    void rejectsBlankCode() {
        assertThatThrownBy(() -> MessageTriggerKey.event(" ", 1))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("code must not be blank");
    }

    @Test
    void rejectsNonPositiveSchemaVersion() {
        assertThatThrownBy(() -> MessageTriggerKey.event("payment.succeeded", 0))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("schemaVersion must be positive");
    }

    @Test
    void rejectsOutcomeForEventTrigger() {
        assertThatThrownBy(() -> new MessageTriggerKey(
                MessageTriggerKind.EVENT,
                "payment.succeeded",
                1,
                ActionOutcome.SUCCEEDED.name()
        ))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("event trigger must not declare outcome");
    }

    @Test
    void acceptsOnlySucceededActionOutcome() {
        assertThatThrownBy(() -> new MessageTriggerKey(
                MessageTriggerKind.ACTION,
                "workflow.node.submit",
                1,
                null
        ))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("action outcome must be SUCCEEDED");
        assertThatThrownBy(() -> new MessageTriggerKey(
                MessageTriggerKind.ACTION,
                "workflow.node.submit",
                1,
                "FAILED"
        ))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("action outcome must be SUCCEEDED");
    }
}
