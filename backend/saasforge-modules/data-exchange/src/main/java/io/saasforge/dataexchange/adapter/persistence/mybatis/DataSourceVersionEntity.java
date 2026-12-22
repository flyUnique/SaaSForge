package io.saasforge.dataexchange.adapter.persistence.mybatis;

import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import io.saasforge.common.persistence.mybatis.JsonbStringTypeHandler;

@TableName(value = "exchange_data_source_version", autoResultMap = true)
public class DataSourceVersionEntity extends AbstractVersionEntity {

    @TableField("archive_reason")
    private String archiveReason;

    @TableField("pinned_execution_allowed")
    private boolean pinnedExecutionAllowed;

    @TableField("data_source_id")
    private Long dataSourceId;

    @TableField("database_type")
    private String databaseType;

    @TableField("credential_mode")
    private String credentialMode;

    @TableField("config_ref")
    private String configRef;

    @TableField(value = "connection_config", typeHandler = JsonbStringTypeHandler.class)
    private String connectionConfigJson;

    @TableField(value = "resource_policy", typeHandler = JsonbStringTypeHandler.class)
    private String resourcePolicyJson;

    @TableField("tenant_isolation_mode")
    private String tenantIsolationMode;

    @TableField("secret_ciphertext")
    private String secretCiphertext;

    @TableField("secret_iv")
    private String secretIv;

    @TableField("secret_key_version")
    private String secretKeyVersion;

    public Long getDataSourceId() {
        return dataSourceId;
    }

    public void setDataSourceId(Long dataSourceId) {
        this.dataSourceId = dataSourceId;
    }

    public String getDatabaseType() {
        return databaseType;
    }

    public void setDatabaseType(String databaseType) {
        this.databaseType = databaseType;
    }

    public String getCredentialMode() {
        return credentialMode;
    }

    public void setCredentialMode(String credentialMode) {
        this.credentialMode = credentialMode;
    }

    public String getConfigRef() {
        return configRef;
    }

    public void setConfigRef(String configRef) {
        this.configRef = configRef;
    }

    public String getConnectionConfigJson() {
        return connectionConfigJson;
    }

    public void setConnectionConfigJson(String connectionConfigJson) {
        this.connectionConfigJson = connectionConfigJson;
    }

    public String getResourcePolicyJson() {
        return resourcePolicyJson;
    }

    public void setResourcePolicyJson(String resourcePolicyJson) {
        this.resourcePolicyJson = resourcePolicyJson;
    }

    public String getTenantIsolationMode() {
        return tenantIsolationMode;
    }

    public void setTenantIsolationMode(String tenantIsolationMode) {
        this.tenantIsolationMode = tenantIsolationMode;
    }

    public String getSecretCiphertext() {
        return secretCiphertext;
    }

    public void setSecretCiphertext(String secretCiphertext) {
        this.secretCiphertext = secretCiphertext;
    }

    public String getSecretIv() {
        return secretIv;
    }

    public void setSecretIv(String secretIv) {
        this.secretIv = secretIv;
    }

    public String getSecretKeyVersion() {
        return secretKeyVersion;
    }

    public void setSecretKeyVersion(String secretKeyVersion) {
        this.secretKeyVersion = secretKeyVersion;
    }

    public String getArchiveReason() {
        return archiveReason;
    }

    public void setArchiveReason(String archiveReason) {
        this.archiveReason = archiveReason;
    }

    public boolean isPinnedExecutionAllowed() {
        return pinnedExecutionAllowed;
    }

    public void setPinnedExecutionAllowed(boolean pinnedExecutionAllowed) {
        this.pinnedExecutionAllowed = pinnedExecutionAllowed;
    }
}
