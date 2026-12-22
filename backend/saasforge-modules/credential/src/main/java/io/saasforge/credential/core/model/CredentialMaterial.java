package io.saasforge.credential.core.model;

import com.fasterxml.jackson.annotation.JsonCreator;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Arrays;
import java.util.Base64;
import java.util.Objects;

public sealed interface CredentialMaterial permits CredentialMaterial.UsernamePassword,
        CredentialMaterial.BearerToken, CredentialMaterial.ApiKey, CredentialMaterial.OAuth2Client,
        CredentialMaterial.ClientCertificate, CredentialMaterial.SigningKey, CredentialMaterial.AwsAccessKey,
        CredentialMaterial.CloudAccessKey, CredentialMaterial.RocketMqAcl, CredentialMaterial.Aes256GcmKey {

    CredentialKind kind();

    default Instant expiresAt() {
        return null;
    }

    record UsernamePassword(String username, String password) implements CredentialMaterial {
        public UsernamePassword {
            CredentialValues.text(username, 1024);
            CredentialValues.text(password, CredentialValues.MAX_MATERIAL_BYTES);
        }

        @Override public CredentialKind kind() { return CredentialKind.USERNAME_PASSWORD; }
        @Override public String toString() { return "CredentialMaterial[USERNAME_PASSWORD,REDACTED]"; }
    }

    record BearerToken(String token, Instant expiresAt) implements CredentialMaterial {
        public BearerToken { CredentialValues.headerSecret(token); }
        @Override public CredentialKind kind() { return CredentialKind.BEARER_TOKEN; }
        @Override public String toString() { return "CredentialMaterial[BEARER_TOKEN,REDACTED]"; }
    }

    record ApiKey(String key) implements CredentialMaterial {
        public ApiKey { CredentialValues.headerSecret(key); }
        @Override public CredentialKind kind() { return CredentialKind.API_KEY; }
        @Override public String toString() { return "CredentialMaterial[API_KEY,REDACTED]"; }
    }

    enum ClientAuthentication {
        NONE, CLIENT_SECRET_BASIC, CLIENT_SECRET_POST, PRIVATE_KEY_JWT
    }

    record OAuth2Client(ClientAuthentication authentication, String clientSecret, SigningKey privateKey)
            implements CredentialMaterial {
        public OAuth2Client {
            Objects.requireNonNull(authentication, "authentication");
            switch (authentication) {
                case CLIENT_SECRET_BASIC, CLIENT_SECRET_POST -> {
                    CredentialValues.text(clientSecret, CredentialValues.MAX_MATERIAL_BYTES);
                    if (privateKey != null) throw new IllegalArgumentException("CREDENTIAL_CLIENT_MATERIAL_INVALID");
                }
                case PRIVATE_KEY_JWT -> {
                    if (clientSecret != null || privateKey == null || !privateKey.algorithm().privateKey()) {
                        throw new IllegalArgumentException("CREDENTIAL_CLIENT_MATERIAL_INVALID");
                    }
                }
                case NONE -> {
                    if (clientSecret != null || privateKey != null) {
                        throw new IllegalArgumentException("CREDENTIAL_CLIENT_MATERIAL_INVALID");
                    }
                }
            }
        }
        @Override public CredentialKind kind() { return CredentialKind.OAUTH2_CLIENT; }
        @Override public String toString() { return "CredentialMaterial[OAUTH2_CLIENT,REDACTED]"; }
    }

    enum CertificateFormat { PEM, PKCS12 }

    record ClientCertificate(CertificateFormat format, String certificate, String privateKey, String password)
            implements CredentialMaterial {
        public ClientCertificate {
            Objects.requireNonNull(format, "format");
            CredentialValues.text(certificate, CredentialValues.MAX_MATERIAL_BYTES);
            if (format == CertificateFormat.PEM) {
                CredentialValues.text(privateKey, CredentialValues.MAX_MATERIAL_BYTES);
            } else if (privateKey != null) {
                throw new IllegalArgumentException("CREDENTIAL_CERTIFICATE_MATERIAL_INVALID");
            }
            if (password != null && password.length() > 4096) {
                throw new IllegalArgumentException("CREDENTIAL_CERTIFICATE_MATERIAL_INVALID");
            }
        }
        @Override public CredentialKind kind() { return CredentialKind.CLIENT_CERTIFICATE; }
        @Override public String toString() { return "CredentialMaterial[CLIENT_CERTIFICATE,REDACTED]"; }
    }

    enum SigningAlgorithm {
        HMAC_SHA256, NATIVE_HMAC_SHA256, RSA_PKCS8, EC_PKCS8;

        public boolean privateKey() {
            return this == RSA_PKCS8 || this == EC_PKCS8;
        }
    }

    record SigningKey(SigningAlgorithm algorithm, String key) implements CredentialMaterial {
        public SigningKey {
            Objects.requireNonNull(algorithm, "algorithm");
            CredentialValues.text(key, CredentialValues.MAX_MATERIAL_BYTES);
        }
        @Override public CredentialKind kind() { return CredentialKind.SIGNING_KEY; }
        @Override public String toString() { return "CredentialMaterial[SIGNING_KEY,REDACTED]"; }
    }

    record Aes256GcmKey(String keyBase64) implements CredentialMaterial {
        public Aes256GcmKey {
            if (keyBase64 == null || keyBase64.length() != 44) {
                throw new IllegalArgumentException("CREDENTIAL_AES_KEY_INVALID");
            }
            byte[] key;
            try {
                key = Base64.getDecoder().decode(keyBase64);
            } catch (IllegalArgumentException invalid) {
                throw new IllegalArgumentException("CREDENTIAL_AES_KEY_INVALID");
            }
            try {
                if (key.length != 32) throw new IllegalArgumentException("CREDENTIAL_AES_KEY_INVALID");
            } finally {
                Arrays.fill(key, (byte) 0);
            }
        }

        @Override public CredentialKind kind() { return CredentialKind.AES_256_GCM_KEY; }
        @Override public String toString() { return "CredentialMaterial[AES_256_GCM_KEY,REDACTED]"; }
    }

    record AwsAccessKey(String accessKeyId, String secretAccessKey, String sessionToken, Instant expiresAt)
            implements CredentialMaterial {
        public AwsAccessKey {
            CredentialValues.headerSecret(accessKeyId);
            CredentialValues.headerSecret(secretAccessKey);
            if (sessionToken != null) CredentialValues.headerSecret(sessionToken);
        }
        @Override public CredentialKind kind() { return CredentialKind.AWS_ACCESS_KEY; }
        @Override public String toString() { return "CredentialMaterial[AWS_ACCESS_KEY,REDACTED]"; }
    }

    enum CloudVendor {
        ALIYUN, TENCENT, VOLCENGINE, HUAWEI;

        @JsonCreator(mode = JsonCreator.Mode.DELEGATING)
        public static CloudVendor parse(String value) {
            return switch (value) {
                case "ALIYUN" -> ALIYUN;
                case "TENCENT" -> TENCENT;
                case "VOLCENGINE" -> VOLCENGINE;
                case "HUAWEI" -> HUAWEI;
                default -> throw new IllegalArgumentException("CREDENTIAL_CLOUD_VENDOR_INVALID");
            };
        }
    }

    record CloudAccessKey(CloudVendor vendor, String accessKeyId, String secretAccessKey, String sessionToken,
            Instant expiresAt) implements CredentialMaterial {
        public CloudAccessKey {
            if (vendor == null || (sessionToken == null) != (expiresAt == null)) {
                throw new IllegalArgumentException("CREDENTIAL_CLOUD_MATERIAL_INVALID");
            }
            CredentialValues.headerSecret(accessKeyId);
            CredentialValues.headerSecret(secretAccessKey);
            if (sessionToken != null) {
                CredentialValues.headerSecret(sessionToken);
                expiresAt = expiresAt.truncatedTo(ChronoUnit.MICROS);
            }
        }
        @Override public CredentialKind kind() { return CredentialKind.CLOUD_ACCESS_KEY; }
        @Override public String toString() { return "CredentialMaterial[CLOUD_ACCESS_KEY,REDACTED]"; }
    }

    record RocketMqAcl(String accessKey, String secretKey) implements CredentialMaterial {
        public RocketMqAcl {
            CredentialValues.headerSecret(accessKey);
            CredentialValues.headerSecret(secretKey);
        }
        @Override public CredentialKind kind() { return CredentialKind.ROCKETMQ_ACL; }
        @Override public String toString() { return "CredentialMaterial[ROCKETMQ_ACL,REDACTED]"; }
    }
}
