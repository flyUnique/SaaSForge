package io.saasforge.dataexchange.adapter.persistence.mybatis;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.Instant;

@TableName(value = "exchange_data_source_tenant_grant", autoResultMap = true)
public class DataSourceTenantGrantEntity {

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;

    @TableField("data_source_id")
    private Long dataSourceId;

    @TableField("tenant_id")
    private Long tenantId;

    @TableField("granted_by")
    private Long grantedBy;

    @TableField("created_at")
    private Instant createdAt;

    @TableField("grant_version")
    private long grantVersion;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public Long getDataSourceId() {
        return dataSourceId;
    }

    public void setDataSourceId(Long dataSourceId) {
        this.dataSourceId = dataSourceId;
    }

    public Long getTenantId() {
        return tenantId;
    }

    public void setTenantId(Long tenantId) {
        this.tenantId = tenantId;
    }

    public Long getGrantedBy() {
        return grantedBy;
    }

    public void setGrantedBy(Long grantedBy) {
        this.grantedBy = grantedBy;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(Instant createdAt) {
        this.createdAt = createdAt;
    }

    public long getGrantVersion() { return grantVersion; }

    public void setGrantVersion(long grantVersion) { this.grantVersion = grantVersion; }
}
