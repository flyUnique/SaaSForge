package io.saasforge.httpclient.adapter.persistence.mybatis.httpprofile;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import io.saasforge.common.persistence.mybatis.JsonbStringTypeHandler;

import java.time.Instant;

@TableName(value = "http_endpoint_profile", autoResultMap = true)
public class HttpEndpointProfileEntity {

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;
    @TableField("app_id")
    private Long appId;
    @TableField("tenant_id")
    private Long tenantId;
    @TableField("profile_code")
    private String profileCode;
    @TableField("profile_name")
    private String profileName;
    @TableField("base_url")
    private String baseUrl;
    @TableField(value = "allowed_path_patterns", typeHandler = JsonbStringTypeHandler.class)
    private String allowedPathPatterns;
    @TableField(value = "allowed_methods", typeHandler = JsonbStringTypeHandler.class)
    private String allowedMethods;
    @TableField(value = "allowed_header_names", typeHandler = JsonbStringTypeHandler.class)
    private String allowedHeaderNames;
    @TableField("allow_private_network")
    private boolean allowPrivateNetwork;
    @TableField("auth_type")
    private String authType;
    @TableField(value = "credential_binding_id", updateStrategy = FieldStrategy.ALWAYS)
    private Long credentialBindingId;
    @TableField(value = "tls_binding_id", updateStrategy = FieldStrategy.ALWAYS)
    private Long tlsBindingId;
    @TableField(value = "auth_options", typeHandler = JsonbStringTypeHandler.class)
    private String authOptions;
    @TableField("timeout_seconds")
    private int timeoutSeconds;
    @TableField("status")
    private String status;
    @TableField("created_at")
    private Instant createdAt;
    @TableField("updated_at")
    private Instant updatedAt;
    @TableField("version_no")
    private long versionNo;

    @TableField("created_by")
    private Long createdBy;
    @TableField("updated_by")
    private Long updatedBy;

    public Long getCreatedBy() { return createdBy; }
    public void setCreatedBy(Long value) { createdBy = value; }
    public Long getUpdatedBy() { return updatedBy; }
    public void setUpdatedBy(Long value) { updatedBy = value; }

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public Long getAppId() { return appId; }
    public void setAppId(Long appId) { this.appId = appId; }
    public Long getTenantId() { return tenantId; }
    public void setTenantId(Long tenantId) { this.tenantId = tenantId; }
    public String getProfileCode() { return profileCode; }
    public void setProfileCode(String profileCode) { this.profileCode = profileCode; }
    public String getProfileName() { return profileName; }
    public void setProfileName(String profileName) { this.profileName = profileName; }
    public String getBaseUrl() { return baseUrl; }
    public void setBaseUrl(String baseUrl) { this.baseUrl = baseUrl; }
    public String getAllowedPathPatterns() { return allowedPathPatterns; }
    public void setAllowedPathPatterns(String allowedPathPatterns) { this.allowedPathPatterns = allowedPathPatterns; }
    public String getAllowedMethods() { return allowedMethods; }
    public void setAllowedMethods(String allowedMethods) { this.allowedMethods = allowedMethods; }
    public String getAllowedHeaderNames() { return allowedHeaderNames; }
    public void setAllowedHeaderNames(String allowedHeaderNames) { this.allowedHeaderNames = allowedHeaderNames; }
    public boolean isAllowPrivateNetwork() { return allowPrivateNetwork; }
    public void setAllowPrivateNetwork(boolean allowPrivateNetwork) { this.allowPrivateNetwork = allowPrivateNetwork; }
    public String getAuthType() { return authType; }
    public void setAuthType(String authType) { this.authType = authType; }
    public Long getCredentialBindingId() { return credentialBindingId; }
    public void setCredentialBindingId(Long value) { credentialBindingId = value; }
    public Long getTlsBindingId() { return tlsBindingId; }
    public void setTlsBindingId(Long value) { tlsBindingId = value; }
    public String getAuthOptions() { return authOptions; }
    public void setAuthOptions(String value) { authOptions = value; }

    public int getTimeoutSeconds() { return timeoutSeconds; }
    public void setTimeoutSeconds(int timeoutSeconds) { this.timeoutSeconds = timeoutSeconds; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(Instant updatedAt) { this.updatedAt = updatedAt; }
    public long getVersionNo() { return versionNo; }
    public void setVersionNo(long versionNo) { this.versionNo = versionNo; }
}
