package io.saasforge.externalautomation.adapter.managedfunction;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class ExternalSiteOperationDefinitionProviderTest {
    @Test
    void managedInputUsesTheDeclaredSiteCodeWireField() {
        var definition = new ExternalSiteOperationDefinitionProvider().definitions().getFirst();
        assertThat(definition.inputValidator().test(Map.of("site_code", "test-site"))).isTrue();
        assertThat(definition.inputValidator().test(Map.of("siteCode", "test-site"))).isFalse();
    }
}
