package io.saasforge.esign.adapter.persistence.mybatis;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.annotation.Version;

import java.math.BigDecimal;
import java.time.Instant;

@TableName("esign_sign_field")
public class EsignSignFieldEntity {

    @TableId(value = "id", type = IdType.ASSIGN_ID) private Long id;
    @TableField("tenant_id") private Long tenantId;
    @TableField("source_app_id") private Long sourceAppId;
    @TableField("flow_id") private Long flowId;
    @TableField("signer_id") private Long signerId;
    @TableField("field_key") private String fieldKey;
    @TableField("action") private String action;
    @TableField("position_type") private String positionType;
    @TableField("page_no") private Integer pageNo;
    @TableField("position_x") private BigDecimal x;
    @TableField("position_y") private BigDecimal y;
    @TableField("width") private BigDecimal width;
    @TableField("height") private BigDecimal height;
    @TableField("keyword") private String keyword;
    @TableField("keyword_offset_x") private BigDecimal keywordOffsetX;
    @TableField("keyword_offset_y") private BigDecimal keywordOffsetY;
    @TableField("keyword_occurrence") private Integer keywordOccurrence;
    @TableField("provider_field_id") private String providerFieldId;
    @Version @TableField("version_no") private Long versionNo;
    @TableField("created_at") private Instant createdAt;
    @TableField("updated_at") private Instant updatedAt;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public Long getTenantId() { return tenantId; }
    public void setTenantId(Long tenantId) { this.tenantId = tenantId; }
    public Long getSourceAppId() { return sourceAppId; }
    public void setSourceAppId(Long sourceAppId) { this.sourceAppId = sourceAppId; }
    public Long getFlowId() { return flowId; }
    public void setFlowId(Long flowId) { this.flowId = flowId; }
    public Long getSignerId() { return signerId; }
    public void setSignerId(Long signerId) { this.signerId = signerId; }
    public String getFieldKey() { return fieldKey; }
    public void setFieldKey(String fieldKey) { this.fieldKey = fieldKey; }
    public String getAction() { return action; }
    public void setAction(String action) { this.action = action; }
    public String getPositionType() { return positionType; }
    public void setPositionType(String positionType) { this.positionType = positionType; }
    public Integer getPageNo() { return pageNo; }
    public void setPageNo(Integer pageNo) { this.pageNo = pageNo; }
    public BigDecimal getX() { return x; }
    public void setX(BigDecimal x) { this.x = x; }
    public BigDecimal getY() { return y; }
    public void setY(BigDecimal y) { this.y = y; }
    public BigDecimal getWidth() { return width; }
    public void setWidth(BigDecimal width) { this.width = width; }
    public BigDecimal getHeight() { return height; }
    public void setHeight(BigDecimal height) { this.height = height; }
    public String getKeyword() { return keyword; }
    public void setKeyword(String keyword) { this.keyword = keyword; }
    public BigDecimal getKeywordOffsetX() { return keywordOffsetX; }
    public void setKeywordOffsetX(BigDecimal keywordOffsetX) { this.keywordOffsetX = keywordOffsetX; }
    public BigDecimal getKeywordOffsetY() { return keywordOffsetY; }
    public void setKeywordOffsetY(BigDecimal keywordOffsetY) { this.keywordOffsetY = keywordOffsetY; }
    public Integer getKeywordOccurrence() { return keywordOccurrence; }
    public void setKeywordOccurrence(Integer keywordOccurrence) { this.keywordOccurrence = keywordOccurrence; }
    public String getProviderFieldId() { return providerFieldId; }
    public void setProviderFieldId(String providerFieldId) { this.providerFieldId = providerFieldId; }
    public Long getVersionNo() { return versionNo; }
    public void setVersionNo(Long versionNo) { this.versionNo = versionNo; }
    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(Instant updatedAt) { this.updatedAt = updatedAt; }
}
