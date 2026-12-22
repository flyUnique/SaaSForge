package io.saasforge.ocr.application;

import io.saasforge.ocr.port.OcrProvider;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class OcrProviderRegistryTest {

    @Test
    void selectsEachRegisteredProviderAndKeepsTheDefaultUnchanged() {
        OcrProvider aliyun = provider("aliyun");
        OcrProvider volcengine = provider("volcengine");
        OcrProviderRegistry registry = new OcrProviderRegistry(List.of(aliyun, volcengine), "aliyun");

        assertThat(registry.select(null)).isSameAs(aliyun);
        assertThat(registry.select(" VOLCENGINE ")).isSameAs(volcengine);
        assertThat(registry.selectCode(" Volcengine ")).isEqualTo("volcengine");
        assertThat(registry.select(null)).isSameAs(aliyun);
        assertThat(registry.providerCodes()).containsExactly("aliyun", "volcengine");
    }

    @Test
    void multipleProvidersWithoutADefaultRequireAnExplicitRoute() {
        OcrProviderRegistry registry = new OcrProviderRegistry(List.of(provider("aliyun"), provider("tencent")), null);

        assertError(() -> registry.select(null), "OCR_PROVIDER_SELECTION_REQUIRED");
        assertThat(registry.selectCode("tencent")).isEqualTo("tencent");
    }

    @Test
    void unknownAndInvalidExplicitRoutesNeverFallBackToDefault() {
        OcrProviderRegistry registry = new OcrProviderRegistry(List.of(provider("aliyun")), "aliyun");

        assertError(() -> registry.select("volcengine"), "OCR_PROVIDER_NOT_FOUND");
        for (String code : List.of("", " ", "a/b", "x".repeat(41), "厂家")) {
            assertError(() -> registry.select(code), "OCR_PROVIDER_INVALID");
        }
        assertError(() -> registry.require(null), "OCR_PROVIDER_INVALID");
    }

    @Test
    void singletonRestoresLegacyRouteButADefaultCannotResolveAmbiguousHistory() {
        OcrProviderRegistry single = new OcrProviderRegistry(List.of(provider("ALIYUN")), null);
        assertThat(single.selectCode(null)).isEqualTo("aliyun");
        assertThat(single.uniqueProviderCode()).isEqualTo("aliyun");
        OcrProviderRegistry multiple = new OcrProviderRegistry(
                List.of(provider("aliyun"), provider("volcengine")), "volcengine");
        assertError(multiple::uniqueProviderCode, "OCR_PROVIDER_SELECTION_REQUIRED");
    }

    @Test
    void rejectsEmptyDuplicateInvalidAndUnregisteredDefaultConfiguration() {
        assertThatThrownBy(() -> new OcrProviderRegistry(List.of(), null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new OcrProviderRegistry(List.of(provider("aliyun"), provider(" ALIYUN ")), null))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("Duplicate");
        assertThatThrownBy(() -> new OcrProviderRegistry(List.of(provider("a/b")), null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new OcrProviderRegistry(List.of(provider("aliyun")), "volcengine"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void freezesTheCatalogueAndExposesNoMutableKeySet() {
        List<OcrProvider> providers = new ArrayList<>(List.of(provider("aliyun")));
        OcrProviderRegistry registry = new OcrProviderRegistry(providers, null);
        providers.add(provider("tencent"));

        assertThat(registry.providerCodes()).containsExactly("aliyun");
        assertThatThrownBy(() -> registry.providerCodes().clear()).isInstanceOf(UnsupportedOperationException.class);
    }

    private static void assertError(Runnable operation, String code) {
        assertThatThrownBy(operation::run).isInstanceOf(OcrCapabilityException.class).satisfies(error -> {
            assertThat(((OcrCapabilityException) error).errorCode()).isEqualTo(code);
            assertThat(((OcrCapabilityException) error).retryable()).isFalse();
        });
    }

    private static OcrProvider provider(String code) {
        return new OcrProvider() {
            @Override
            public String providerCode() {
                return code;
            }

            @Override
            public io.saasforge.ocr.domain.OcrProviderResult recognize(OcrProviderRequest request) {
                throw new AssertionError("Selection must not call the provider");
            }
        };
    }
}
