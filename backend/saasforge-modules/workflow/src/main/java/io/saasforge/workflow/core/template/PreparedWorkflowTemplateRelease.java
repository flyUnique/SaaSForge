package io.saasforge.workflow.core.template;

import io.saasforge.workflow.core.graph.CompiledWorkflowRelease;
import io.saasforge.workflow.core.WorkflowFlowMode;

import java.util.Map;
import java.util.Objects;

public record PreparedWorkflowTemplateRelease(
        Long templateId,
        Long appId,
        Long tenantId,
        String flowCode,
        int version,
        String authoringDigest,
        String revisionDigest,
        CompiledWorkflowRelease compiledRelease
) implements WorkflowTemplateReleasePreparation {

    public PreparedWorkflowTemplateRelease {
        WorkflowTemplateReleaseIdentity.validate(templateId, appId, tenantId, flowCode, version, authoringDigest);
        if (revisionDigest == null || !revisionDigest.matches("sha256:[0-9a-f]{64}")) {
            throw new IllegalArgumentException("revisionDigest must be a lowercase SHA-256 digest");
        }
        Objects.requireNonNull(compiledRelease, "compiledRelease must not be null");
        Object releaseValue = compiledRelease.compiledPayload().get("release");
        if (!(releaseValue instanceof Map<?, ?> releaseMetadata)
                || !authoringDigest.equals(releaseMetadata.get("authoringDigest"))) {
            throw new IllegalArgumentException(
                    "authoringDigest must match compiledRelease.compiledPayload.release.authoringDigest"
            );
        }
    }

    @Override
    public WorkflowFlowMode flowMode() { return WorkflowFlowMode.GRAPH; }
}
