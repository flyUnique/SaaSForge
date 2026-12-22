package io.saasforge.app.credential.web;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;
import io.saasforge.credential.core.model.CredentialMaterial;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CredentialMaterialInputTest {
    private final JsonMapper json=new JsonMapper();
    @Test void typedMaterialCannotSelectAnArbitraryJavaClassOrReturnItsSecretThroughDiagnostics() {
        var input=json.readValue("{\"kind\":\"API_KEY\",\"key\":\"synthetic-private-secret\"}",CredentialMaterialInput.class);
        assertThat(input.material()).isEqualTo(new CredentialMaterial.ApiKey("synthetic-private-secret"));
        assertThat(input.toString()).doesNotContain("synthetic-private-secret");
        assertThatThrownBy(()->json.readValue("{\"kind\":\"java.lang.Runtime\",\"key\":\"synthetic-private-secret\"}",CredentialMaterialInput.class)).isInstanceOf(RuntimeException.class);
        assertThatThrownBy(()->json.readValue("{\"kind\":\"API_KEY\",\"key\":\"synthetic\",\"password\":\"unexpected\"}",CredentialMaterialInput.class)).isInstanceOf(RuntimeException.class);
    }
    @Test void incompleteManagementBodiesAreRejectedAtTheTypedBoundary() {
        assertThatThrownBy(()->json.readValue("{\"code\":\"missing\",\"name\":\"Missing material\"}",CredentialController.Create.class)).isInstanceOf(RuntimeException.class);
        assertThatThrownBy(()->json.readValue("{\"versionNo\":\"0\"}",CredentialController.Replace.class)).isInstanceOf(RuntimeException.class);
        assertThatThrownBy(()->json.readValue("{}",CredentialController.ConfigurationInput.class)).isInstanceOf(RuntimeException.class);
        assertThatThrownBy(()->json.readValue("{}",CredentialBindingController.Bind.class)).isInstanceOf(RuntimeException.class);
    }
    @Test void privateJwtUsesAnExplicitNestedSigningTypeAndNeverEchoesThePrivateKey() {
        var input=json.readValue("{\"kind\":\"OAUTH2_CLIENT\",\"authentication\":\"PRIVATE_KEY_JWT\",\"privateKey\":{\"kind\":\"SIGNING_KEY\",\"algorithm\":\"RSA_PKCS8\",\"key\":\"synthetic-private-key\"}}",CredentialMaterialInput.class);
        var material=(CredentialMaterial.OAuth2Client)input.material();
        assertThat(material.privateKey().algorithm()).isEqualTo(CredentialMaterial.SigningAlgorithm.RSA_PKCS8);
        assertThat(input.toString()).doesNotContain("synthetic-private-key");
    }
    @Test void allSevenMaterialKindsAreExplicitAndHeaderSecretsRejectInjection() {
        var examples=java.util.List.of(
            "{\"kind\":\"USERNAME_PASSWORD\",\"username\":\"synthetic\",\"password\":\"synthetic\"}",
            "{\"kind\":\"BEARER_TOKEN\",\"token\":\"synthetic\"}",
            "{\"kind\":\"API_KEY\",\"key\":\"synthetic\"}",
            "{\"kind\":\"OAUTH2_CLIENT\",\"authentication\":\"NONE\"}",
            "{\"kind\":\"CLIENT_CERTIFICATE\",\"format\":\"PEM\",\"certificate\":\"synthetic\",\"privateKey\":\"synthetic\"}",
            "{\"kind\":\"SIGNING_KEY\",\"algorithm\":\"HMAC_SHA256\",\"key\":\"synthetic\"}",
            "{\"kind\":\"AWS_ACCESS_KEY\",\"accessKeyId\":\"synthetic\",\"secretAccessKey\":\"synthetic\"}");
        assertThat(examples.stream().map(value->json.readValue(value,CredentialMaterialInput.class).material().kind()).distinct()).hasSize(7);
        assertThatThrownBy(()->json.readValue("{\"kind\":\"API_KEY\",\"key\":\"synthetic\\r\\nInjected: yes\"}",CredentialMaterialInput.class).material()).isInstanceOf(IllegalArgumentException.class);
    }
    @Test void readsOnlyTypedNativeMaterialsAndKeepsDiagnosticsOpaque() {
        var cloud = json.readValue("""
                {"kind":"CLOUD_ACCESS_KEY","vendor":"ALIYUN","accessKeyId":"synthetic-access",
                 "secretAccessKey":"synthetic-secret","sessionToken":"synthetic-sts","expiresAt":"2027-01-01T00:00:00Z"}
                """, CredentialMaterialInput.class);
        assertThat(cloud.material().kind().name()).isEqualTo("CLOUD_ACCESS_KEY");
        assertThat(cloud.toString()).doesNotContain("synthetic-access", "synthetic-secret", "synthetic-sts");
        assertThat(cloud.material().toString()).doesNotContain("synthetic-access", "synthetic-secret", "synthetic-sts");
        var rocket = json.readValue("""
                {"kind":"ROCKETMQ_ACL","accessKey":"synthetic-access","secretKey":"synthetic-secret"}
                """, CredentialMaterialInput.class);
        assertThat(rocket.material().kind().name()).isEqualTo("ROCKETMQ_ACL");
        assertThat(rocket.toString()).doesNotContain("synthetic-access", "synthetic-secret");
        assertThatThrownBy(() -> json.readValue("""
                {"kind":"CLOUD_ACCESS_KEY","vendor":"AWS","accessKeyId":"synthetic","secretAccessKey":"synthetic"}
                """, CredentialMaterialInput.class)).isInstanceOf(RuntimeException.class);
        assertThatThrownBy(() -> json.readValue("""
                {"kind":"CLOUD_ACCESS_KEY","vendor":"ALIYUN","accessKeyId":"synthetic","secretAccessKey":"synthetic",
                 "sessionToken":"synthetic-sts"}
                """, CredentialMaterialInput.class).material()).isInstanceOf(IllegalArgumentException.class);
    }
}
