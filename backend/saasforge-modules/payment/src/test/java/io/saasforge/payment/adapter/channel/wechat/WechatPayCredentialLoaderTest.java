package io.saasforge.payment.adapter.channel.wechat;

import io.saasforge.payment.config.PaymentProperties;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.DefaultResourceLoader;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class WechatPayCredentialLoaderTest {

    private final WechatPayCredentialLoader loader = new WechatPayCredentialLoader(new DefaultResourceLoader());

    @Test
    void loadsPemContentFromClasspathLocations() {
        PaymentProperties.Wechat properties = configuredProperties();
        properties.setMerchantPrivateKeyPath("classpath:wechat-pay-test/private-key.pem");
        properties.setWechatPublicKeyPath("classpath:wechat-pay-test/public-key.pem");

        ResolvedWechatPayCredentials credentials = loader.load(properties);

        assertThat(credentials.merchantPrivateKeyPem()).isEqualTo("test-private-key\n");
        assertThat(credentials.wechatPublicKeyPem()).isEqualTo("test-public-key\n");
    }

    @Test
    void missingClasspathLocationFailsWithPropertyName() {
        PaymentProperties.Wechat properties = configuredProperties();
        properties.setMerchantPrivateKeyPath("classpath:wechat-pay-test/missing-private-key.pem");
        properties.setWechatPublicKeyPath("classpath:wechat-pay-test/public-key.pem");

        assertThatThrownBy(() -> loader.load(properties))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("payment wechat merchantPrivateKeyPath must reference a readable PEM resource");
    }

    private static PaymentProperties.Wechat configuredProperties() {
        PaymentProperties.Wechat properties = new PaymentProperties.Wechat();
        properties.setMerchantId("1234567890");
        properties.setMerchantPrivateKeyPath("classpath:wechat-pay-test/private-key.pem");
        properties.setWechatPublicKeyPath("classpath:wechat-pay-test/public-key.pem");
        return properties;
    }
}
