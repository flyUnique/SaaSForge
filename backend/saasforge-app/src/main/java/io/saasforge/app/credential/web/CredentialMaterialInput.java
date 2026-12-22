package io.saasforge.app.credential.web;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;
import io.saasforge.credential.core.model.CredentialMaterial;
import java.time.Instant;

/** Write-only, explicit discriminated union. No caller-selected Java class or untyped secret JSON. */
@JsonTypeInfo(use=JsonTypeInfo.Id.NAME,property="kind")
@JsonSubTypes({
    @JsonSubTypes.Type(value=CredentialMaterialInput.Password.class,name="USERNAME_PASSWORD"),
    @JsonSubTypes.Type(value=CredentialMaterialInput.Bearer.class,name="BEARER_TOKEN"),
    @JsonSubTypes.Type(value=CredentialMaterialInput.ApiKey.class,name="API_KEY"),
    @JsonSubTypes.Type(value=CredentialMaterialInput.OAuth.class,name="OAUTH2_CLIENT"),
    @JsonSubTypes.Type(value=CredentialMaterialInput.Certificate.class,name="CLIENT_CERTIFICATE"),
    @JsonSubTypes.Type(value=CredentialMaterialInput.Signing.class,name="SIGNING_KEY"),
    @JsonSubTypes.Type(value=CredentialMaterialInput.AesGcm.class,name="AES_256_GCM_KEY"),
    @JsonSubTypes.Type(value=CredentialMaterialInput.Aws.class,name="AWS_ACCESS_KEY"),
    @JsonSubTypes.Type(value=CredentialMaterialInput.Cloud.class,name="CLOUD_ACCESS_KEY"),
    @JsonSubTypes.Type(value=CredentialMaterialInput.RocketMq.class,name="ROCKETMQ_ACL")
})
public sealed interface CredentialMaterialInput {
    CredentialMaterial material();
    record Password(String username, String password) implements CredentialMaterialInput {
        @Override public CredentialMaterial material() { return new CredentialMaterial.UsernamePassword(username,password); }
        @JsonAnySetter public void unknown(String name,Object value) { throw new IllegalArgumentException("CREDENTIAL_MATERIAL_UNKNOWN_FIELD"); }
        @Override public String toString() { return "CredentialMaterialInput[USERNAME_PASSWORD,REDACTED]"; }
    }
    record Bearer(String token, Instant expiresAt) implements CredentialMaterialInput {
        @Override public CredentialMaterial material() { return new CredentialMaterial.BearerToken(token,expiresAt); }
        @JsonAnySetter public void unknown(String name,Object value) { throw new IllegalArgumentException("CREDENTIAL_MATERIAL_UNKNOWN_FIELD"); }
        @Override public String toString() { return "CredentialMaterialInput[BEARER_TOKEN,REDACTED]"; }
    }
    record ApiKey(String key) implements CredentialMaterialInput {
        @Override public CredentialMaterial material() { return new CredentialMaterial.ApiKey(key); }
        @JsonAnySetter public void unknown(String name,Object value) { throw new IllegalArgumentException("CREDENTIAL_MATERIAL_UNKNOWN_FIELD"); }
        @Override public String toString() { return "CredentialMaterialInput[API_KEY,REDACTED]"; }
    }
    record OAuth(CredentialMaterial.ClientAuthentication authentication, String clientSecret, Signing privateKey) implements CredentialMaterialInput {
        @Override public CredentialMaterial material() { return new CredentialMaterial.OAuth2Client(authentication,clientSecret,privateKey==null?null:(CredentialMaterial.SigningKey)privateKey.material()); }
        @JsonAnySetter public void unknown(String name,Object value) { throw new IllegalArgumentException("CREDENTIAL_MATERIAL_UNKNOWN_FIELD"); }
        @Override public String toString() { return "CredentialMaterialInput[OAUTH2_CLIENT,REDACTED]"; }
    }
    record Certificate(CredentialMaterial.CertificateFormat format, String certificate, String privateKey, String password) implements CredentialMaterialInput {
        @Override public CredentialMaterial material() { return new CredentialMaterial.ClientCertificate(format,certificate,privateKey,password); }
        @JsonAnySetter public void unknown(String name,Object value) { throw new IllegalArgumentException("CREDENTIAL_MATERIAL_UNKNOWN_FIELD"); }
        @Override public String toString() { return "CredentialMaterialInput[CLIENT_CERTIFICATE,REDACTED]"; }
    }
    record Signing(CredentialMaterial.SigningAlgorithm algorithm, String key) implements CredentialMaterialInput {
        @Override public CredentialMaterial material() { return new CredentialMaterial.SigningKey(algorithm,key); }
        @JsonAnySetter public void unknown(String name,Object value) { throw new IllegalArgumentException("CREDENTIAL_MATERIAL_UNKNOWN_FIELD"); }
        @Override public String toString() { return "CredentialMaterialInput[SIGNING_KEY,REDACTED]"; }
    }
    record AesGcm(String keyBase64) implements CredentialMaterialInput {
        @Override public CredentialMaterial material() { return new CredentialMaterial.Aes256GcmKey(keyBase64); }
        @JsonAnySetter public void unknown(String name, Object value) { throw new IllegalArgumentException("CREDENTIAL_MATERIAL_UNKNOWN_FIELD"); }
        @Override public String toString() { return "CredentialMaterialInput[AES_256_GCM_KEY,REDACTED]"; }
    }
    record Aws(String accessKeyId, String secretAccessKey, String sessionToken, Instant expiresAt) implements CredentialMaterialInput {
        @Override public CredentialMaterial material() { return new CredentialMaterial.AwsAccessKey(accessKeyId,secretAccessKey,sessionToken,expiresAt); }
        @JsonAnySetter public void unknown(String name,Object value) { throw new IllegalArgumentException("CREDENTIAL_MATERIAL_UNKNOWN_FIELD"); }
        @Override public String toString() { return "CredentialMaterialInput[AWS_ACCESS_KEY,REDACTED]"; }
    }
    record Cloud(CredentialMaterial.CloudVendor vendor, String accessKeyId, String secretAccessKey,
            String sessionToken, Instant expiresAt) implements CredentialMaterialInput {
        @Override public CredentialMaterial material() {
            return new CredentialMaterial.CloudAccessKey(vendor, accessKeyId, secretAccessKey, sessionToken, expiresAt);
        }
        @JsonAnySetter public void unknown(String name, Object value) { throw new IllegalArgumentException("CREDENTIAL_MATERIAL_UNKNOWN_FIELD"); }
        @Override public String toString() { return "CredentialMaterialInput[CLOUD_ACCESS_KEY,REDACTED]"; }
    }
    record RocketMq(String accessKey, String secretKey) implements CredentialMaterialInput {
        @Override public CredentialMaterial material() { return new CredentialMaterial.RocketMqAcl(accessKey, secretKey); }
        @JsonAnySetter public void unknown(String name, Object value) { throw new IllegalArgumentException("CREDENTIAL_MATERIAL_UNKNOWN_FIELD"); }
        @Override public String toString() { return "CredentialMaterialInput[ROCKETMQ_ACL,REDACTED]"; }
    }
}
