package io.saasforge.esign.domain;

public enum EsignFlowStatus {
    PREPARING,
    SIGN_URL_READY,
    SIGNING,
    COMPLETED_PENDING_ARCHIVE,
    COMPLETED,
    REJECTED,
    EXPIRED,
    CANCELLED,
    FAILED
}
