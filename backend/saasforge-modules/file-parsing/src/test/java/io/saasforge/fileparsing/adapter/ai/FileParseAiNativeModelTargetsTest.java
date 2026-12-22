package io.saasforge.fileparsing.adapter.ai;

import io.saasforge.ai.adapter.provider.openaicompatible.OpenAiCompatibleModelProvider;
import io.saasforge.ai.core.AiInputModality;
import io.saasforge.ai.core.AiManagedModelProfile;
import io.saasforge.ai.core.AiModelProfileSettings;
import io.saasforge.ai.port.AiModelProfileCapabilityResolver;
import io.saasforge.ai.port.AiModelProfileCatalogRepository;
import io.saasforge.ai.port.AiProviderCapability;
import io.saasforge.ai.port.AiResolvedModelProfile;
import io.saasforge.metadata.MetadataScope;
import java.net.URI;
import java.net.http.HttpClient;
import java.time.Instant;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class FileParseAiNativeModelTargetsTest {
    private final AiModelProfileCatalogRepository catalog = mock(AiModelProfileCatalogRepository.class);
    private final AiModelProfileCapabilityResolver capabilities = mock(AiModelProfileCapabilityResolver.class);
    private final OpenAiCompatibleModelProvider provider = OpenAiCompatibleModelProvider.forLocalFunction(OpenAiCompatibleModelProvider.PROTOCOL_CODE, HttpClient.newHttpClient(), new JsonMapper(),
            URI.create("https://synthetic.test/v1"), "synthetic-native-key");
    @Test void bothAppsUseTheirActualCatalogVersionAndRealProviderImplementation() {
        var targets = new FileParseAiNativeModelTargets(catalog, capabilities);
        var one = row(21L, 101L, 0L, true, "model-a"); var two = row(22L, 102L, 0L, true, "model-b");
        bind(one); bind(two);
        var first = targets.resolve(21L, "vision", "0"); var second = targets.resolve(22L, "vision", "0");
        assertThat(first.resolved().profile().modelName()).isEqualTo("model-a");
        assertThat(second.resolved().profile().modelName()).isEqualTo("model-b");
        assertThat(first.providerBindingDigest()).matches("[a-f0-9]{64}").isNotEqualTo(second.providerBindingDigest());
        assertThat(targets.resolve(21L, "vision", "0").providerBindingDigest()).isEqualTo(first.providerBindingDigest());
        verify(catalog, org.mockito.Mockito.times(2)).find(21L, "vision"); verify(catalog).find(22L, "vision");
        assertThat(first.toString()).doesNotContain("synthetic-native-key", "https://synthetic.test");
    }
    @Test void staleDisabledMissingAndForeignCatalogVersionsNeverUseAnUnversionedPropertyFallback() {
        var targets = new FileParseAiNativeModelTargets(catalog, capabilities);
        when(catalog.find(21L, "vision")).thenReturn(Optional.of(row(21L, 101L, 1L, true, "model-a")));
        assertThatThrownBy(() -> targets.resolve(21L, "vision", "0")).hasMessage("FLOW_AI_NATIVE_TARGET_UNAVAILABLE");
        when(catalog.find(21L, "vision")).thenReturn(Optional.of(row(21L, 101L, 0L, false, "model-a")));
        assertThatThrownBy(() -> targets.resolve(21L, "vision", "0")).hasMessage("FLOW_AI_NATIVE_TARGET_UNAVAILABLE");
        when(catalog.find(21L, "vision")).thenReturn(Optional.empty());
        assertThatThrownBy(() -> targets.resolve(21L, "vision", "0")).hasMessage("FLOW_AI_NATIVE_TARGET_UNAVAILABLE");
        when(catalog.find(21L, "vision")).thenReturn(Optional.of(row(22L, 101L, 0L, true, "model-a")));
        assertThatThrownBy(() -> targets.resolve(21L, "vision", "0")).hasMessage("FLOW_AI_NATIVE_TARGET_UNAVAILABLE");
        verifyNoInteractions(capabilities);
    }
    @Test void replacementIdentityAndVersionChangesChangeTheNativeBinding() {
        var targets = new FileParseAiNativeModelTargets(catalog, capabilities);
        bind(row(21L, 101L, 0L, true, "model-a")); var first = targets.resolve(21L, "vision", "0");
        bind(row(21L, 102L, 0L, true, "model-a"));
        assertThat(targets.resolve(21L, "vision", "0").providerBindingDigest()).isNotEqualTo(first.providerBindingDigest());
        bind(row(21L, 102L, 1L, true, "model-a"));
        assertThatThrownBy(() -> targets.resolve(21L, "vision", "0")).hasMessage("FLOW_AI_NATIVE_TARGET_UNAVAILABLE");
        assertThat(targets.resolve(21L, "vision", "1").providerBindingDigest()).isNotEqualTo(first.providerBindingDigest());
    }
    @Test void declaredCatalogSettingsMustMatchTheActuallyResolvedProviderProfile() {
        var targets = new FileParseAiNativeModelTargets(catalog, capabilities);
        var row = row(21L, 101L, 0L, true, "model-a"); bind(row);
        var changed = row(21L, 101L, 0L, true, "model-b").settings().toProfile("vision", provider.providerCode());
        var resolved = new AiResolvedModelProfile(changed, provider, Set.of(AiProviderCapability.STRUCTURED_OUTPUT));
        when(capabilities.resolve(21L, "vision")).thenReturn(resolved);
        assertThatThrownBy(() -> targets.resolve(21L, "vision", "0")).hasMessage("FLOW_AI_NATIVE_TARGET_UNAVAILABLE");
    }
    @Test void changedActualProviderCapabilitiesInvalidateTheOriginalNativeBinding() {
        var targets = new FileParseAiNativeModelTargets(catalog, capabilities);
        var row = row(21L, 101L, 0L, true, "model-a"); bind(row);
        var first = targets.resolve(21L, "vision", "0");
        var changed = new AiResolvedModelProfile(first.resolved().profile(), provider, Set.of(AiProviderCapability.STRUCTURED_OUTPUT));
        when(capabilities.resolve(21L, "vision")).thenReturn(changed);
        assertThat(targets.resolve(21L, "vision", "0").providerBindingDigest()).isNotEqualTo(first.providerBindingDigest());
    }
    @Test void anUnqualifiedProviderCannotBePromotedFromCatalogPresenceAlone() {
        var targets = new FileParseAiNativeModelTargets(catalog, capabilities);
        var row = row(21L, 101L, 0L, true, "model-a");
        when(catalog.find(21L, "vision")).thenReturn(Optional.of(row));
        var custom = mock(io.saasforge.ai.port.AiModelProvider.class);
        when(custom.providerCode()).thenReturn("custom"); when(custom.nativeBinding()).thenReturn(Optional.empty());
        var resolved = new AiResolvedModelProfile(row.settings().toProfile("vision", "custom"), custom, Set.of(AiProviderCapability.STRUCTURED_OUTPUT));
        when(capabilities.resolve(21L, "vision")).thenReturn(resolved);
        assertThatThrownBy(() -> targets.resolve(21L, "vision", "0")).hasMessage("FLOW_AI_NATIVE_TARGET_UNAVAILABLE");
        org.mockito.Mockito.verify(custom, org.mockito.Mockito.never()).generate(org.mockito.ArgumentMatchers.any());
    }
    private void bind(AiManagedModelProfile row) {
        when(catalog.find(row.appId(), row.code())).thenReturn(Optional.of(row));
        var resolved = new AiResolvedModelProfile(row.settings().toProfile(row.code(), provider.providerCode()), provider, provider.capabilities());
        when(capabilities.resolve(row.appId(), row.code())).thenReturn(resolved);
    }
    private AiManagedModelProfile row(Long app, Long id, Long version, boolean enabled, String model) {
        return new AiManagedModelProfile(id, app, "vision", new AiModelProfileSettings(model, 4096, 512,
                Set.of(AiInputModality.TEXT, AiInputModality.IMAGE), 64, 64), enabled, version, 1L, 1L, Instant.EPOCH, Instant.EPOCH, MetadataScope.APP, null);
    }
}
