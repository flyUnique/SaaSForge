package io.saasforge.ai.adapter.persistence.mybatis;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.annotation.Version;

import java.time.Instant;

@TableName("ai_use_case")
public class AiUseCaseEntity {

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    Long id;
    @TableField("app_id")
    Long appId;
    @TableField("tenant_id")
    Long tenantId;
    @TableField("use_case_code")
    String useCaseCode;
    @TableField("execution_mode")
    String executionMode;
    @TableField("allow_raw_input")
    boolean allowRawInput;
    @TableField(value = "required_sensitive_permission", updateStrategy = FieldStrategy.ALWAYS)
    String requiredSensitivePermission;
    @TableField("model_profile_code")
    String modelProfileCode;
    @TableField("active_template_version")
    int activeTemplateVersion;
    @TableField("enabled")
    boolean enabled;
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

    public Long getVersionNo() {
        return versionNo;
    }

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

    public boolean isEnabled() {
        return enabled;
    }
}
