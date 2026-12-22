package io.saasforge.fileparsing.core.stage;

public enum FileParseStageReceiptStatus {
    PREPARED,
    DEFERRED,
    DISPATCH_PENDING,
    WAITING_CALLBACK,
    WAITING_NODES,
    WAITING_CONFIRMATION,
    SUCCEEDED,
    FAILED,
    CANCELLED
}
