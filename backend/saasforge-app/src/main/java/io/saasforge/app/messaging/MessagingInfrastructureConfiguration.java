package io.saasforge.app.messaging;

import io.saasforge.iam.core.tenant.IamTenantStatus;
import io.saasforge.iam.core.tenant.IamTenantType;
import io.saasforge.iam.port.IamTenantRepository;
import io.saasforge.messaging.autoconfigure.MessagingProperties;
import io.saasforge.messaging.core.MessagingNodeIdentity;
import io.saasforge.security.TenantIds;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.util.StringUtils;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.UUID;

/** Infrastructure PLATFORM execution uses the registered ADMIN tenant, without inventing a user or App. */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(prefix = "saasforge.messaging", name = {"enabled", "consumer.enabled"}, havingValue = "true")
@EnableConfigurationProperties(MessagingProperties.class)
public class MessagingInfrastructureConfiguration {
    @Bean
    public MessagingNodeIdentity messagingNodeIdentity(
            IamTenantRepository tenants, MessagingProperties properties, Environment environment) {
        var tenant = tenants.findById(TenantIds.DEFAULT_ADMIN_TENANT_ID)
                .filter(value -> value.tenantType() == IamTenantType.ADMIN && value.status() == IamTenantStatus.ACTIVE)
                .orElseThrow(() -> new IllegalStateException("MESSAGING_REGISTERED_ADMIN_TENANT_REQUIRED"));
        return new MessagingNodeIdentity(tenant.tenantId(), nodeRef(environment), UUID.randomUUID().toString(),
                properties.consumer().workerGroup());
    }

    private static String nodeRef(Environment environment) {
        String host = environment.getProperty("HOSTNAME");
        if (!StringUtils.hasText(host)) {
            try {
                host = InetAddress.getLocalHost().getHostName();
            } catch (UnknownHostException unavailable) {
                host = "process";
            }
        }
        String suffix = "-" + ProcessHandle.current().pid();
        String label = host.strip();
        return label.substring(0, Math.min(label.length(), 200 - suffix.length())) + suffix;
    }
}
