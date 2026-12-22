package io.saasforge.credential.core.model;

/** Stable protocol mechanisms; concrete consumer types are registered by the application. */
public enum CredentialAuthenticationScheme {
    USERNAME_PASSWORD(CredentialKind.USERNAME_PASSWORD),
    BASIC(CredentialKind.USERNAME_PASSWORD),
    BEARER(CredentialKind.BEARER_TOKEN),
    API_KEY(CredentialKind.API_KEY),
    OAUTH2_CLIENT_CREDENTIALS(CredentialKind.OAUTH2_CLIENT),
    OAUTH2_AUTHORIZATION_CODE(CredentialKind.OAUTH2_CLIENT),
    HTTP_MESSAGE_SIGNATURE(CredentialKind.SIGNING_KEY),
    NATIVE_HMAC_SHA256(CredentialKind.SIGNING_KEY),
    NATIVE_RSA_SHA256(CredentialKind.SIGNING_KEY),
    NATIVE_AES_256_GCM(CredentialKind.AES_256_GCM_KEY),
    AWS_SIGV4(CredentialKind.AWS_ACCESS_KEY),
    ALIYUN_ACCESS_KEY(CredentialMaterial.CloudVendor.ALIYUN),
    TENCENT_ACCESS_KEY(CredentialMaterial.CloudVendor.TENCENT),
    VOLCENGINE_ACCESS_KEY(CredentialMaterial.CloudVendor.VOLCENGINE),
    HUAWEI_ACCESS_KEY(CredentialMaterial.CloudVendor.HUAWEI),
    ROCKETMQ_ACL(CredentialKind.ROCKETMQ_ACL),
    TLS_CLIENT_CERTIFICATE(CredentialKind.CLIENT_CERTIFICATE);

    private final CredentialKind kind;
    private final CredentialMaterial.CloudVendor cloudVendor;

    CredentialAuthenticationScheme(CredentialKind kind) {
        this.kind = kind;
        this.cloudVendor = null;
    }

    CredentialAuthenticationScheme(CredentialMaterial.CloudVendor cloudVendor) {
        this.kind = CredentialKind.CLOUD_ACCESS_KEY;
        this.cloudVendor = cloudVendor;
    }

    public CredentialKind kind() { return kind; }

    public boolean acceptsCloudVendor(CredentialMaterial.CloudVendor vendor) { return cloudVendor == vendor; }

    public CredentialTarget.Kind nativeTargetKind() {
        if (cloudVendor != null || this == NATIVE_RSA_SHA256 || this == NATIVE_AES_256_GCM) {
            return CredentialTarget.Kind.NATIVE_PROVIDER;
        }
        return this == ROCKETMQ_ACL ? CredentialTarget.Kind.BROKER : null;
    }

    public boolean acceptsSigningAlgorithm(CredentialMaterial.SigningAlgorithm algorithm) {
        return switch (this) {
            case HTTP_MESSAGE_SIGNATURE -> algorithm == CredentialMaterial.SigningAlgorithm.HMAC_SHA256;
            case NATIVE_HMAC_SHA256 -> algorithm == CredentialMaterial.SigningAlgorithm.NATIVE_HMAC_SHA256;
            case NATIVE_RSA_SHA256 -> algorithm == CredentialMaterial.SigningAlgorithm.RSA_PKCS8;
            default -> true;
        };
    }
}
