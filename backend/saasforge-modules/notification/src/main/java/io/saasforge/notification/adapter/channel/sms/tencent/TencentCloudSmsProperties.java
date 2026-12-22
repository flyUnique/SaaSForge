package io.saasforge.notification.adapter.channel.sms.tencent;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.LinkedHashMap;
import java.util.Map;

@ConfigurationProperties(prefix = "saasforge.notification.sms.tencent")
public class TencentCloudSmsProperties {

    private boolean enabled;
    private String providerCode = "tencent-cloud-sms";
    private String secretId;
    private String secretKey;
    private String sdkAppId;
    private String sign;
    private String senderId;
    private Map<String, String> recipientPhoneNumbers = new LinkedHashMap<>();

    public void validate() {
        if (!enabled) {
            return;
        }
        requireText(secretId, "Tencent Cloud SMS secretId must not be blank when enabled");
        requireText(secretKey, "Tencent Cloud SMS secretKey must not be blank when enabled");
        requireText(sdkAppId, "Tencent Cloud SMS sdkAppId must not be blank when enabled");
    }

    public String resolveRecipientPhoneNumber(String recipientId, String recipientAddressHash) {
        if (recipientId != null && recipientPhoneNumbers.containsKey(recipientId)) {
            return recipientPhoneNumbers.get(recipientId);
        }
        if (recipientAddressHash != null && recipientPhoneNumbers.containsKey(recipientAddressHash)) {
            return recipientPhoneNumbers.get(recipientAddressHash);
        }
        return null;
    }

    private static void requireText(String value, String message) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(message);
        }
    }

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public String getProviderCode() {
        return providerCode;
    }

    public void setProviderCode(String providerCode) {
        this.providerCode = providerCode;
    }

    public String getSecretId() {
        return secretId;
    }

    public void setSecretId(String secretId) {
        this.secretId = secretId;
    }

    public String getSecretKey() {
        return secretKey;
    }

    public void setSecretKey(String secretKey) {
        this.secretKey = secretKey;
    }

    public String getSdkAppId() {
        return sdkAppId;
    }

    public void setSdkAppId(String sdkAppId) {
        this.sdkAppId = sdkAppId;
    }

    public String getSign() {
        return sign;
    }

    public void setSign(String sign) {
        this.sign = sign;
    }

    public String getSenderId() {
        return senderId;
    }

    public void setSenderId(String senderId) {
        this.senderId = senderId;
    }

    public Map<String, String> getRecipientPhoneNumbers() {
        return recipientPhoneNumbers;
    }

    public void setRecipientPhoneNumbers(Map<String, String> recipientPhoneNumbers) {
        this.recipientPhoneNumbers = recipientPhoneNumbers == null
                ? new LinkedHashMap<>()
                : new LinkedHashMap<>(recipientPhoneNumbers);
    }
}
