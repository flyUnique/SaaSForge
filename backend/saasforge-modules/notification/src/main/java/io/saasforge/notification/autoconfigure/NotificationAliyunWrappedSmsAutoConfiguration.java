package io.saasforge.notification.autoconfigure;

import io.saasforge.notification.adapter.channel.sms.SmsSender;
import io.saasforge.notification.adapter.channel.sms.aliyun.AliyunWrappedGlobalSmsSender;
import io.saasforge.notification.adapter.channel.sms.aliyun.AliyunWrappedSmsGateway;
import io.saasforge.notification.port.AliyunWrappedSmsCredentialPort;
import io.saasforge.notification.adapter.channel.sms.aliyun.AliyunWrappedDomesticSmsSender;
import io.saasforge.notification.adapter.channel.sms.aliyun.AliyunWrappedSmsMessageChannelPort;
import io.saasforge.notification.adapter.channel.sms.aliyun.AliyunWrappedSmsProperties;
import io.saasforge.notification.adapter.channel.sms.aliyun.HttpAliyunWrappedSmsGateway;
import io.saasforge.notification.port.SmsRecipientResolverPort;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

import java.time.Clock;
import java.util.List;

@AutoConfiguration(before = NotificationRuntimeAutoConfiguration.class)
@EnableConfigurationProperties(AliyunWrappedSmsProperties.class)
public class NotificationAliyunWrappedSmsAutoConfiguration {

    @Bean
    @ConditionalOnProperty(prefix = "saasforge.notification.sms.aliyun-wrapper", name = "enabled", havingValue = "true")
    @ConditionalOnMissingBean(AliyunWrappedSmsGateway.class)
    public AliyunWrappedSmsGateway aliyunWrappedSmsGateway(AliyunWrappedSmsProperties properties,
            AliyunWrappedSmsCredentialPort credentials, ObjectProvider<Clock> clocks) {
        return new HttpAliyunWrappedSmsGateway(properties, credentials, clocks.getIfAvailable(Clock::systemUTC));
    }

    @Bean("aliyunDomesticSmsSender")
    @ConditionalOnProperty(prefix = "saasforge.notification.sms.aliyun-wrapper", name = "enabled", havingValue = "true")
    @ConditionalOnMissingBean(name = "aliyunDomesticSmsSender")
    public SmsSender aliyunDomesticSmsSender(
            AliyunWrappedSmsProperties properties,
            List<SmsRecipientResolverPort> resolvers,
            AliyunWrappedSmsGateway gateway
    ) {
        properties.validate();
        AliyunWrappedSmsMessageChannelPort delegate = new AliyunWrappedSmsMessageChannelPort(
                properties,
                resolvers,
                gateway
        );
        return new AliyunWrappedDomesticSmsSender(delegate);
    }

    @Bean("aliyunGlobalSmsSender")
    @ConditionalOnProperty(
            prefix = "saasforge.notification.sms.aliyun-wrapper",
            name = {"enabled", "global-enabled"},
            havingValue = "true"
    )
    @ConditionalOnMissingBean(name = "aliyunGlobalSmsSender")
    public SmsSender aliyunGlobalSmsSender(AliyunWrappedSmsProperties properties, AliyunWrappedSmsGateway gateway) {
        properties.validate();
        return new AliyunWrappedGlobalSmsSender(properties, gateway);
    }
}
