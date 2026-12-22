package io.saasforge.dataexchange.domain.common;

public enum ExchangeArchiveReason {
    SUPERSEDED,
    RETIRED,
    SECURITY_REVOKED;

    public boolean pinnedExecutionAllowed() {
        return this != SECURITY_REVOKED;
    }
}
