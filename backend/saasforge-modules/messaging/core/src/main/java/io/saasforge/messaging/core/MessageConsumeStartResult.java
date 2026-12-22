package io.saasforge.messaging.core;

import java.util.Objects;

public record MessageConsumeStartResult(Status status, long versionNo) {

    public MessageConsumeStartResult {
        Objects.requireNonNull(status, "status must not be null");
    }

    public static MessageConsumeStartResult started(long versionNo) {
        return new MessageConsumeStartResult(Status.STARTED, versionNo);
    }

    public static MessageConsumeStartResult alreadySucceeded(long versionNo) {
        return new MessageConsumeStartResult(Status.ALREADY_SUCCEEDED, versionNo);
    }

    public static MessageConsumeStartResult alreadyProcessing(long versionNo) {
        return new MessageConsumeStartResult(Status.ALREADY_PROCESSING, versionNo);
    }

    public enum Status {
        STARTED,
        ALREADY_SUCCEEDED,
        ALREADY_PROCESSING
    }
}
