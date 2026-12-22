package io.saasforge.asynctask.core;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AsyncJobWritebackCommandTest {

    @Test
    void defensivelyCopiesPayloadWhilePreservingNullValues() {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("optional", null);
        AsyncJobWritebackCommand command = new AsyncJobWritebackCommand(
                context(), payload, "sha256:test", Instant.parse("2026-07-15T10:00:00Z")
        );

        payload.put("optional", "changed");

        assertThat(command.rawResultPayload()).containsEntry("optional", null);
        assertThatThrownBy(() -> command.rawResultPayload().put("new", true))
                .isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void rejectsNullJsonObjectKeysExplicitly() {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put(null, "value");

        assertThatThrownBy(() -> new AsyncJobWritebackCommand(
                context(), payload, "sha256:test", Instant.parse("2026-07-15T10:00:00Z")
        )).isInstanceOf(NullPointerException.class)
                .hasMessageContaining("key");
    }

    private AsyncJobWritebackContext context() {
        return new AsyncJobWritebackContext(1L, 1L, 9001L, 1, "inv-1", Set.of(AsyncJobWritebackOperation.RESULT), Instant.parse("2026-07-15T09:59:00Z"), Instant.parse("2026-07-15T10:10:00Z"), "key-1");
    }
}
