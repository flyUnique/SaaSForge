package io.saasforge.contract.domain;

public enum ContractInstanceStatus {
    PREPARING,
    GENERATED,
    SIGNING,
    SIGNED,
    SIGN_REJECTED,
    SIGN_EXPIRED,
    CANCELLED,
    FAILED
}
