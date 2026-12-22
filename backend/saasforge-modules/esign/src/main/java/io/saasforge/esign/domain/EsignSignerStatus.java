package io.saasforge.esign.domain;

public enum EsignSignerStatus {
    PENDING,
    SIGN_URL_READY,
    SIGNING,
    SIGNED,
    REJECTED,
    EXPIRED,
    CANCELLED,
    SKIPPED
}
