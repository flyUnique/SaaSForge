package io.saasforge.fileparsing.core.stage;

public enum FileParseStageOutcome {
    SUCCEEDED,
    PARTIALLY_SUCCEEDED,
    WAITING_CONFIRMATION,
    SKIPPED,
    FAILED,
    CANCELLED,
    TIMEOUT
}
