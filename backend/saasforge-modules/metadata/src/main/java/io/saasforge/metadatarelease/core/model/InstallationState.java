package io.saasforge.metadatarelease.core.model;

public enum InstallationState {
    RECEIVED,
    PREFLIGHTING,
    BINDING_REQUIRED,
    READY_TO_INSTALL,
    INSTALLING,
    CHECK_REQUIRED,
    APPROVAL_REQUIRED,
    PREVIEW_REQUIRED,
    READY,
    BLOCKED,
    FAILED
}
