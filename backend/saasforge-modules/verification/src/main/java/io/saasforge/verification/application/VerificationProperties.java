package io.saasforge.verification.application;

import org.springframework.boot.context.properties.ConfigurationProperties;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;

@ConfigurationProperties(prefix = "saasforge.verification")
public class VerificationProperties {

    private Grant grant = new Grant();
    private Policy policy = new Policy();
    private String codeSecret;

    public String hashGrantCode(String rawCode) {
        validateGrantSecret();
        if (rawCode == null || rawCode.isBlank()) {
            throw VerificationException.invalidGrant();
        }
        return hmac(grant.secret, rawCode.trim(), "VERIFICATION_GRANT_HASH_FAILED", "verification grant hash failed");
    }

    public String hashVerificationCode(String value) {
        validateCodeSecret();
        if (value == null || value.isBlank()) {
            throw VerificationException.codeInvalid();
        }
        return hmac(codeSecret, value.trim(), "VERIFICATION_CODE_HASH_FAILED", "verification code hash failed");
    }

    public String normalizePhone(String phoneNumber) {
        if (phoneNumber == null || phoneNumber.isBlank()) {
            throw VerificationException.phoneInvalid();
        }
        String normalized = phoneNumber.replaceAll("[\\s-]+", "").trim();
        if (normalized.matches("\\+[1-9][0-9]{7,14}")) {
            return normalized;
        }
        if (normalized.matches("1[3-9][0-9]{9}")) {
            return "+86" + normalized;
        }
        if (normalized.matches("86[1-9][0-9]{10}") && normalized.length() == 13) {
            return "+" + normalized;
        }
        if (normalized.matches("[456789][0-9]{7}")) {
            return "+852" + normalized;
        }
        if (normalized.matches("852[456789][0-9]{7}")) {
            return "+" + normalized;
        }
        throw VerificationException.phoneInvalid();
    }

    public void validateCodeSecret() {
        if (codeSecret == null || codeSecret.isBlank()) {
            throw VerificationException.codeSecretMissing();
        }
    }

    public void validateGrantSecret() {
        if (grant.secret == null || grant.secret.isBlank()) {
            throw VerificationException.grantSecretMissing();
        }
    }

    private static String hmac(String secret, String value, String errorCode, String message) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            byte[] digest = mac.doFinal(value.getBytes(StandardCharsets.UTF_8));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(digest);
        } catch (RuntimeException exception) {
            throw exception;
        } catch (Exception exception) {
            throw new VerificationException(
                    io.saasforge.error.ErrorType.INTERNAL,
                    errorCode,
                    message,
                    exception
            );
        }
    }

    public Grant getGrant() {
        return grant;
    }

    public void setGrant(Grant grant) {
        this.grant = grant == null ? new Grant() : grant;
    }

    public Policy getPolicy() {
        return policy;
    }

    public void setPolicy(Policy policy) {
        this.policy = policy == null ? new Policy() : policy;
    }

    public String getCodeSecret() {
        return codeSecret;
    }

    public void setCodeSecret(String codeSecret) {
        this.codeSecret = codeSecret;
    }

    @Override
    public String toString() {
        return "VerificationProperties[grant=<redacted>, codeSecret=<redacted>]";
    }

    public static class Grant {

        private String secret;

        public String getSecret() {
            return secret;
        }

        public void setSecret(String secret) {
            this.secret = secret;
        }
    }

    public static class Policy {

        private Duration codeTtl = Duration.ofMinutes(5);
        private int maxAttempts = 5;
        private int sendIntervalSeconds = 60;
        private int phoneDailyLimit = 5;
        private int ipHourlyLimit = 30;
        private int deviceHourlyLimit = 10;

        public Duration getCodeTtl() {
            return codeTtl == null ? Duration.ofMinutes(5) : codeTtl;
        }

        public void setCodeTtl(Duration codeTtl) {
            this.codeTtl = codeTtl;
        }

        public int getMaxAttempts() {
            return maxAttempts <= 0 ? 5 : maxAttempts;
        }

        public void setMaxAttempts(int maxAttempts) {
            this.maxAttempts = maxAttempts;
        }

        public int getSendIntervalSeconds() {
            return Math.max(sendIntervalSeconds, 0);
        }

        public void setSendIntervalSeconds(int sendIntervalSeconds) {
            this.sendIntervalSeconds = sendIntervalSeconds;
        }

        public int getPhoneDailyLimit() {
            return Math.max(phoneDailyLimit, 1);
        }

        public void setPhoneDailyLimit(int phoneDailyLimit) {
            this.phoneDailyLimit = phoneDailyLimit;
        }

        public int getIpHourlyLimit() {
            return Math.max(ipHourlyLimit, 1);
        }

        public void setIpHourlyLimit(int ipHourlyLimit) {
            this.ipHourlyLimit = ipHourlyLimit;
        }

        public int getDeviceHourlyLimit() {
            return Math.max(deviceHourlyLimit, 1);
        }

        public void setDeviceHourlyLimit(int deviceHourlyLimit) {
            this.deviceHourlyLimit = deviceHourlyLimit;
        }
    }
}
