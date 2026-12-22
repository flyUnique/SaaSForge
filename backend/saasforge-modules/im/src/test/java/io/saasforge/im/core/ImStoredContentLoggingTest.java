package io.saasforge.im.core;

import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

class ImStoredContentLoggingTest {
    @Test
    void persistedMessageDebugStringDoesNotExposeOrdinaryContent() {
        var message = new ImMessage(1L, 11L, 21L, 31L, 1, ImMessageRole.USER,
                41L, 41L, ImVisibility.RECIPIENT, false, null, null, null,
                "{\"parts\":[{\"kind\":\"TEXT\",\"text\":\"private message body\"}]}", Instant.EPOCH);
        assertThat(message.toString()).doesNotContain("private message body", "parts", "TEXT");
    }
}
