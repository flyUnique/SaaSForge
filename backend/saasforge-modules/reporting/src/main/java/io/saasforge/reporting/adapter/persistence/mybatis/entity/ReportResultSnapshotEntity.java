package io.saasforge.reporting.adapter.persistence.mybatis.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.Instant;

@TableName("report_result_snapshot")
public class ReportResultSnapshotEntity {

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;
    private Long sourceAppId;
    private Long tenantId;
    private Long executionId;
    private Long reportDefinitionId;
    private Long reportVersionId;
    private String compiledPlanDigest;
    private String dataScopeDigest;
    private String securityContextDigest;
    private String manifestJson;
    private String resultPayloadJson;
    private String payloadDigest;
    private String payloadStorageType;
    private Instant createdAt;
    @TableField(exist = false)
    private Long encodedPayloadBytes;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public Long getSourceAppId() { return sourceAppId; }
    public void setSourceAppId(Long sourceAppId) { this.sourceAppId = sourceAppId; }
    public Long getTenantId() { return tenantId; }
    public void setTenantId(Long tenantId) { this.tenantId = tenantId; }
    public Long getExecutionId() { return executionId; }
    public void setExecutionId(Long executionId) { this.executionId = executionId; }
    public Long getReportDefinitionId() { return reportDefinitionId; }
    public void setReportDefinitionId(Long reportDefinitionId) { this.reportDefinitionId = reportDefinitionId; }
    public Long getReportVersionId() { return reportVersionId; }
    public void setReportVersionId(Long reportVersionId) { this.reportVersionId = reportVersionId; }
    public String getCompiledPlanDigest() { return compiledPlanDigest; }
    public void setCompiledPlanDigest(String compiledPlanDigest) { this.compiledPlanDigest = compiledPlanDigest; }
    public String getDataScopeDigest() { return dataScopeDigest; }
    public void setDataScopeDigest(String dataScopeDigest) { this.dataScopeDigest = dataScopeDigest; }
    public String getSecurityContextDigest() { return securityContextDigest; }
    public void setSecurityContextDigest(String securityContextDigest) { this.securityContextDigest = securityContextDigest; }
    public String getManifestJson() { return manifestJson; }
    public void setManifestJson(String manifestJson) { this.manifestJson = manifestJson; }
    public String getResultPayloadJson() { return resultPayloadJson; }
    public void setResultPayloadJson(String resultPayloadJson) { this.resultPayloadJson = resultPayloadJson; }
    public String getPayloadDigest() { return payloadDigest; }
    public void setPayloadDigest(String payloadDigest) { this.payloadDigest = payloadDigest; }
    public String getPayloadStorageType() { return payloadStorageType; }
    public void setPayloadStorageType(String payloadStorageType) { this.payloadStorageType = payloadStorageType; }
    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }
    public Long getEncodedPayloadBytes() { return encodedPayloadBytes; }
    public void setEncodedPayloadBytes(Long encodedPayloadBytes) { this.encodedPayloadBytes = encodedPayloadBytes; }
}
