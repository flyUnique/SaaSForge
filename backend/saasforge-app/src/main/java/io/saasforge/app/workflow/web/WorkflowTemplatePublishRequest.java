package io.saasforge.app.workflow.web;

import io.saasforge.metadata.MetadataScope;

/** Mandatory optimistic concurrency preconditions; authority comes exclusively from SecurityContext. */
public record WorkflowTemplatePublishRequest(@com.fasterxml.jackson.annotation.JsonProperty("metadataScope") @io.swagger.v3.oas.annotations.media.Schema(implementation = String.class, allowableValues = {"APP", "TENANT"}) MetadataScope scope, String expectedAuthoringDigest, String expectedRevisionDigest) implements io.saasforge.app.web.support.MetadataScopeBodyContract {
    public WorkflowTemplatePublishRequest {
        java.util.Objects.requireNonNull(scope, "scope must not be null");
        if (expectedAuthoringDigest == null || expectedAuthoringDigest.isBlank()
                || expectedRevisionDigest == null || expectedRevisionDigest.isBlank()) {
            throw new IllegalArgumentException("expectedAuthoringDigest and expectedRevisionDigest are required");
        }
    }
}
