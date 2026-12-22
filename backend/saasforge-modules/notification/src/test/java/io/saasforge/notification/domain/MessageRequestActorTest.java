package io.saasforge.notification.domain;

import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class MessageRequestActorTest {

    @Test
    void storesUnregisteredExecutionAsProvenanceWithNoInventedActorId() {
        MessageRequest request = request("SYSTEM", null, "event:message-11");
        assertThat(request.createdById()).isNull();
        assertThat(request.executionReference()).isEqualTo("event:message-11");
        assertThat(request.complete(Instant.parse("2026-01-02T00:00:00Z")).executionReference())
                .isEqualTo("event:message-11");
    }

    @Test
    void rejectsAnonymousRegisteredIdAndUnregisteredSystemWithoutProvenance() {
        assertThatThrownBy(() -> request("ANONYMOUS", 901L, "request:1")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> request("SYSTEM", null, null)).isInstanceOf(IllegalArgumentException.class);
    }

    private static MessageRequest request(String actorType, Long actorId, String source) {
        return MessageRequest.create(1L, 101L, 11L, MessageRequestSource.EVENT, "message-11", "EXAMPLE_OCCURRED",
                null, MessageType.TRANSACTIONAL, "example", "1", "example:1", "{}", null,
                "trace-1", actorType, actorId, source, Instant.parse("2026-01-01T00:00:00Z"));
    }
}
