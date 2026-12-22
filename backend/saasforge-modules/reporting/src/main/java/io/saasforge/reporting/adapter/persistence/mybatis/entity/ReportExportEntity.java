package io.saasforge.reporting.adapter.persistence.mybatis.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.annotation.Version;
import java.time.Instant;

@TableName("report_export")
public class ReportExportEntity {
    private String annotationText;
    private String annotationVersion;
    public String getAnnotationText() { return annotationText; }
    public void setAnnotationText(String value) { annotationText = value; }
    public String getAnnotationVersion() { return annotationVersion; }
    public void setAnnotationVersion(String value) { annotationVersion = value; }
    private String businessType;
    private Long businessId;
    public String getBusinessType() { return businessType; }
    public void setBusinessType(String value) { businessType = value; }
    public Long getBusinessId() { return businessId; }
    public void setBusinessId(Long value) { businessId = value; }
    @TableId(type = IdType.ASSIGN_ID) private Long id;
    private Long sourceAppId; private Long tenantId; private Long snapshotId; private String idempotencyKey; private String format; private String status; private Long asyncJobId; private String fileCode; private String payloadDigest; private String errorCode; private String errorMessage; private Long requestedBy; private Instant createdAt; private Instant startedAt; private Instant finishedAt; private Instant updatedAt; @Version private Long versionNo;
    public Long getId() { return id; } public void setId(Long value) { id = value; } public Long getSourceAppId() { return sourceAppId; } public void setSourceAppId(Long value) { sourceAppId = value; } public Long getTenantId() { return tenantId; } public void setTenantId(Long value) { tenantId = value; } public Long getSnapshotId() { return snapshotId; } public void setSnapshotId(Long value) { snapshotId = value; } public String getIdempotencyKey() { return idempotencyKey; } public void setIdempotencyKey(String value) { idempotencyKey = value; } public String getFormat() { return format; } public void setFormat(String value) { format = value; } public String getStatus() { return status; } public void setStatus(String value) { status = value; } public Long getAsyncJobId() { return asyncJobId; } public void setAsyncJobId(Long value) { asyncJobId = value; } public String getFileCode() { return fileCode; } public void setFileCode(String value) { fileCode = value; } public String getPayloadDigest() { return payloadDigest; } public void setPayloadDigest(String value) { payloadDigest = value; } public String getErrorCode() { return errorCode; } public void setErrorCode(String value) { errorCode = value; } public String getErrorMessage() { return errorMessage; } public void setErrorMessage(String value) { errorMessage = value; } public Long getRequestedBy() { return requestedBy; } public void setRequestedBy(Long value) { requestedBy = value; } public Instant getCreatedAt() { return createdAt; } public void setCreatedAt(Instant value) { createdAt = value; } public Instant getStartedAt() { return startedAt; } public void setStartedAt(Instant value) { startedAt = value; } public Instant getFinishedAt() { return finishedAt; } public void setFinishedAt(Instant value) { finishedAt = value; } public Instant getUpdatedAt() { return updatedAt; } public void setUpdatedAt(Instant value) { updatedAt = value; } public Long getVersionNo() { return versionNo; } public void setVersionNo(Long value) { versionNo = value; }
}
