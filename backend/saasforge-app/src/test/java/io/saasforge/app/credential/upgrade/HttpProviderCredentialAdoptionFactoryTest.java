package io.saasforge.app.credential.upgrade;

import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class HttpProviderCredentialAdoptionFactoryTest {
    @Test
    void rejectsAnOcrEndpointWithoutAnExplicitAuthenticationInventory() {
        assertThatThrownBy(() -> inventory(Map.of("OCR_ENABLED", "true",
                "OCR_CUSTOM_HTTP_BASE_URL", "https://ocr.example.test/recognize")))
                .hasMessage("HTTP_PROVIDER_LEGACY_OCR_MODE_REQUIRED");
    }

    @Test
    void verifiesExplicitAnonymousInventoryAndRejectsAnAnonymousCredential() {
        assertThat(inventory(Map.of("OCR_ENABLED", "true", "OCR_CUSTOM_HTTP_AUTH_MODE", "ANONYMOUS",
                "OCR_CUSTOM_HTTP_BASE_URL", "https://ocr.example.test/recognize"))).isEmpty();
        assertThatThrownBy(() -> inventory(Map.of("OCR_ENABLED", "true", "OCR_CUSTOM_HTTP_AUTH_MODE", "ANONYMOUS",
                "OCR_CUSTOM_HTTP_BASE_URL", "https://ocr.example.test/recognize", "OCR_CUSTOM_HTTP_AUTHORIZATION", "fixture")))
                .hasMessage("HTTP_PROVIDER_LEGACY_OCR_MODE_CONFLICT");
    }

    @Test
    void explicitAuthenticationRequiresOriginalMaterialAndAnApprovedExactTarget() {
        assertThatThrownBy(() -> inventory(Map.of("OCR_ENABLED", "true", "OCR_CUSTOM_HTTP_AUTH_MODE", "AUTHENTICATED",
                "OCR_CUSTOM_HTTP_BASE_URL", "https://ocr.example.test/recognize")))
                .hasMessage("HTTP_PROVIDER_LEGACY_OCR_MATERIAL_REQUIRED");
        assertThatThrownBy(() -> inventory(Map.of("OCR_ENABLED", "true", "OCR_CUSTOM_HTTP_AUTH_MODE", "AUTHENTICATED",
                "OCR_CUSTOM_HTTP_BASE_URL", "http://ocr.example.test/recognize", "OCR_CUSTOM_HTTP_AUTHORIZATION", "fixture")))
                .hasMessage("HTTP_PROVIDER_LEGACY_OCR_INSECURE_TARGET");
        assertThat(inventory(Map.of("OCR_ENABLED", "true", "OCR_CUSTOM_HTTP_AUTH_MODE", "AUTHENTICATED",
                "OCR_CUSTOM_HTTP_BASE_URL", "https://ocr.example.test/recognize?api-version=2026-11-09",
                "HTTP_PROVIDER_LEGACY_OCR_PUBLIC_QUERY", "true", "OCR_CUSTOM_HTTP_AUTHORIZATION", "fixture")))
                .singleElement().satisfies(item -> assertThat(item.materialAvailable()).isTrue());
    }

    private static java.util.List<CredentialAdoptionSource.InventoryItem> inventory(Map<String, String> environment) {
        return new HttpProviderCredentialAdoptionFactory().create(environment::get).inventory(new JdbcTemplate());
    }
}
