package io.saasforge.workflow.core;

import java.time.Instant;
import java.util.Objects;

public final class WorkflowInstance {

    private final Long tenantId;
    private final Long sourceAppId;
    private final Long instanceId;
    private final String flowCode;
    private final WorkflowFlowMode flowMode;
    private final int flowVersion;
    private final Long templateId;
    private final String expectedContentHash;
    private final Instant startedAt;
    private final Instant createdAt;
    private Instant completedAt;
    private Instant cancelledAt;
    private Instant updatedAt;
    private long versionNo;
    private WorkflowInstanceStatus status;

    public WorkflowInstance(
            Long tenantId,
            Long sourceAppId,
            Long instanceId,
            String flowCode,
            WorkflowFlowMode flowMode,
            int flowVersion,
            WorkflowInstanceStatus status,
            Instant startedAt,
            Instant completedAt,
            Instant cancelledAt,
            Instant createdAt,
            Instant updatedAt,
            long versionNo,
            Long templateId,
            String expectedContentHash
    ) {
        if (flowMode == WorkflowFlowMode.GRAPH && (templateId == null || expectedContentHash == null)) {
            throw new IllegalArgumentException("graph workflow requires its exact published template and content hash");
        }
        if (templateId != null && templateId <= 0) {
            throw new IllegalArgumentException("templateId must be positive when present");
        }
        if (expectedContentHash != null && (templateId == null
                || !expectedContentHash.matches("sha256:[0-9a-f]{64}"))) {
            throw new IllegalArgumentException("expectedContentHash requires a templateId and an exact sha256 digest");
        }
        this.tenantId = Objects.requireNonNull(tenantId, "tenantId must not be null");
        this.sourceAppId = Objects.requireNonNull(sourceAppId, "sourceAppId must not be null");
        this.instanceId = Objects.requireNonNull(instanceId, "instanceId must not be null");
        this.flowCode = Objects.requireNonNull(flowCode, "flowCode must not be null");
        this.flowMode = Objects.requireNonNull(flowMode, "flowMode must not be null");
        this.flowVersion = flowVersion;
        this.templateId = templateId;
        this.expectedContentHash = expectedContentHash;
        this.status = Objects.requireNonNull(status, "status must not be null");
        this.startedAt = startedAt;
        this.completedAt = completedAt;
        this.cancelledAt = cancelledAt;
        this.createdAt = createdAt;
        this.updatedAt = updatedAt;
        this.versionNo = versionNo;
    }

    public Long tenantId() {
        return tenantId;
    }

    public Long sourceAppId() {
        return sourceAppId;
    }

    public Long instanceId() {
        return instanceId;
    }

    public String flowCode() {
        return flowCode;
    }

    public WorkflowFlowMode flowMode() {
        return flowMode;
    }

    public int flowVersion() {
        return flowVersion;
    }

    public Long templateId() {
        return templateId;
    }

    public String expectedContentHash() {
        return expectedContentHash;
    }

    public WorkflowInstanceStatus status() {
        return status;
    }



    public Instant startedAt() {
        return startedAt;
    }

    public Instant completedAt() {
        return completedAt;
    }

    public Instant cancelledAt() {
        return cancelledAt;
    }

    public Instant createdAt() {
        return createdAt;
    }

    public Instant updatedAt() {
        return updatedAt;
    }

    public long versionNo() {
        return versionNo;
    }








    public void cancel(Instant now) {
        if (status == WorkflowInstanceStatus.COMPLETED || status == WorkflowInstanceStatus.CANCELLED) {
            return;
        }
        status = WorkflowInstanceStatus.CANCELLED;
        cancelledAt = now;
        touch(now);
    }

    void touch(Instant now) {
        if (now != null) {
            updatedAt = now;
        }
        versionNo += 1;
    }

}
