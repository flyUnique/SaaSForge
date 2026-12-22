package io.saasforge.workflow.core.template;

import io.saasforge.workflow.core.WorkflowFlowMode;

/** Immutable, exact server-side target prepared outside the publication transaction. */
public sealed interface WorkflowTemplateReleasePreparation
        permits PreparedWorkflowTemplateRelease {
    Long templateId();
    Long appId();
    Long tenantId();
    String flowCode();
    int version();
    String authoringDigest();
    String revisionDigest();
    WorkflowFlowMode flowMode();
}
