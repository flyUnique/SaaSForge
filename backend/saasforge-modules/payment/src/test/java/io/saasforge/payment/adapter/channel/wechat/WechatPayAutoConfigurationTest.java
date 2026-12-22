package io.saasforge.payment.adapter.channel.wechat;

import io.saasforge.payment.config.PaymentProperties;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import io.saasforge.payment.port.PaymentChannelQuery;

import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

class WechatPayAutoConfigurationTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(WechatPayAutoConfiguration.class));

    @Test
    void enabledWechatRequiresAllCredentialReferences() {
        PaymentProperties properties = new PaymentProperties();
        properties.getWechat().setEnabled(true);
        properties.getWechat().setAppId("wx-test");

        assertThatThrownBy(properties::validateWechat).hasMessageContaining("merchantId");
    }

    @Test
    void enabledWechatRejectsInsecureOrQueryBearingNotifyUrls() {
        PaymentProperties properties = configuredProperties();
        properties.getWechat().setNotifyUrl("http://payments.example.com/notify");

        assertThatThrownBy(properties::validateWechat).hasMessageContaining("absolute HTTPS");

        properties.getWechat().setNotifyUrl("https://payments.example.com/notify?attempt=1");

        assertThatThrownBy(properties::validateWechat).hasMessageContaining("without query parameters");
    }

    @Test
    void enabledWechatRegistersAdapterWithSuppliedGateway() {
        contextRunner
                .withBean(WechatJsapiGateway.class, () -> mock(WechatJsapiGateway.class))
                .withPropertyValues(
                        "saasforge.payment.wechat.enabled=true",
                        "saasforge.payment.wechat.app-id=wx-test",
                        "saasforge.payment.wechat.merchant-id=1234567890",
                        "saasforge.payment.wechat.merchant-certificate-serial-no=merchant-serial",
                        "saasforge.payment.wechat.merchant-private-key-path=/credentials/merchant-private-key.pem",
                        "saasforge.payment.wechat.api-v3-key=api-v3-key",
                        "saasforge.payment.wechat.wechat-public-key-id=wechat-public-key-id",
                        "saasforge.payment.wechat.wechat-public-key-path=/credentials/wechat-public-key.pem",
                        "saasforge.payment.wechat.notify-url=https://payments.example.com/api/v1/payment/notifications/wechat"
                )
                .run(context -> assertThat(context).hasSingleBean(WechatJsapiPaymentChannelAdapter.class));
    }

    @Test
    void vaultModeDoesNotConstructTheLegacySdkOrReadItsMaterial() {
        contextRunner.withPropertyValues("saasforge.payment.wechat.enabled=true",
                "saasforge.payment.wechat.credential-mode=VAULT")
                .run(context -> assertThat(context).hasNotFailed()
                        .doesNotHaveBean(WechatJsapiGateway.class).doesNotHaveBean(WechatJsapiPaymentChannelAdapter.class));
    }

    @Test
    void cutoverGuardRejectsLegacySdkBeforeTheKeyLoaderIsUsed() {
        contextRunner.withBean(WechatLegacyCredentialGate.class, () -> () -> {
                    throw new IllegalStateException("WECHAT_LEGACY_CREDENTIAL_CUTOVER");
                }).withPropertyValues("saasforge.payment.wechat.enabled=true")
                .run(context -> {
                    assertThat(context).hasFailed();
                    assertThat(context.getStartupFailure()).hasRootCauseMessage("WECHAT_LEGACY_CREDENTIAL_CUTOVER");
                });
    }

    @Test
    void previouslyOpenedLegacyAdapterRechecksCutoverBeforeCallingTheGateway() {
        var gateway = mock(WechatJsapiGateway.class);
        var cutover = new AtomicBoolean();
        contextRunner.withBean(WechatJsapiGateway.class, () -> gateway)
                .withBean(WechatLegacyCredentialGate.class, () -> () -> {
                    if (cutover.get()) {
                        throw new IllegalStateException("WECHAT_LEGACY_CREDENTIAL_CUTOVER");
                    }
                })
                .withPropertyValues(
                        "saasforge.payment.wechat.enabled=true",
                        "saasforge.payment.wechat.app-id=wx-test",
                        "saasforge.payment.wechat.merchant-id=1234567890",
                        "saasforge.payment.wechat.merchant-certificate-serial-no=merchant-serial",
                        "saasforge.payment.wechat.merchant-private-key-path=/credentials/merchant-private-key.pem",
                        "saasforge.payment.wechat.api-v3-key=api-v3-key",
                        "saasforge.payment.wechat.wechat-public-key-id=wechat-public-key-id",
                        "saasforge.payment.wechat.wechat-public-key-path=/credentials/wechat-public-key.pem",
                        "saasforge.payment.wechat.notify-url=https://payments.example.com/api/v1/payment/notifications/wechat")
                .run(context -> {
                    var adapter = context.getBean(WechatJsapiPaymentChannelAdapter.class);
                    cutover.set(true);
                    assertThatThrownBy(() -> adapter.query(mock(PaymentChannelQuery.class)))
                            .hasMessage("WECHAT_LEGACY_CREDENTIAL_CUTOVER");
                    verifyNoInteractions(gateway);
                });
    }

    private static PaymentProperties configuredProperties() {
        PaymentProperties properties = new PaymentProperties();
        PaymentProperties.Wechat wechat = properties.getWechat();
        wechat.setEnabled(true);
        wechat.setAppId("wx-test");
        wechat.setMerchantId("1234567890");
        wechat.setMerchantCertificateSerialNo("merchant-serial");
        wechat.setMerchantPrivateKeyPath("/credentials/merchant-private-key.pem");
        wechat.setApiV3Key("api-v3-key");
        wechat.setWechatPublicKeyId("wechat-public-key-id");
        wechat.setWechatPublicKeyPath("/credentials/wechat-public-key.pem");
        return properties;
    }
}
