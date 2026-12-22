package io.saasforge.externalautomation.application;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.externalautomation.core.ExternalAuthMode;
import io.saasforge.externalautomation.core.ExternalSiteAccountStatus;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class ExternalSiteAccountViewTest {

    @Test
    void accountSummaryExposesTypedOwnership() {
        ExternalSiteAccountView view = new ExternalSiteAccountView(2001L, new io.saasforge.externalautomation.core.ExternalAccountOwner("CUSTOMER", 5001L), "mock", "Account", "a***", ExternalAuthMode.PASSWORD, Map.of(), ExternalSiteAccountStatus.ACTIVE, io.saasforge.externalautomation.testsupport.TestManagedCredentials.A, 301L, 1, io.saasforge.externalautomation.testsupport.TestManagedCredentials.identity(), null, false, 1L, null, null);

        JsonNode json = new tools.jackson.databind.json.JsonMapper().valueToTree(view);

        assertThat(json.get("accountId").longValue()).isEqualTo(2001L);
        assertThat(json.get("owner").get("ownerId").longValue()).isEqualTo(5001L);
        assertThat(json.get("owner").get("ownerType").textValue()).isEqualTo("CUSTOMER");
        assertThat(json.has("customerId")).isFalse();
        assertThat(json.has("credentialCiphertext")).isFalse();
    }
}
