package io.saasforge.payment.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.net.URI;
import java.net.URISyntaxException;
import java.time.Duration;

@ConfigurationProperties(prefix = "saasforge.payment")
public class PaymentProperties {

    private Manual manual = new Manual();
    private Wechat wechat = new Wechat();

    public void validateManual() {
        if (!manual.enabled) {
            return;
        }
        requireText(manual.transferInstructions, "payment manual transferInstructions must not be blank when enabled");
    }

    public void validateWechat() {
        if (!wechat.enabled) {
            return;
        }
        requireText(wechat.appId, "payment wechat appId must not be blank when enabled");
        requireText(wechat.merchantId, "payment wechat merchantId must not be blank when enabled");
        requireText(
                wechat.merchantCertificateSerialNo,
                "payment wechat merchantCertificateSerialNo must not be blank when enabled"
        );
        requireText(
                wechat.merchantPrivateKeyPath,
                "payment wechat merchantPrivateKeyPath must not be blank when enabled"
        );
        requireText(wechat.apiV3Key, "payment wechat apiV3Key must not be blank when enabled");
        requireText(wechat.wechatPublicKeyId, "payment wechat wechatPublicKeyId must not be blank when enabled");
        requireText(
                wechat.wechatPublicKeyPath,
                "payment wechat wechatPublicKeyPath must not be blank when enabled"
        );
        requireText(wechat.notifyUrl, "payment wechat notifyUrl must not be blank when enabled");
        validateNotifyUrl(wechat.notifyUrl);
        requirePositiveDuration(wechat.connectTimeout, "payment wechat connectTimeout must be positive");
        requirePositiveDuration(wechat.readTimeout, "payment wechat readTimeout must be positive");
        requirePositiveDuration(wechat.writeTimeout, "payment wechat writeTimeout must be positive");
    }

    public Manual getManual() {
        return manual;
    }

    public void setManual(Manual manual) {
        this.manual = manual == null ? new Manual() : manual;
    }

    public Wechat getWechat() {
        return wechat;
    }

    public void setWechat(Wechat wechat) {
        this.wechat = wechat == null ? new Wechat() : wechat;
    }

    @Override
    public String toString() {
        return "PaymentProperties[manual=<redacted>, wechat=<redacted>]";
    }

    private static void requireText(String value, String message) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(message);
        }
    }

    private static void requirePositiveDuration(Duration value, String message) {
        if (value == null || value.isZero() || value.isNegative() || value.toMillis() <= 0) {
            throw new IllegalArgumentException(message);
        }
    }

    private static void validateNotifyUrl(String value) {
        try {
            URI notifyUrl = new URI(value);
            if (!notifyUrl.isAbsolute()
                    || !"https".equalsIgnoreCase(notifyUrl.getScheme())
                    || notifyUrl.getHost() == null
                    || notifyUrl.getRawQuery() != null
                    || notifyUrl.getRawFragment() != null) {
                throw new IllegalArgumentException("payment wechat notifyUrl must be an absolute HTTPS URL without query parameters");
            }
        } catch (URISyntaxException exception) {
            throw new IllegalArgumentException(
                    "payment wechat notifyUrl must be an absolute HTTPS URL without query parameters"
            );
        }
    }

    public static class Manual {

        private boolean enabled;
        private String transferInstructions;

        public boolean isEnabled() {
            return enabled;
        }

        public void setEnabled(boolean enabled) {
            this.enabled = enabled;
        }

        public String getTransferInstructions() {
            return transferInstructions;
        }

        public void setTransferInstructions(String transferInstructions) {
            this.transferInstructions = transferInstructions;
        }

        @Override
        public String toString() {
            return "PaymentProperties.Manual[enabled=" + enabled + ", transferInstructions=<redacted>]";
        }
    }

    public static class Wechat {

        private boolean enabled;
        private String appId;
        private String merchantId;
        private String merchantCertificateSerialNo;
        private String merchantPrivateKeyPath;
        private String apiV3Key;
        private String wechatPublicKeyId;
        private String wechatPublicKeyPath;
        private String notifyUrl;
        private Duration connectTimeout = Duration.ofSeconds(10);
        private Duration readTimeout = Duration.ofSeconds(10);
        private Duration writeTimeout = Duration.ofSeconds(10);

        public boolean isEnabled() {
            return enabled;
        }

        public void setEnabled(boolean enabled) {
            this.enabled = enabled;
        }

        public String getAppId() {
            return appId;
        }

        public void setAppId(String appId) {
            this.appId = appId;
        }

        public String getMerchantId() {
            return merchantId;
        }

        public void setMerchantId(String merchantId) {
            this.merchantId = merchantId;
        }

        public String getMerchantCertificateSerialNo() {
            return merchantCertificateSerialNo;
        }

        public void setMerchantCertificateSerialNo(String merchantCertificateSerialNo) {
            this.merchantCertificateSerialNo = merchantCertificateSerialNo;
        }

        public String getMerchantPrivateKeyPath() {
            return merchantPrivateKeyPath;
        }

        public void setMerchantPrivateKeyPath(String merchantPrivateKeyPath) {
            this.merchantPrivateKeyPath = merchantPrivateKeyPath;
        }

        public String getApiV3Key() {
            return apiV3Key;
        }

        public void setApiV3Key(String apiV3Key) {
            this.apiV3Key = apiV3Key;
        }

        public String getWechatPublicKeyId() {
            return wechatPublicKeyId;
        }

        public void setWechatPublicKeyId(String wechatPublicKeyId) {
            this.wechatPublicKeyId = wechatPublicKeyId;
        }

        public String getWechatPublicKeyPath() {
            return wechatPublicKeyPath;
        }

        public void setWechatPublicKeyPath(String wechatPublicKeyPath) {
            this.wechatPublicKeyPath = wechatPublicKeyPath;
        }

        public String getNotifyUrl() {
            return notifyUrl;
        }

        public void setNotifyUrl(String notifyUrl) {
            this.notifyUrl = notifyUrl;
        }

        public Duration getConnectTimeout() {
            return connectTimeout;
        }

        public void setConnectTimeout(Duration connectTimeout) {
            this.connectTimeout = connectTimeout;
        }

        public Duration getReadTimeout() {
            return readTimeout;
        }

        public void setReadTimeout(Duration readTimeout) {
            this.readTimeout = readTimeout;
        }

        public Duration getWriteTimeout() {
            return writeTimeout;
        }

        public void setWriteTimeout(Duration writeTimeout) {
            this.writeTimeout = writeTimeout;
        }

        @Override
        public String toString() {
            return "PaymentProperties.Wechat[enabled=" + enabled + ", credentials=<redacted>]";
        }
    }
}
