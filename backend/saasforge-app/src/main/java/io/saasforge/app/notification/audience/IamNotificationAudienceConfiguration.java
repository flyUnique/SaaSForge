package io.saasforge.app.notification.audience;

import io.saasforge.iam.port.IamAccessRepository;
import io.saasforge.iam.port.IamOrganizationRepository;
import io.saasforge.notification.port.NotificationAudienceResolverPort;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
public class IamNotificationAudienceConfiguration {

    @Bean
    @ConditionalOnMissingBean(NotificationAudienceResolverPort.class)
    public NotificationAudienceResolverPort iamNotificationAudienceResolver(
            IamAccessRepository accessRepository,
            IamOrganizationRepository organizationRepository
    ) {
        return new IamNotificationAudienceResolver(accessRepository, organizationRepository);
    }
}
