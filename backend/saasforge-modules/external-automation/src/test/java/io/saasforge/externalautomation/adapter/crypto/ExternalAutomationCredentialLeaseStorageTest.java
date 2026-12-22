package io.saasforge.externalautomation.adapter.crypto;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.externalautomation.port.ExternalAutomationCredentialLease;
import org.junit.jupiter.api.Test;

import java.util.Base64;

import static org.assertj.core.api.Assertions.assertThat;

class ExternalAutomationCredentialLeaseStorageTest {
    @Test
    void carriesOrdinaryLeaseMetadataAsJsonAndEncryptsOnlySecretFields() throws Exception {
        var json = new tools.jackson.databind.json.JsonMapper();
        var lease = new ExternalAutomationCredentialLease(1L, 1L, "1001", "2001", io.saasforge.externalautomation.testsupport.TestManagedCredentials.identity(3), "{\"password\":\"secret-marker\"}", "auth-checkpoint", "123456", 1790803200L, "12345678-1234-1234-1234-123456789012");
        var cipher = new AesGcmExternalAutomationCredentialLeaseCodec(Base64.getEncoder().encodeToString(new byte[32]));
        String wire = cipher.encode(lease);
        assertThat(wire).startsWith("{");
        var value = json.readTree(wire);
        assertThat(value.path("jobId").asText()).isEqualTo("1001");
        assertThat(value.path("accountId").asText()).isEqualTo("2001");
        assertThat(value.path("expiresAtEpochSecond").asLong()).isEqualTo(1790803200L);
        assertThat(wire).doesNotContain("secret-marker", "auth-checkpoint", "123456\"");
    }
}
