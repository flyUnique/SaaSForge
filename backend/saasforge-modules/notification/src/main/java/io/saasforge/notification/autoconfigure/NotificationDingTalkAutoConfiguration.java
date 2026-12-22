package io.saasforge.notification.autoconfigure;

import io.saasforge.notification.adapter.channel.dingtalk.DingTalkRobotGateway;
import io.saasforge.notification.adapter.channel.dingtalk.DingTalkRobotMessageChannelPort;
import io.saasforge.notification.adapter.channel.dingtalk.DingTalkRobotProperties;
import io.saasforge.notification.adapter.channel.dingtalk.HttpDingTalkRobotGateway;
import io.saasforge.notification.application.MarkdownMessageBodyRenderer;
import io.saasforge.notification.application.email.EmailHtmlSanitizer;
import io.saasforge.notification.application.markdown.CommonmarkMarkdownMessageBodyRenderer;
import io.saasforge.notification.port.DingTalkRobotCredentialPort;
import io.saasforge.notification.port.MessageChannelPort;
import io.saasforge.notification.port.NotificationRepository;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;

import java.time.Clock;

@AutoConfiguration(
        after = NotificationPersistenceAutoConfiguration.class,
        before = NotificationRuntimeAutoConfiguration.class
)
@EnableConfigurationProperties(DingTalkRobotProperties.class)
public class NotificationDingTalkAutoConfiguration {

    @Bean
    @ConditionalOnProperty(prefix = "saasforge.notification.dingtalk.robot", name = "enabled", havingValue = "true")
    @ConditionalOnMissingBean(DingTalkRobotGateway.class)
    public DingTalkRobotGateway dingTalkRobotGateway(DingTalkRobotProperties properties, ObjectProvider<Clock> clock) {
        properties.validate();
        return new HttpDingTalkRobotGateway(properties, clock.getIfAvailable(Clock::systemUTC));
    }

    @Bean("dingtalkRobotMessageChannelPort")
    @Order(Ordered.HIGHEST_PRECEDENCE + 100)
    @ConditionalOnProperty(prefix = "saasforge.notification.dingtalk.robot", name = "enabled", havingValue = "true")
    @ConditionalOnBean(NotificationRepository.class)
    @ConditionalOnMissingBean(name = "dingtalkRobotMessageChannelPort")
    public MessageChannelPort dingTalkRobotMessageChannelPort(
            NotificationRepository repository,
            ObjectProvider<DingTalkRobotCredentialPort> credentials,
            DingTalkRobotGateway gateway,
            ObjectProvider<MarkdownMessageBodyRenderer> markdownRendererProvider
    ) {
        return new DingTalkRobotMessageChannelPort(
                repository,
                credentials.getIfAvailable(),
                gateway,
                markdownRendererProvider.getIfAvailable(() ->
                        new CommonmarkMarkdownMessageBodyRenderer(new EmailHtmlSanitizer()))
        );
    }
}
