package io.saasforge.externalautomation.adapter.crypto;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.externalautomation.port.ExternalAutomationCredentialLease;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ExternalAutomationLeaseV3Test {
    private static final String KEY = Base64.getEncoder().encodeToString(new byte[32]);
    private static final String NONCE = "synthetic-nonce-for-java-python-interop";
    private static final String AAD = "{\"accountBindingGeneration\":\"1\",\"accountId\":\"301\",\"credentialId\":\"41\",\"expiresAtEpochSecond\":2000000000,\"jobId\":\"401\",\"materialVersion\":\"1\",\"nonce\":\"" + NONCE
            + "\",\"sourceAppId\":\"9007199254740993\",\"tenantId\":\"9007199254740995\",\"version\":3}";

    @Test
    void authenticatesExactVersionThreeMetadataAndEmitsRealInteropFixtureWhenRequested() throws Exception {
        var json = new tools.jackson.databind.json.JsonMapper();
        var lease = new ExternalAutomationCredentialLease(9007199254740993L, 9007199254740995L, "401", "301", io.saasforge.externalautomation.testsupport.TestManagedCredentials.identity(1), "{\"password\":\"synthetic-secret\"}", "synthetic-checkpoint", "123456", 2000000000L, NONCE);
        String encoded = new AesGcmExternalAutomationCredentialLeaseCodec(KEY).encode(lease);
        var transport = json.readTree(encoded);
        assertThat(transport.get("version").intValue()).isEqualTo(3);
        assertThat(transport.get("sourceAppId").textValue()).isEqualTo("9007199254740993");
        assertThat(transport.get("tenantId").textValue()).isEqualTo("9007199254740995");
        assertThat(transport.get("accountId").isTextual()).isTrue();
        assertThat(transport.get("jobId").isTextual()).isTrue();
        String[] ciphertext = transport.get("secretCiphertext").textValue().split("\\.");
        var cipher = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(javax.crypto.Cipher.DECRYPT_MODE,
                new javax.crypto.spec.SecretKeySpec(Base64.getDecoder().decode(KEY), "AES"),
                new javax.crypto.spec.GCMParameterSpec(128, Base64.getUrlDecoder().decode(ciphertext[0])));
        cipher.updateAAD(AAD.getBytes(StandardCharsets.UTF_8));
        String plaintext = new String(cipher.doFinal(Base64.getUrlDecoder().decode(ciphertext[1])), StandardCharsets.UTF_8);
        assertThat(json.readTree(plaintext).get("credentialJson").textValue()).isEqualTo(lease.credentialJson());
        assertThat(encoded).doesNotContain("synthetic-secret", "synthetic-checkpoint", "123456");
        String output = System.getProperty("saasforge.test.leaseOutput");
        if (output != null) {
            Files.writeString(Path.of(output), json.writeValueAsString(java.util.Map.ofEntries(java.util.Map.entry("key", KEY), java.util.Map.entry("lease", encoded), java.util.Map.entry("sourceAppId", "9007199254740993"), java.util.Map.entry("tenantId", "9007199254740995"), java.util.Map.entry("jobId", "401"), java.util.Map.entry("accountId", "301"), java.util.Map.entry("credentialId", "41"), java.util.Map.entry("materialVersion", "1"), java.util.Map.entry("accountBindingGeneration", "1"), java.util.Map.entry("nonce", NONCE), java.util.Map.entry("nowEpoch", 1900000000))));
        }
    }

    @Test
    void rejectsNonCanonicalInternalReferencesBeforeEncoding() {
        assertThatThrownBy(() -> new AesGcmExternalAutomationCredentialLeaseCodec(KEY).encode(
                new ExternalAutomationCredentialLease(9007199254740993L, 9007199254740995L, "0401", "301", io.saasforge.externalautomation.testsupport.TestManagedCredentials.identity(1), "{}", null, null, 2000000000L, NONCE)))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
