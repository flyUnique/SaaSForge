package io.saasforge.ocr.application;

import io.saasforge.ocr.domain.OcrExecutionProfile;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class OcrExecutionProfileRegistryTest {
    @Test
    void isolatesSameCodeAndVersionByTrustedAppAndFreezesOptionsAndDigest() {
        var registry = new OcrExecutionProfileRegistry(List.of(profile(11L, "GENERAL_TEXT", true), profile(22L, "BANK_RECEIPT", true)));
        var first = registry.freeze(11L, new OcrProfileSelection("text", "v1"));
        var second = registry.freeze(22L, new OcrProfileSelection("text", "v1"));
        assertThat(first.options()).containsEntry("operation", "GENERAL_TEXT");
        assertThat(second.options()).containsEntry("operation", "BANK_RECEIPT");
        assertThat(first.digest()).hasSize(64).isNotEqualTo(second.digest());
        assertThat(registry.requireFrozen(11L, first)).isEqualTo(first);
        assertThatThrownBy(() -> registry.requireFrozen(22L, first)).isInstanceOf(OcrCapabilityException.class);
        assertThatThrownBy(() -> first.options().put("operation", "BANK_RECEIPT")).isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void neverFallsBackForUnknownRetiredOrChangedProfilesAndRejectsArbitraryOptions() {
        var accepted = new OcrExecutionProfileRegistry(List.of(profile(11L, "GENERAL_TEXT", true)))
                .freeze(11L, new OcrProfileSelection("text", "v1"));
        for (var registry : List.of(OcrExecutionProfileRegistry.empty(),
                new OcrExecutionProfileRegistry(List.of(profile(11L, "GENERAL_TEXT", false))),
                new OcrExecutionProfileRegistry(List.of(profile(11L, "BANK_RECEIPT", true))))) {
            assertThatThrownBy(() -> registry.requireFrozen(11L, accepted)).isInstanceOf(OcrCapabilityException.class);
        }
        for (var options : List.of(Map.of("endpoint", "https://untrusted.test"), Map.of("operation", "UNKNOWN"),
                Map.of("eraseSeal", "yes"), Map.of("protocol", "MULTIPART"))) {
            assertThatThrownBy(() -> new OcrExecutionProfileRegistry(List.of(new OcrExecutionProfileRegistry.RegisteredProfile(
                    11L, "text", "v1", "huawei", options, true)))).isInstanceOf(IllegalArgumentException.class);
        }
        assertThatThrownBy(() -> new OcrExecutionProfile(11L, accepted.code(), accepted.version(), accepted.providerCode(),
                Map.of("operation", "BANK_RECEIPT"), accepted.digest())).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void acceptsBothWhitelistedLocalProtocolsWithoutChangingLegacySelection() {
        for (String protocol : List.of("BASE64_FORM", "MULTIPART")) {
            var registry = new OcrExecutionProfileRegistry(List.of(new OcrExecutionProfileRegistry.RegisteredProfile(
                    11L, "local-text", "v1", "local", Map.of("protocol", protocol), true)));
            assertThat(registry.freeze(11L, new OcrProfileSelection("local-text", "v1")).options()).containsEntry("protocol", protocol);
        }
        assertThat(OcrExecutionProfileRegistry.empty().freeze(11L, null)).isNull();
    }

    private static OcrExecutionProfileRegistry.RegisteredProfile profile(Long appId, String operation, boolean active) {
        return new OcrExecutionProfileRegistry.RegisteredProfile(appId, "text", "v1", "huawei", Map.of("operation", operation), active);
    }
}
