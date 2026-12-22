package io.saasforge.notification.autoconfigure;

import io.saasforge.notification.adapter.channel.sms.SmsSender;
import io.saasforge.notification.adapter.channel.sms.tencent.SdkTencentCloudSmsGateway;
import io.saasforge.notification.adapter.channel.sms.tencent.SwitchingTencentCloudSmsGateway;
import io.saasforge.notification.adapter.channel.sms.tencent.TencentCloudSmsGateway;
import org.springframework.boot.autoconfigure.condition.AnyNestedCondition;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.context.annotation.Conditional;
import io.saasforge.notification.adapter.channel.sms.tencent.TencentCloudSmsMessageChannelPort;
import io.saasforge.notification.adapter.channel.sms.tencent.TencentCloudSmsProperties;
import io.saasforge.notification.adapter.channel.sms.tencent.TencentCloudSmsSender;
import io.saasforge.notification.port.SmsRecipientResolverPort;
import io.saasforge.notification.port.TencentCloudSmsCredentialPort;
import okhttp3.OkHttpClient;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

import java.time.Clock;
import java.time.Duration;
import java.util.List;

@AutoConfiguration(before = NotificationRuntimeAutoConfiguration.class)
@EnableConfigurationProperties(TencentCloudSmsProperties.class)
public class NotificationTencentSmsAutoConfiguration {

    @Bean("tencentCloudSmsSender")
    @Conditional(Available.class)
    @ConditionalOnMissingBean(name = "tencentCloudSmsSender")
    public SmsSender tencentCloudSmsSender(
            TencentCloudSmsProperties properties,
            List<SmsRecipientResolverPort> recipientResolvers,
            ObjectProvider<TencentCloudSmsCredentialPort> managedCredentials,
            ObjectProvider<Clock> clocks
    ) {
        var credentials = managedCredentials.getIfAvailable();
        TencentCloudSmsGateway gateway;
        if (credentials == null || !credentials.managed()) {
            properties.validate();
            gateway = credentials == null ? new SdkTencentCloudSmsGateway(properties)
                    : new SdkTencentCloudSmsGateway(properties, credentials::requireLegacyRoute);
        } else {
            gateway = new SwitchingTencentCloudSmsGateway(properties, credentials, clocks.getIfAvailable(Clock::systemUTC),
                    Duration.ofSeconds(10), new OkHttpClient());
        }
        var delegate = new TencentCloudSmsMessageChannelPort(properties, gateway, recipientResolvers);
        return new TencentCloudSmsSender(delegate);
    }
    static final class Available extends AnyNestedCondition {
        Available() { super(ConfigurationPhase.REGISTER_BEAN); }

        @ConditionalOnBean(TencentCloudSmsCredentialPort.class)
        static class Registered { }

        @ConditionalOnProperty(prefix = "saasforge.notification.sms.tencent", name = "enabled", havingValue = "true")
        static class LegacyEnabled { }
    }
}
