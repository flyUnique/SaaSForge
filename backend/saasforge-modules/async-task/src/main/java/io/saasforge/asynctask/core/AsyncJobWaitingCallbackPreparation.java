package io.saasforge.asynctask.core;

import java.util.Map;
import java.util.Objects;

public record AsyncJobWaitingCallbackPreparation(
        String preparationCode,
        Map<String, Object> safePayload
) {

    public AsyncJobWaitingCallbackPreparation {
        preparationCode = Objects.requireNonNull(preparationCode, "preparationCode must not be null");
        safePayload = Map.copyOf(Objects.requireNonNull(safePayload, "safePayload must not be null"));
    }
}
