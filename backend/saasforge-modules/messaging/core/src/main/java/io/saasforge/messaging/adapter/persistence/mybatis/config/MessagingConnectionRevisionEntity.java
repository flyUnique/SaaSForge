package io.saasforge.messaging.adapter.persistence.mybatis.config;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import io.saasforge.common.persistence.mybatis.JsonbStringTypeHandler;

@TableName(value = "messaging_connection_revision", autoResultMap = true)
public class MessagingConnectionRevisionEntity extends MessagingConfigurationRevisionEntity {
    @TableField(value = "connection_id", updateStrategy = FieldStrategy.ALWAYS)
    private Long connectionId;
    @TableField(value = "settings_payload", typeHandler = JsonbStringTypeHandler.class)
    private String settingsPayload;
    @TableField(value = "credential_ciphertext", updateStrategy = FieldStrategy.ALWAYS)
    private String credentialCiphertext;
    @TableField(value = "credential_nonce", updateStrategy = FieldStrategy.ALWAYS)
    private String credentialNonce;
    @TableField(value = "credential_key_version", updateStrategy = FieldStrategy.ALWAYS)
    private String credentialKeyVersion;

    public Long getConnectionId() { return connectionId; }
    public void setConnectionId(Long value) { connectionId = value; }
    public String getSettingsPayload() { return settingsPayload; }
    public void setSettingsPayload(String value) { settingsPayload = value; }
    public String getCredentialCiphertext() { return credentialCiphertext; }
    public void setCredentialCiphertext(String value) { credentialCiphertext = value; }
    public String getCredentialNonce() { return credentialNonce; }
    public void setCredentialNonce(String value) { credentialNonce = value; }
    public String getCredentialKeyVersion() { return credentialKeyVersion; }
    public void setCredentialKeyVersion(String value) { credentialKeyVersion = value; }
}
