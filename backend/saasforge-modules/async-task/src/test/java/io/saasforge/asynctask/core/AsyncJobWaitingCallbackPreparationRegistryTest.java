package io.saasforge.asynctask.core;

import io.saasforge.asynctask.port.AsyncJobWaitingCallbackPreparationHook;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AsyncJobWaitingCallbackPreparationRegistryTest {

    @Test
    void rejectsDuplicateJobTypeHooks() {
        assertThatThrownBy(() -> new AsyncJobWaitingCallbackPreparationRegistry(List.of(
                new StubHook("file.parse"),
                new StubHook("file.parse")
        )))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("duplicate")
                .hasMessageContaining("file.parse");
    }

    @Test
    void rejectsResolvingAnUnregisteredJobType() {
        AsyncJobWaitingCallbackPreparationRegistry registry = new AsyncJobWaitingCallbackPreparationRegistry(
                List.of(new StubHook("file.parse"))
        );

        assertThatThrownBy(() -> registry.resolve("unknown.type"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("unknown.type");
    }

    @Test
    void resolvesTheOnlyRegisteredHookForItsJobType() {
        StubHook hook = new StubHook("file.parse");
        AsyncJobWaitingCallbackPreparationRegistry registry = new AsyncJobWaitingCallbackPreparationRegistry(List.of(hook));

        assertThat(registry.resolve("file.parse")).isSameAs(hook);
    }

    private record StubHook(String jobType) implements AsyncJobWaitingCallbackPreparationHook {

        @Override
        public AsyncJobWaitingCallbackPrepared prepare(
                AsyncJob job,
                AsyncJobWaitingCallbackPreparation preparation,
                Instant now
        ) {
            return new AsyncJobWaitingCallbackPrepared("prepare.callback", Map.of());
        }

        @Override
        public void cancel(AsyncJob job, Instant now) {
        }
    }
}
