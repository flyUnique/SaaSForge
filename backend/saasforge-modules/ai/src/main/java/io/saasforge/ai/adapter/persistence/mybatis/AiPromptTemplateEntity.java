package io.saasforge.ai.adapter.persistence.mybatis;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.annotation.Version;
import io.saasforge.common.persistence.mybatis.JsonbStringTypeHandler;

import java.math.BigDecimal;
import java.time.Instant;

@TableName(value = "ai_prompt_template", autoResultMap = true)
public class AiPromptTemplateEntity {

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    Long id;
    @TableField("app_id")
    Long appId;
    @TableField("tenant_id")
    Long tenantId;
    @TableField("use_case_code")
    String useCaseCode;
    @TableField("template_version")
    int templateVersion;
    @TableField("system_prompt_template")
    String systemPromptTemplate;
    @TableField("user_prompt_template")
    String userPromptTemplate;
    @TableField(value = "variable_schema_json", typeHandler = JsonbStringTypeHandler.class)
    String variableSchemaJson;
    @TableField(value = "output_json_schema", typeHandler = JsonbStringTypeHandler.class)
    String outputJsonSchema;
    @TableField("temperature")
    BigDecimal temperature;
    @TableField("max_output_tokens")
    int maxOutputTokens;
    @TableField("status")
    String status;
    @TableField(value = "created_by", updateStrategy = FieldStrategy.NEVER)
    Long createdBy;
    @TableField("updated_by")
    Long updatedBy;
    @TableField(value = "created_at", updateStrategy = FieldStrategy.NEVER)
    Instant createdAt;
    @TableField("updated_at")
    Instant updatedAt;
    @Version
    @TableField("version_no")
    Long versionNo;

    public Long getId() {
        return id;
    }

    public Long getAppId() {
        return appId;
    }

    public Long getTenantId() {
        return tenantId;
    }

    public String getUseCaseCode() {
        return useCaseCode;
    }

    public int getTemplateVersion() {
        return templateVersion;
    }

    public String getStatus() {
        return status;
    }
}
