package io.saasforge.metadatarelease.core.model;

/** Read-only publication stage of one installation; independent of its technical install state. */
public enum PublicationStatus {
    NOT_INSTALLED,
    INSTALLED,
    PENDING_APPLICATION,
    PENDING_ACTIVATION,
    ROUTE_ACTIVE,
    PAUSED,
    STABLE_BASELINE,
    ROLLED_BACK,
    SUPERSEDED,
    FORMAL_APPLIED,
    FORMAL_REVERTED
}
