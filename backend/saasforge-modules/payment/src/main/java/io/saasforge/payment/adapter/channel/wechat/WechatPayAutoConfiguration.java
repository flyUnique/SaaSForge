package io.saasforge.payment.adapter.channel.wechat;

import io.saasforge.payment.config.PaymentProperties;
import io.saasforge.payment.config.PaymentRuntimeAutoConfiguration;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.core.io.ResourceLoader;

@AutoConfiguration(before = PaymentRuntimeAutoConfiguration.class)
@EnableConfigurationProperties(PaymentProperties.class)
@ConditionalOnProperty(prefix = "saasforge.payment.wechat", name = "enabled", havingValue = "true")
@ConditionalOnProperty(prefix = "saasforge.payment.wechat", name = "credential-mode", havingValue = "LEGACY", matchIfMissing = true)
public class WechatPayAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean(WechatJsapiGateway.class)
    public WechatJsapiGateway wechatJsapiGateway(PaymentProperties properties, ResourceLoader resourceLoader,
            ObjectProvider<WechatLegacyCredentialGate> gate) {
        gate.ifAvailable(WechatLegacyCredentialGate::requireAvailable);
        properties.validateWechat();
        ResolvedWechatPayCredentials credentials = new WechatPayCredentialLoader(resourceLoader)
                .load(properties.getWechat());
        return new SdkWechatJsapiGateway(properties.getWechat(), credentials,
                gate.getIfAvailable(() -> () -> { }));
    }

    @Bean
    @ConditionalOnMissingBean(WechatJsapiPaymentChannelAdapter.class)
    public WechatJsapiPaymentChannelAdapter wechatJsapiPaymentChannelAdapter(
            PaymentProperties properties,
            WechatJsapiGateway gateway,
            ObjectProvider<WechatLegacyCredentialGate> gate
    ) {
        gate.ifAvailable(WechatLegacyCredentialGate::requireAvailable);
        properties.validateWechat();
        PaymentProperties.Wechat wechat = properties.getWechat();
        return new WechatJsapiPaymentChannelAdapter(
                gateway,
                wechat.getAppId(),
                wechat.getMerchantId(),
                wechat.getNotifyUrl(),
                () -> gate.ifAvailable(WechatLegacyCredentialGate::requireAvailable)
        );
    }
}
