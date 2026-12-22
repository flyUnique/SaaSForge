package io.saasforge.app.workflow.authority.persistence;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.Instant;

@TableName("workflow_run_execution_authority")
public class WorkflowRunExecutionAuthorityEntity {

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;
    @TableField("tenant_id")
    private Long tenantId;
    @TableField("source_app_id")
    private Long sourceAppId;
    @TableField("workflow_instance_id")
    private Long workflowInstanceId;
    @TableField("app_code")
    private String appCode;
    @TableField("app_name")
    private String appName;
    @TableField("app_version")
    private Long appVersion;
    @TableField("principal_type")
    private String principalType;
    @TableField("principal_id")
    private Long principalId;
    @TableField("authentication_method")
    private String authenticationMethod;
    @TableField("session_id")
    private Long sessionId;
    @TableField("trace_id")
    private String traceId;
    @TableField("role_digest")
    private String roleDigest;
    @TableField("permission_digest")
    private String permissionDigest;
    @TableField("data_scope_digest")
    private String dataScopeDigest;
    @TableField("org_context_digest")
    private String orgContextDigest;
    @TableField("created_at")
    private Instant createdAt;

    @TableField("manual_start_request_id")
    private String manualStartRequestId;
    @TableField("manual_start_digest")
    private String manualStartDigest;

    public String getManualStartRequestId() {
        return manualStartRequestId;
    }

    public void setManualStartRequestId(String manualStartRequestId) {
        this.manualStartRequestId = manualStartRequestId;
    }

    public String getManualStartDigest() {
        return manualStartDigest;
    }

    public void setManualStartDigest(String manualStartDigest) {
        this.manualStartDigest = manualStartDigest;
    }

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public Long getTenantId() {
        return tenantId;
    }

    public void setTenantId(Long tenantId) {
        this.tenantId = tenantId;
    }

    public Long getSourceAppId() {
        return sourceAppId;
    }

    public void setSourceAppId(Long sourceAppId) {
        this.sourceAppId = sourceAppId;
    }

    public Long getWorkflowInstanceId() {
        return workflowInstanceId;
    }

    public void setWorkflowInstanceId(Long workflowInstanceId) {
        this.workflowInstanceId = workflowInstanceId;
    }

    public String getAppCode() {
        return appCode;
    }

    public void setAppCode(String appCode) {
        this.appCode = appCode;
    }

    public String getAppName() {
        return appName;
    }

    public void setAppName(String appName) {
        this.appName = appName;
    }

    public Long getAppVersion() {
        return appVersion;
    }

    public void setAppVersion(Long appVersion) {
        this.appVersion = appVersion;
    }

    public String getPrincipalType() {
        return principalType;
    }

    public void setPrincipalType(String principalType) {
        this.principalType = principalType;
    }

    public Long getPrincipalId() {
        return principalId;
    }

    public void setPrincipalId(Long principalId) {
        this.principalId = principalId;
    }

    public String getAuthenticationMethod() {
        return authenticationMethod;
    }

    public void setAuthenticationMethod(String authenticationMethod) {
        this.authenticationMethod = authenticationMethod;
    }

    public Long getSessionId() {
        return sessionId;
    }

    public void setSessionId(Long sessionId) {
        this.sessionId = sessionId;
    }

    public String getTraceId() {
        return traceId;
    }

    public void setTraceId(String traceId) {
        this.traceId = traceId;
    }

    public String getRoleDigest() {
        return roleDigest;
    }

    public void setRoleDigest(String roleDigest) {
        this.roleDigest = roleDigest;
    }

    public String getPermissionDigest() {
        return permissionDigest;
    }

    public void setPermissionDigest(String permissionDigest) {
        this.permissionDigest = permissionDigest;
    }

    public String getDataScopeDigest() {
        return dataScopeDigest;
    }

    public void setDataScopeDigest(String dataScopeDigest) {
        this.dataScopeDigest = dataScopeDigest;
    }

    public String getOrgContextDigest() {
        return orgContextDigest;
    }

    public void setOrgContextDigest(String orgContextDigest) {
        this.orgContextDigest = orgContextDigest;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(Instant createdAt) {
        this.createdAt = createdAt;
    }
}
