package io.saasforge.iam.adapter.persistence.mybatis.directory;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.Instant;

@TableName("sys_user_external_identity")
public class IamExternalIdentityEntity {
    @TableField("authentication_version")
    private Long authenticationVersion;
    public Long getAuthenticationVersion() { return authenticationVersion; }
    public void setAuthenticationVersion(Long value) { authenticationVersion = value; }
    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;
    @TableField("tenant_id")
    private Long tenantId;
    @TableField("user_id")
    private Long userId;
    @TableField("source_code")
    private String sourceCode;
    @TableField("enterprise_namespace")
    private String enterpriseNamespace;
    @TableField("external_user_uuid")
    private String externalUserUuid;
    @TableField("ding_user_id")
    private String dingUserId;
    @TableField("union_id")
    private String unionId;
    @TableField("reported_update_time")
    private String reportedUpdateTime;
    @TableField("status")
    private String status;
    @TableField("binding_status")
    private String bindingStatus;
    @TableField("maintenance_mode")
    private String maintenanceMode;
    @TableField("last_sync_run_id")
    private Long lastSyncRunId;
    @TableField("bound_by_type")
    private String boundByType;
    @TableField("bound_by_id")
    private Long boundById;
    @TableField("bound_execution_reference")
    private String boundExecutionReference;
    @TableField("bound_at")
    private Instant boundAt;
    @TableField("unbound_by")
    private Long unboundBy;
    @TableField("unbound_at")
    private Instant unboundAt;
    @TableField("created_by_type")
    private String createdByType;
    @TableField("created_by_id")
    private Long createdById;
    @TableField("created_execution_reference")
    private String createdExecutionReference;
    @TableField("updated_by_type")
    private String updatedByType;
    @TableField("updated_by_id")
    private Long updatedById;
    @TableField("updated_execution_reference")
    private String updatedExecutionReference;
    @TableField("created_at")
    private Instant createdAt;
    @TableField("updated_at")
    private Instant updatedAt;
    @TableField("version_no")
    private long versionNo;

    public Long getId() { return id; }
    public void setId(Long value) { id = value; }
    public Long getTenantId() { return tenantId; }
    public void setTenantId(Long value) { tenantId = value; }

    public Long getUserId() { return userId; }
    public void setUserId(Long value) { userId = value; }

    public String getSourceCode() { return sourceCode; }
    public void setSourceCode(String value) { sourceCode = value; }

    public String getEnterpriseNamespace() { return enterpriseNamespace; }
    public void setEnterpriseNamespace(String value) { enterpriseNamespace = value; }

    public String getExternalUserUuid() { return externalUserUuid; }
    public void setExternalUserUuid(String value) { externalUserUuid = value; }

    public String getDingUserId() { return dingUserId; }
    public void setDingUserId(String value) { dingUserId = value; }

    public String getUnionId() { return unionId; }
    public void setUnionId(String value) { unionId = value; }

    public String getReportedUpdateTime() { return reportedUpdateTime; }
    public void setReportedUpdateTime(String value) { reportedUpdateTime = value; }

    public String getStatus() { return status; }
    public void setStatus(String value) { status = value; }

    public String getBindingStatus() { return bindingStatus; }
    public void setBindingStatus(String value) { bindingStatus = value; }

    public String getMaintenanceMode() { return maintenanceMode; }
    public void setMaintenanceMode(String value) { maintenanceMode = value; }

    public Long getLastSyncRunId() { return lastSyncRunId; }
    public void setLastSyncRunId(Long value) { lastSyncRunId = value; }

    public String getBoundByType() { return boundByType; }
    public void setBoundByType(String value) { boundByType = value; }

    public Long getBoundById() { return boundById; }
    public void setBoundById(Long value) { boundById = value; }

    public String getBoundExecutionReference() { return boundExecutionReference; }
    public void setBoundExecutionReference(String value) { boundExecutionReference = value; }

    public Instant getBoundAt() { return boundAt; }
    public void setBoundAt(Instant value) { boundAt = value; }

    public Long getUnboundBy() { return unboundBy; }
    public void setUnboundBy(Long value) { unboundBy = value; }

    public Instant getUnboundAt() { return unboundAt; }
    public void setUnboundAt(Instant value) { unboundAt = value; }

    public String getCreatedByType() { return createdByType; }
    public void setCreatedByType(String value) { createdByType = value; }

    public Long getCreatedById() { return createdById; }
    public void setCreatedById(Long value) { createdById = value; }

    public String getCreatedExecutionReference() { return createdExecutionReference; }
    public void setCreatedExecutionReference(String value) { createdExecutionReference = value; }

    public String getUpdatedByType() { return updatedByType; }
    public void setUpdatedByType(String value) { updatedByType = value; }

    public Long getUpdatedById() { return updatedById; }
    public void setUpdatedById(Long value) { updatedById = value; }

    public String getUpdatedExecutionReference() { return updatedExecutionReference; }
    public void setUpdatedExecutionReference(String value) { updatedExecutionReference = value; }

    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant value) { createdAt = value; }

    public Instant getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(Instant value) { updatedAt = value; }

    public long getVersionNo() { return versionNo; }
    public void setVersionNo(long value) { versionNo = value; }
}
