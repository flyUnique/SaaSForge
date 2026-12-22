package io.saasforge.fileparsing.core.request;

public enum FileParseRequestStatus {
    CREATED,
    PROCESSING,
    WAITING_CALLBACK,
    WAITING_CONFIRMATION,
    CANDIDATE_READY,
    PARTIALLY_READY,
    ACCEPTED,
    PARTIALLY_ACCEPTED,
    REJECTED,
    CANCELLED,
    FAILED;

    public boolean isTerminal() {
        return this == ACCEPTED
                || this == PARTIALLY_ACCEPTED
                || this == REJECTED
                || this == CANCELLED
                || this == FAILED;
    }
}
