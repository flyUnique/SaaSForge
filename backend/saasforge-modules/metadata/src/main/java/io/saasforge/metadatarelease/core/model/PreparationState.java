package io.saasforge.metadatarelease.core.model;

public enum PreparationState {
    ATTACHMENT_REQUIRED,
    BINDING_REQUIRED,
    PREPARING,
    CHECK_REQUIRED,
    APPROVAL_REQUIRED,
    PREVIEW_REQUIRED,
    BLOCKED,
    READY,
    FAILED
}
