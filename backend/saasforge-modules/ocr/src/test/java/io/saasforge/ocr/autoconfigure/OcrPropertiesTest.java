package io.saasforge.ocr.autoconfigure;

import org.junit.jupiter.api.Test;

import java.util.Base64;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class OcrPropertiesTest {

    @Test
    void rejectsEnabledConfigurationWithoutProvider() {
        OcrProperties properties = new OcrProperties();
        properties.setEnabled(true);

        assertThatThrownBy(properties::validate)
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("provider");
    }

    @Test
    void acceptsDisabledConfigurationWithoutCredentials() {
        OcrProperties properties = new OcrProperties();
        properties.setEnabled(false);

        assertThatCode(properties::validate).doesNotThrowAnyException();
    }

    @Test
    void urlCredentialsRemainOptionalForOrdinaryUrlsAndExistingFileSources() {
        assertThat(new OcrProperties().getUrlCredentials().credentialCipher()).isNull();
    }

    @Test
    void urlKeyringSelectsTheActiveKeyAndKeepsOlderKeysForDecryption() {
        var credentials = new OcrProperties.UrlCredentials();
        credentials.setActiveKeyVersion("v2");
        credentials.setKeysByVersion(Map.of("v1", Base64.getEncoder().encodeToString(new byte[32]),
                "v2", Base64.getEncoder().encodeToString(new byte[32])));
        var cipher = credentials.credentialCipher();
        byte[] aad = new byte[]{1, 2};
        byte[] content = new byte[]{3, 4};

        var encrypted = cipher.encrypt(aad, content);

        assertThat(encrypted.keyVersion()).isEqualTo("v2");
        assertThat(cipher.decrypt(aad, encrypted)).containsExactly(content);
    }

    @Test
    void configuredUrlKeyringsRejectPartialInvalidOrIncorrectlySizedKeysSafely() {
        var credentials = new OcrProperties.UrlCredentials();
        credentials.setActiveKeyVersion("v1");
        assertThatThrownBy(credentials::credentialCipher).isInstanceOf(IllegalArgumentException.class);
        credentials.setKeysByVersion(Map.of("v1", "secret-invalid-base64"));
        assertThatThrownBy(credentials::credentialCipher).isInstanceOf(IllegalArgumentException.class)
                .hasMessageNotContaining("secret-invalid-base64");
        credentials.setKeysByVersion(Map.of("v1", Base64.getEncoder().encodeToString(new byte[16])));
        assertThatThrownBy(credentials::credentialCipher).isInstanceOf(IllegalArgumentException.class);
        credentials.setKeysByVersion(Map.of("v2", Base64.getEncoder().encodeToString(new byte[32])));
        assertThatThrownBy(credentials::credentialCipher).isInstanceOf(IllegalArgumentException.class);
        credentials.setActiveKeyVersion(null);
        assertThatThrownBy(credentials::credentialCipher).isInstanceOf(IllegalArgumentException.class);
    }
}
