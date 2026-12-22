package io.saasforge.credential.core.model;

public enum CredentialKind {
    USERNAME_PASSWORD,
    BEARER_TOKEN,
    API_KEY,
    OAUTH2_CLIENT,
    CLIENT_CERTIFICATE,
    SIGNING_KEY,
    AES_256_GCM_KEY,
    AWS_ACCESS_KEY,
    CLOUD_ACCESS_KEY,
    ROCKETMQ_ACL
}
