package io.saasforge.iam.adapter.persistence.mybatis.directory;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.Instant;

@TableName("iam_user_directory_sync_item")
public class DirectorySyncItemEntity {
    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;
    @TableField("run_id")
    private Long runId;
    @TableField("source_app_id")
    private Long sourceAppId;
    @TableField("tenant_id")
    private Long tenantId;
    @TableField("source_code")
    private String sourceCode;
    @TableField("enterprise_namespace")
    private String enterpriseNamespace;
    @TableField("attempt")
    private Integer attempt;
    @TableField("page_no")
    private Integer pageNo;
    @TableField("item_position")
    private Integer itemPosition;
    @TableField("external_user_uuid")
    private String externalUserUuid;
    @TableField("external_identity_id")
    private Long externalIdentityId;
    @TableField("user_id")
    private Long userId;
    @TableField("outcome")
    private String outcome;
    @TableField("error_code")
    private String errorCode;
    @TableField("actor_type")
    private String actorType;
    @TableField("actor_id")
    private Long actorId;
    @TableField("execution_reference")
    private String executionReference;
    @TableField("occurred_at")
    private Instant occurredAt;
    public Long getId() { return id; }
    public void setId(Long value) { this.id = value; }
    public Long getRunId() { return runId; }
    public void setRunId(Long value) { this.runId = value; }
    public Long getSourceAppId() { return sourceAppId; }
    public void setSourceAppId(Long value) { this.sourceAppId = value; }
    public Long getTenantId() { return tenantId; }
    public void setTenantId(Long value) { this.tenantId = value; }
    public String getSourceCode() { return sourceCode; }
    public void setSourceCode(String value) { this.sourceCode = value; }
    public String getEnterpriseNamespace() { return enterpriseNamespace; }
    public void setEnterpriseNamespace(String value) { this.enterpriseNamespace = value; }
    public Integer getAttempt() { return attempt; }
    public void setAttempt(Integer value) { this.attempt = value; }
    public Integer getPageNo() { return pageNo; }
    public void setPageNo(Integer value) { this.pageNo = value; }
    public Integer getItemPosition() { return itemPosition; }
    public void setItemPosition(Integer value) { this.itemPosition = value; }
    public String getExternalUserUuid() { return externalUserUuid; }
    public void setExternalUserUuid(String value) { this.externalUserUuid = value; }
    public Long getExternalIdentityId() { return externalIdentityId; }
    public void setExternalIdentityId(Long value) { this.externalIdentityId = value; }
    public Long getUserId() { return userId; }
    public void setUserId(Long value) { this.userId = value; }
    public String getOutcome() { return outcome; }
    public void setOutcome(String value) { this.outcome = value; }
    public String getErrorCode() { return errorCode; }
    public void setErrorCode(String value) { this.errorCode = value; }
    public String getActorType() { return actorType; }
    public void setActorType(String value) { this.actorType = value; }
    public Long getActorId() { return actorId; }
    public void setActorId(Long value) { this.actorId = value; }
    public String getExecutionReference() { return executionReference; }
    public void setExecutionReference(String value) { this.executionReference = value; }
    public Instant getOccurredAt() { return occurredAt; }
    public void setOccurredAt(Instant value) { this.occurredAt = value; }
}
