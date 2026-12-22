package io.saasforge.app.im;

import io.saasforge.app.im.stream.ImEventBatchWriter;
import io.saasforge.app.im.stream.ImEventService;
import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

class ImStreamStoredContentLoggingTest {
    @Test
    void storedStreamEventDebugStringExcludesItsBody() {
        var event = new ImEventBatchWriter.Event("STREAM_DELTA", 1L, 2L, Instant.EPOCH,
                3L, 1, 1, "private stream body", Instant.EPOCH);
        assertThat(event.toString()).doesNotContain("private stream body");
    }

    @Test
    void storedReplayRowDebugStringExcludesItsBody() throws Exception {
        var type = Class.forName("io.saasforge.app.im.stream.ImEventService$Row");
        var constructor = type.getDeclaredConstructor(ImEventService.Event.class, String.class);
        constructor.setAccessible(true);
        var row = constructor.newInstance(null, "private replay body");
        assertThat(row.toString()).doesNotContain("private replay body");
    }
}
