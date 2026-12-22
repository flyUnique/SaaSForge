package io.saasforge.credential.core;

import io.saasforge.credential.adapter.crypto.CredentialMaterialCodec;
import io.saasforge.credential.adapter.crypto.CredentialTlsIdentityFactory;
import io.saasforge.credential.adapter.crypto.TypedCredentialMaterialValidator;
import io.saasforge.credential.core.model.CredentialAuthenticationScheme;
import io.saasforge.credential.core.model.CredentialKind;
import io.saasforge.credential.core.model.CredentialMaterial;
import io.saasforge.credential.core.model.CredentialTarget;
import io.saasforge.credential.core.model.CredentialScope;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.util.Base64;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CredentialMaterialTest {

    @Test
    void preservesPasswordWhitespaceWhileRejectingMissingMaterial() {
        var value = new CredentialMaterial.UsernamePassword("reader", "  sentinel-password  ");
        assertThat(value.password()).isEqualTo("  sentinel-password  ");
        assertThatThrownBy(() -> new CredentialMaterial.UsernamePassword("", "secret"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new CredentialMaterial.ApiKey(" "))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsHeaderInjectionAndUnboundedSecrets() {
        assertThatThrownBy(() -> new CredentialMaterial.BearerToken("token\r\nx-secret: yes", null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new CredentialMaterial.ApiKey("a".repeat(131073)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void neverIncludesSecretsInMaterialSummaries() {
        assertThat(new CredentialMaterial.UsernamePassword("user", "sentinel-password").toString())
                .doesNotContain("sentinel-password", "user");
        assertThat(new CredentialMaterial.BearerToken("sentinel-token", null).toString())
                .doesNotContain("sentinel-token");
        assertThat(new CredentialMaterial.ApiKey("sentinel-key").toString()).doesNotContain("sentinel-key");
    }

    @Test
    void rejectsMissingScopeRatherThanInventingAnApplication() {
        assertThatThrownBy(() -> new CredentialScope(null, 2L)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new CredentialScope(1L, 0L)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void requiresTheEntireAccessKeyPairAndExplicitClientAuthentication() {
        assertThatThrownBy(() -> new CredentialMaterial.AwsAccessKey("access", "", null, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new CredentialMaterial.OAuth2Client(
                CredentialMaterial.ClientAuthentication.CLIENT_SECRET_BASIC, null, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(new CredentialMaterial.OAuth2Client(
                CredentialMaterial.ClientAuthentication.NONE, null, null).toString()).contains("REDACTED");
    }
    @Test
    void acceptsOnlyAnExactAes256KeyAndKeepsItSeparateFromSigning() {
        var json = new JsonMapper();
        var codec = new CredentialMaterialCodec(json);
        var validator = new TypedCredentialMaterialValidator(new CredentialTlsIdentityFactory(Clock.systemUTC()));
        var key = Base64.getEncoder().encodeToString(new byte[32]);
        var material = new CredentialMaterial.Aes256GcmKey(key);
        assertThat(codec.decode(CredentialKind.AES_256_GCM_KEY, codec.encode(material))).isEqualTo(material);
        assertThat(material.toString()).doesNotContain(key);
        assertThat(json.writeValueAsString(validator.validate(material))).doesNotContain(key);
        assertThatThrownBy(() -> codec.decode(CredentialKind.SIGNING_KEY, codec.encode(material)))
                .hasMessage("CREDENTIAL_MATERIAL_INVALID");
        assertThatThrownBy(() -> new CredentialMaterial.Aes256GcmKey("invalid+key"))
                .hasMessage("CREDENTIAL_AES_KEY_INVALID");
        assertThatThrownBy(() -> new CredentialMaterial.Aes256GcmKey(Base64.getEncoder().encodeToString(new byte[31])))
                .hasMessage("CREDENTIAL_AES_KEY_INVALID");
        assertThatThrownBy(() -> new CredentialMaterial.Aes256GcmKey(Base64.getEncoder().encodeToString(new byte[33])))
                .hasMessage("CREDENTIAL_AES_KEY_INVALID");
        assertThat(CredentialAuthenticationScheme.NATIVE_AES_256_GCM.kind()).isEqualTo(CredentialKind.AES_256_GCM_KEY);
        assertThat(CredentialAuthenticationScheme.NATIVE_AES_256_GCM.nativeTargetKind())
                .isEqualTo(CredentialTarget.Kind.NATIVE_PROVIDER);
        assertThat(CredentialAuthenticationScheme.NATIVE_RSA_SHA256.acceptsSigningAlgorithm(
                CredentialMaterial.SigningAlgorithm.RSA_PKCS8)).isTrue();
        assertThat(CredentialAuthenticationScheme.NATIVE_RSA_SHA256.acceptsSigningAlgorithm(
                CredentialMaterial.SigningAlgorithm.NATIVE_HMAC_SHA256)).isFalse();
    }

    @Test
    void nativeCodecsRoundTripOnlyTheExactKindAndExposeOnlyValidatedFacts() {
        var json = new JsonMapper();
        var codec = new CredentialMaterialCodec(json);
        var validator = new TypedCredentialMaterialValidator(new CredentialTlsIdentityFactory(Clock.systemUTC()));
        var cloud = CredentialKind.CLOUD_ACCESS_KEY;
        var rocket = CredentialKind.ROCKETMQ_ACL;
        byte[] encoded = """
                {"vendor":"HUAWEI","accessKeyId":"synthetic-access","secretAccessKey":"synthetic-secret",
                 "sessionToken":"synthetic-token","expiresAt":"2027-01-01T00:00:00Z"}
                """.getBytes(StandardCharsets.UTF_8);
        var material = codec.decode(cloud, encoded);
        assertThat(codec.decode(cloud, codec.encode(material))).isEqualTo(material);
        assertThatThrownBy(() -> codec.decode(rocket, encoded)).hasMessage("CREDENTIAL_MATERIAL_INVALID");
        assertThatThrownBy(() -> codec.decode(CredentialKind.AWS_ACCESS_KEY, encoded)).hasMessage("CREDENTIAL_MATERIAL_INVALID");
        var facts = validator.validate(material);
        assertThat(facts.expiresAt()).isEqualTo(Instant.parse("2027-01-01T00:00:00Z"));
        assertThat(json.writeValueAsString(facts)).contains("HUAWEI")
                .doesNotContain("synthetic-access", "synthetic-secret", "synthetic-token");
        assertThatThrownBy(() -> codec.decode(cloud, """
                {"vendor":"ALIYUN","accessKeyId":"synthetic","secretAccessKey":"synthetic",
                 "expiresAt":"2027-01-01T00:00:00Z"}
                """.getBytes(StandardCharsets.UTF_8))).hasMessage("CREDENTIAL_MATERIAL_INVALID");
        var aws = new CredentialMaterial.AwsAccessKey("access", "secret", "legacy-token", null);
        assertThat(codec.decode(aws.kind(), codec.encode(aws))).isEqualTo(aws);
        assertThatThrownBy(() -> codec.decode(cloud, codec.encode(aws))).hasMessage("CREDENTIAL_MATERIAL_INVALID");
    }

    @ParameterizedTest
    @ValueSource(strings = {"/v1//resource", "/v1/./resource", "/v1/sub/../resource", "/v1/%72esource", "/v1/resource/"})
    void nativeProviderIdentityRetainsTheRawRequestPath(String rawPath) {
        var scheme = CredentialAuthenticationScheme.ALIYUN_ACCESS_KEY;
        var registered = CredentialTarget.nativeProvider(scheme, "SERVICE_A", "v1",
                List.of(URI.create("https://native.example/v1/resource")));
        var requested = CredentialTarget.nativeProvider(scheme, "SERVICE_A", "v1",
                List.of(URI.create("https://native.example" + rawPath)));
        assertThat(requested.identity()).as("raw request path %s", rawPath).isNotEqualTo(registered.identity());
    }

    @Test
    void nativeProviderIdentitiesSeparateVendorsProtocolsAndEndpointSets() {
        var aliyun = CredentialAuthenticationScheme.ALIYUN_ACCESS_KEY;
        var tencent = CredentialAuthenticationScheme.TENCENT_ACCESS_KEY;
        var endpoint = URI.create("https://Native.example/resource");
        var target = CredentialTarget.nativeProvider(aliyun, "SERVICE_A", "v1", List.of(endpoint));
        assertThat(target).isEqualTo(CredentialTarget.nativeProvider(aliyun, "SERVICE_A", "v1",
                List.of(URI.create("https://native.example:443/resource"))));
        assertThat(CredentialTarget.nativeProvider(aliyun, "SERVICE_A", "v1", List.of(URI.create("https://Native.example"))))
                .isEqualTo(CredentialTarget.nativeProvider(aliyun, "SERVICE_A", "v1",
                        List.of(URI.create("https://native.example:443/"))));
        assertThat(target).isNotEqualTo(CredentialTarget.nativeProvider(tencent, "SERVICE_A", "v1", List.of(endpoint)));
        assertThat(target).isNotEqualTo(CredentialTarget.nativeProvider(aliyun, "SERVICE_B", "v1", List.of(endpoint)));
        assertThat(target).isNotEqualTo(CredentialTarget.nativeProvider(aliyun, "SERVICE_A", "v2", List.of(endpoint)));
        assertThat(target.toString()).doesNotContain("native.example", "/resource");
        assertThatThrownBy(() -> CredentialTarget.nativeProvider(aliyun, "SERVICE_A", "v1",
                List.of(URI.create("https://native.example/resource?token=synthetic"))))
                .hasMessage("CREDENTIAL_NATIVE_TARGET_INVALID");
    }
}
