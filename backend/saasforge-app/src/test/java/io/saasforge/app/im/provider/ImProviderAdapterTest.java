package io.saasforge.app.im.provider;

import io.saasforge.app.im.provider.west.TelegramImProviderAdapter;
import io.saasforge.im.core.ImException;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ImProviderAdapterTest {
    @Test
    void requestHeadersAreCaseInsensitiveAndSignedBytesCannotBeChangedByTheCaller() {
        byte[] body = {1};
        var callback = new ImProviderAdapter.Webhook("POST", Map.of("X-Provider-Signature", "proof"),
                Map.of(), body, Instant.EPOCH);
        body[0] = 2;
        callback.body()[0] = 3;
        assertThat(callback.header("x-provider-signature")).isEqualTo("proof");
        assertThat(callback.body()).containsExactly(1);
    }
    @Test
    void conversationsIsolateSendersAndGroupsAndGroupsAreDeniedByDefault() {
        var direct = new ImProviderAdapter.Inbound("sender-a", "conversation", "event", null, "text", null);
        var first = new ImProviderAdapter.Inbound("sender-a", "conversation", "event", "team", "text", null);
        var second = new ImProviderAdapter.Inbound("sender-b", "conversation", "event", "team", "text", null);
        assertThat(ImProviderRuntime.conversationKey(direct)).isNotEqualTo(ImProviderRuntime.conversationKey(first));
        assertThat(ImProviderRuntime.conversationKey(first)).isNotEqualTo(ImProviderRuntime.conversationKey(second));
        assertThat(ImProviderRuntime.allowedGroup(Set.of(), null)).isTrue();
        assertThat(ImProviderRuntime.allowedGroup(Set.of(), "team")).isFalse();
        assertThat(ImProviderRuntime.allowedGroup(Set.of("team"), "team-evil")).isFalse();
        assertThat(ImProviderRuntime.allowedGroup(Set.of("team"), "team")).isTrue();
    }
    @Test
    void malformedManualConfigurationProducesAnImValidationError() {
        var adapter = new TelegramImProviderAdapter();
        var missingMode = new ImProviderControl.Create("telegram", null, "123", "45", "main",
                Map.of(), Map.of("botToken", "123"), Set.of());
        assertThatThrownBy(() -> ImProviderControl.validate(adapter, missingMode))
                .isInstanceOf(ImException.class).hasMessage("IM_PROVIDER_CONFIGURATION_INVALID");
        var settings = new HashMap<String, String>();
        settings.put("botUsername", null);
        var nullOptionalField = new ImProviderControl.Create("telegram", ImProviderAdapter.Mode.POLLING, "123",
                "45", "main", settings, Map.of("botToken", "123"), Set.of());
        assertThatThrownBy(() -> ImProviderControl.validate(adapter, nullOptionalField))
                .isInstanceOf(ImException.class).hasMessage("IM_INVALID_TEXT");
    }
}
