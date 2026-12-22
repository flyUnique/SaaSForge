package io.saasforge.dataexchange.adapter.persistence.mybatis;

import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import io.saasforge.common.persistence.mybatis.JsonbStringTypeHandler;

@TableName(value = "exchange_query_version", autoResultMap = true)
public class QueryVersionEntity extends AbstractVersionEntity {

    @TableField("archive_reason")
    private String archiveReason;

    @TableField("pinned_execution_allowed")
    private boolean pinnedExecutionAllowed;

    @TableField("query_id")
    private Long queryId;

    @TableField("query_sql")
    private String sql;

    @TableField("data_scope")
    private String dataScope;

    @TableField("data_source_id")
    private Long dataSourceId;

    @TableField("data_source_version_id")
    private Long dataSourceVersionId;

    @TableField("data_source_version_digest")
    private String dataSourceVersionDigest;

    @TableField(value = "security_scope_contract", typeHandler = JsonbStringTypeHandler.class)
    private String securityScopeContractJson;

    @TableField("security_scope_contract_digest")
    private String securityScopeContractDigest;

    @TableField(value = "parameter_schema", typeHandler = JsonbStringTypeHandler.class)
    private String parameterSchemaJson;

    @TableField(value = "output_schema", typeHandler = JsonbStringTypeHandler.class)
    private String outputSchemaJson;

    @TableField("max_rows")
    private int maxRows;

    @TableField("query_timeout_seconds")
    private int queryTimeoutSeconds;

    public Long getQueryId() {
        return queryId;
    }

    public void setQueryId(Long queryId) {
        this.queryId = queryId;
    }

    public String getSql() {
        return sql;
    }

    public void setSql(String sql) {
        this.sql = sql;
    }

    public String getDataScope() {
        return dataScope;
    }

    public void setDataScope(String dataScope) {
        this.dataScope = dataScope;
    }

    public Long getDataSourceId() {
        return dataSourceId;
    }

    public void setDataSourceId(Long dataSourceId) {
        this.dataSourceId = dataSourceId;
    }

    public Long getDataSourceVersionId() {
        return dataSourceVersionId;
    }

    public void setDataSourceVersionId(Long dataSourceVersionId) {
        this.dataSourceVersionId = dataSourceVersionId;
    }

    public String getDataSourceVersionDigest() {
        return dataSourceVersionDigest;
    }

    public void setDataSourceVersionDigest(String dataSourceVersionDigest) {
        this.dataSourceVersionDigest = dataSourceVersionDigest;
    }

    public String getSecurityScopeContractJson() {
        return securityScopeContractJson;
    }

    public void setSecurityScopeContractJson(String securityScopeContractJson) {
        this.securityScopeContractJson = securityScopeContractJson;
    }

    public String getSecurityScopeContractDigest() {
        return securityScopeContractDigest;
    }

    public void setSecurityScopeContractDigest(String securityScopeContractDigest) {
        this.securityScopeContractDigest = securityScopeContractDigest;
    }

    public String getParameterSchemaJson() {
        return parameterSchemaJson;
    }

    public void setParameterSchemaJson(String parameterSchemaJson) {
        this.parameterSchemaJson = parameterSchemaJson;
    }

    public String getOutputSchemaJson() {
        return outputSchemaJson;
    }

    public void setOutputSchemaJson(String outputSchemaJson) {
        this.outputSchemaJson = outputSchemaJson;
    }

    public int getMaxRows() {
        return maxRows;
    }

    public void setMaxRows(int maxRows) {
        this.maxRows = maxRows;
    }

    public int getQueryTimeoutSeconds() {
        return queryTimeoutSeconds;
    }

    public void setQueryTimeoutSeconds(int queryTimeoutSeconds) {
        this.queryTimeoutSeconds = queryTimeoutSeconds;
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
