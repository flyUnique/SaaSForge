package io.saasforge.asynctask.port;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobWaitingCallbackPreparation;
import io.saasforge.asynctask.core.AsyncJobWaitingCallbackPrepared;

import java.time.Instant;
import java.util.Map;
import java.util.function.Consumer;

public interface AsyncJobWaitingCallbackPreparationHook {

    String jobType();

    AsyncJobWaitingCallbackPrepared prepare(
            AsyncJob job,
            AsyncJobWaitingCallbackPreparation preparation,
            Instant now
    );

    /** Owner-specific preparation shape. Job results, steps and evidence always use the common validator. */
    default void validatePreparation(AsyncJobWaitingCallbackPreparation preparation, Consumer<Map<String, Object>> commonValidator) {
        commonValidator.accept(preparation.safePayload());
    }

    void cancel(AsyncJob job, Instant now);
}
