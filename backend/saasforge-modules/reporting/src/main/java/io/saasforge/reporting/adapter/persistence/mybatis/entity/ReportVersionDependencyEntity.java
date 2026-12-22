package io.saasforge.reporting.adapter.persistence.mybatis.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.Instant;

@TableName("report_version_dependency")
public class ReportVersionDependencyEntity {
    @TableId(value = "id", type = IdType.ASSIGN_ID) private Long id;
    @TableField("app_id") private Long appId;
    @TableField("report_version_id") private Long reportVersionId;
    @TableField("dependency_type") private String dependencyType;
    @TableField("dependency_resource_id") private Long dependencyResourceId;
    @TableField("dependency_version_id") private Long dependencyVersionId;
    @TableField("dependency_key") private String dependencyKey;
    @TableField("dependency_contract_version") private String dependencyContractVersion;
    @TableField("dependency_digest") private String dependencyDigest;
    @TableField("created_at") private Instant createdAt;
    public Long getId() { return id; } public void setId(Long value) { id = value; }
    public Long getAppId() { return appId; } public void setAppId(Long value) { appId = value; }
    public Long getReportVersionId() { return reportVersionId; } public void setReportVersionId(Long value) { reportVersionId = value; }
    public String getDependencyType() { return dependencyType; } public void setDependencyType(String value) { dependencyType = value; }
    public Long getDependencyResourceId() { return dependencyResourceId; } public void setDependencyResourceId(Long value) { dependencyResourceId = value; }
    public Long getDependencyVersionId() { return dependencyVersionId; } public void setDependencyVersionId(Long value) { dependencyVersionId = value; }
    public String getDependencyKey() { return dependencyKey; } public void setDependencyKey(String value) { dependencyKey = value; }
    public String getDependencyContractVersion() { return dependencyContractVersion; } public void setDependencyContractVersion(String value) { dependencyContractVersion = value; }
    public String getDependencyDigest() { return dependencyDigest; } public void setDependencyDigest(String value) { dependencyDigest = value; }
    public Instant getCreatedAt() { return createdAt; } public void setCreatedAt(Instant value) { createdAt = value; }
}
