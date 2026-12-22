package io.saasforge.fileparsing.application.pipeline;

import io.saasforge.asynctask.core.AsyncJobWaitingCallbackPreparation;

import java.util.Map;
import java.util.Objects;

public class FileParseRemoteStageAwaitingCallback extends RuntimeException {

    private final Map<String, Object> resultPayload;
    private final AsyncJobWaitingCallbackPreparation preparation;

    public FileParseRemoteStageAwaitingCallback(
            String description,
            Map<String, Object> resultPayload,
            AsyncJobWaitingCallbackPreparation preparation
    ) {
        super(Objects.requireNonNull(description, "description must not be null"));
        this.resultPayload = Map.copyOf(Objects.requireNonNull(resultPayload, "resultPayload must not be null"));
        this.preparation = Objects.requireNonNull(preparation, "preparation must not be null");
    }

    public Map<String, Object> resultPayload() {
        return resultPayload;
    }

    public AsyncJobWaitingCallbackPreparation preparation() {
        return preparation;
    }
}
