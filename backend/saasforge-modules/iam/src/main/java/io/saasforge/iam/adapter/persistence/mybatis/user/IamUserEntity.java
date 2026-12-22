package io.saasforge.iam.adapter.persistence.mybatis.user;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.Instant;

@TableName("sys_user")
public class IamUserEntity {

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;

    @TableField("user_type")
    private String userType;

    @TableField(value = "username", updateStrategy = FieldStrategy.ALWAYS)
    private String username;

    @TableField(value = "mobile", updateStrategy = FieldStrategy.ALWAYS)
    private String mobile;

    @TableField(value = "email", updateStrategy = FieldStrategy.ALWAYS)
    private String email;

    @TableField("password_hash")
    private String passwordHash;

    @TableField(value = "display_name", updateStrategy = FieldStrategy.ALWAYS)
    private String displayName;

    @TableField("status")
    private String status;

    @TableField("mfa_enabled")
    private boolean mfaEnabled;

    @TableField(value = "last_login_at", updateStrategy = FieldStrategy.ALWAYS)
    private Instant lastLoginAt;

    @TableField("created_at")
    private Instant createdAt;

    @TableField("updated_at")
    private Instant updatedAt;

    @TableField("created_by_type")
    private String createdByType;

    @TableField("created_by_id")
    private Long createdById;

    @TableField("created_execution_reference")
    private String createdExecutionReference;

    @TableField("updated_by_type")
    private String updatedByType;

    @TableField("updated_by_id")
    private Long updatedById;

    @TableField("updated_execution_reference")
    private String updatedExecutionReference;

    @TableField("version_no")
    private long versionNo;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public String getUserType() {
        return userType;
    }

    public void setUserType(String userType) {
        this.userType = userType;
    }

    public String getUsername() {
        return username;
    }

    public void setUsername(String username) {
        this.username = username;
    }

    public String getMobile() {
        return mobile;
    }

    public void setMobile(String mobile) {
        this.mobile = mobile;
    }

    public String getEmail() {
        return email;
    }

    public void setEmail(String email) {
        this.email = email;
    }

    public String getPasswordHash() {
        return passwordHash;
    }

    public void setPasswordHash(String passwordHash) {
        this.passwordHash = passwordHash;
    }

    public String getDisplayName() {
        return displayName;
    }

    public void setDisplayName(String displayName) {
        this.displayName = displayName;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public boolean isMfaEnabled() {
        return mfaEnabled;
    }

    public void setMfaEnabled(boolean mfaEnabled) {
        this.mfaEnabled = mfaEnabled;
    }

    public Instant getLastLoginAt() {
        return lastLoginAt;
    }

    public void setLastLoginAt(Instant lastLoginAt) {
        this.lastLoginAt = lastLoginAt;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(Instant createdAt) {
        this.createdAt = createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(Instant updatedAt) {
        this.updatedAt = updatedAt;
    }

    public String getCreatedByType() {
        return createdByType;
    }

    public void setCreatedByType(String createdByType) {
        this.createdByType = createdByType;
    }

    public Long getCreatedById() {
        return createdById;
    }

    public void setCreatedById(Long createdById) {
        this.createdById = createdById;
    }

    public String getCreatedExecutionReference() {
        return createdExecutionReference;
    }

    public void setCreatedExecutionReference(String createdExecutionReference) {
        this.createdExecutionReference = createdExecutionReference;
    }

    public String getUpdatedByType() {
        return updatedByType;
    }

    public void setUpdatedByType(String updatedByType) {
        this.updatedByType = updatedByType;
    }

    public Long getUpdatedById() {
        return updatedById;
    }

    public void setUpdatedById(Long updatedById) {
        this.updatedById = updatedById;
    }

    public String getUpdatedExecutionReference() {
        return updatedExecutionReference;
    }

    public void setUpdatedExecutionReference(String updatedExecutionReference) {
        this.updatedExecutionReference = updatedExecutionReference;
    }

    public long getVersionNo() {
        return versionNo;
    }

    public void setVersionNo(long versionNo) {
        this.versionNo = versionNo;
    }
}
