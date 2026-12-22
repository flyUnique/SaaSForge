package io.saasforge.externalautomation.adapter.persistence.mybatis;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.externalautomation.core.ExternalAuthMode;
import io.saasforge.externalautomation.core.ExternalAuthChallenge;
import io.saasforge.externalautomation.core.ExternalAuthChallengeType;
import io.saasforge.externalautomation.core.ExternalSiteAccount;
import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

class ExternalAutomationEntityConverterTest {

    @Test
    void roundTripsCredentialCiphertextWithoutMappingItToAViewModel() {
        ExternalAutomationEntityConverter converter = new ExternalAutomationEntityConverter(new tools.jackson.databind.json.JsonMapper());
        ExternalSiteAccount account = ExternalSiteAccount.create(1L, 1L, 2001L, new io.saasforge.externalautomation.core.ExternalAccountOwner("CUSTOMER", 5001L), "mock", "主账号", "a***", "fingerprint", ExternalAuthMode.PASSWORD, "{}", new io.saasforge.security.SecurityActor(io.saasforge.security.PrincipalType.SYS_USER, 1001L, "Account Manager", "INTERNAL"), null, Instant.parse("2026-07-12T00:00:00Z")).associate(io.saasforge.externalautomation.testsupport.TestManagedCredentials.association(null), new io.saasforge.security.SecurityActor(io.saasforge.security.PrincipalType.SYS_USER, 1001L, "Account Manager", "INTERNAL"), null, Instant.parse("2026-07-12T00:00:00Z"));

        ExternalSiteAccount restored = converter.toDomain(converter.toEntity(account));

        assertThat(restored).isEqualTo(account);
        assertThat(converter.toEntity(account).getCredentialId()).isEqualTo(io.saasforge.externalautomation.testsupport.TestManagedCredentials.A);
    }

    @Test
    void roundTripsEncryptedChallengeStateForTenantScopedPersistence() {
        ExternalAutomationEntityConverter converter = new ExternalAutomationEntityConverter(new tools.jackson.databind.json.JsonMapper());
        Instant now = Instant.parse("2026-07-12T00:00:00Z");
        ExternalAuthChallenge challenge = ExternalAuthChallenge.create(1L, 1L, 7001L, new io.saasforge.externalautomation.core.ExternalAccountOwner("CUSTOMER", 5001L), 2001L, 9001L, io.saasforge.externalautomation.testsupport.TestManagedCredentials.identity(), ExternalAuthChallengeType.SMS, "checkpoint-ciphertext", "v1", now.plusSeconds(300), now).answer("response-ciphertext", "v1", new io.saasforge.security.SecurityActor(io.saasforge.security.PrincipalType.CUSTOMER, 5001L, "Owner", null), now.plusSeconds(1));

        ExternalAuthChallenge restored = converter.toDomain(converter.toEntity(challenge));

        assertThat(restored).isEqualTo(challenge);
        assertThat(converter.toEntity(challenge).getCheckpointCiphertext()).isEqualTo("checkpoint-ciphertext");
        assertThat(converter.toEntity(challenge).getResponseCiphertext()).isEqualTo("response-ciphertext");
    }
}
