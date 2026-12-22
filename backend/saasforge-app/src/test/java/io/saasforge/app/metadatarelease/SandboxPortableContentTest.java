package io.saasforge.app.metadatarelease;

import io.saasforge.app.metadatarelease.adapter.SandboxPortableContent;
import io.saasforge.sandbox.application.config.SandboxConfigurationInstallationService;
import io.saasforge.metadata.MetadataScope;
import java.util.Map;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SandboxPortableContentTest {
    @Test void templateAndProfilePreserveEveryNativeFieldWithoutEnvironmentReferences() {
        var template = new SandboxConfigurationInstallationService.Template("generic", 3,
                "{\"runtimeContract\":\"runtime.v1\",\"runtimeFamily\":\"PYTHON\"}", true);
        var profile = new SandboxConfigurationInstallationService.Profile("restricted", 7, 1234, false, true, false);
        for (var content : java.util.List.of(template, profile)) {
            var portable = SandboxPortableContent.from(content);
            assertThat(portable.toDefinition(Map.of())).isEqualTo(content);
            assertThat(SandboxPortableContent.decode(SandboxPortableContent.encode(portable))).isEqualTo(portable);
        }
    }
    @Test void routeExportsOnlyLogicalBindingsAndCompleteEnabledIdentity() {
        var route = new SandboxConfigurationInstallationService.ProviderRoute("python_route", 5, MetadataScope.APP,
                "source_template", 3, "source_provider", "source_protocol",
                "{\"controlBaseUri\":\"https://source.invalid\",\"apiKeyReference\":\"source-secret\",\"templateId\":\"source-deployment\"}", true);
        var portable = SandboxPortableContent.from(route);
        var encoded = SandboxPortableContent.encode(portable);
        assertThat(encoded).doesNotContain("source-secret", "source-deployment", "source.invalid", "source_provider");
        assertThat(portable.bindingSlots()).containsKeys("sandbox.route.configuration");
        assertThatThrownBy(() -> portable.toDefinition(Map.of())).isInstanceOf(IllegalArgumentException.class);
        assertThat(SandboxPortableContent.decode(encoded)).isEqualTo(portable);
    }
    @Test void currentPayloadRequiresAllFieldsAndRejectsHistoricalExtras() {
        assertThatThrownBy(() -> SandboxPortableContent.decode("{\"type\":\"SANDBOX_PROFILE\",\"code\":\"profile\",\"version\":1}"))
                .isInstanceOf(RuntimeException.class);
    }
}
