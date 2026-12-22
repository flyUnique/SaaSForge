package io.saasforge.notification.autoconfigure;

import io.saasforge.notification.adapter.binding.ConfiguredNotificationProviderBindingCatalog;
import io.saasforge.notification.adapter.channel.email.EmailChannelProperties;
import io.saasforge.notification.adapter.channel.sms.SmsSender;
import io.saasforge.notification.adapter.channel.sms.aliyun.AliyunWrappedSmsProperties;
import io.saasforge.notification.adapter.channel.sms.tencent.TencentCloudSmsProperties;
import io.saasforge.notification.port.DingTalkRobotCredentialPort;
import io.saasforge.notification.port.MessageChannelPort;
import io.saasforge.notification.port.NotificationProviderBindingCatalog;
import io.saasforge.notification.port.NotificationRepository;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(after = {NotificationRuntimeAutoConfiguration.class, NotificationEmailAutoConfiguration.class,
        NotificationTencentSmsAutoConfiguration.class, NotificationAliyunWrappedSmsAutoConfiguration.class, NotificationDingTalkAutoConfiguration.class},
        afterName = "io.saasforge.iam.autoconfigure.IamPersistenceAutoConfiguration")
public class NotificationProviderBindingAutoConfiguration {
    @Bean
    @ConditionalOnBean({NotificationRepository.class, io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort.class})
    @ConditionalOnMissingBean(NotificationProviderBindingCatalog.class)
    NotificationProviderBindingCatalog notificationProviderBindingCatalog(NotificationRepository repository,
            ObjectProvider<DingTalkRobotCredentialPort> credentials, ObjectProvider<MessageChannelPort> channels,
            ObjectProvider<SmsSender> senders, ObjectProvider<EmailChannelProperties> email,
            ObjectProvider<TencentCloudSmsProperties> tencent, ObjectProvider<AliyunWrappedSmsProperties> aliyun,
            io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort ownership) {
        return new ConfiguredNotificationProviderBindingCatalog(repository, credentials.getIfAvailable(), channels.orderedStream().toList(),
                senders.orderedStream().toList(), email.getIfAvailable(), tencent.getIfAvailable(), aliyun.getIfAvailable(), ownership);
    }
}
