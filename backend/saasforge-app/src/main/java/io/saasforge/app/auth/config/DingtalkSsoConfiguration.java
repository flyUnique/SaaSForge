package io.saasforge.app.auth.config;

import io.saasforge.app.auth.dingtalk.DingtalkLoginUrl;
import io.saasforge.app.auth.dingtalk.DingtalkSsoPolicy;
import io.saasforge.app.auth.dingtalk.DingtalkSsoPolicyRegistry;
import io.saasforge.app.auth.dingtalk.DingtalkSsoTokenDecoder;
import io.saasforge.app.iam.config.InternalDingtalkRegistration;
import io.saasforge.iam.port.IamAppClientRepository;
import io.saasforge.iam.port.directory.DirectorySourceRegistry;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.net.URI;
import java.time.Clock;
import java.util.ArrayList;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(DingtalkSsoProperties.class)
public class DingtalkSsoConfiguration {
    @Bean
    @ConditionalOnMissingBean(DingtalkSsoPolicyRegistry.class)
    public DingtalkSsoPolicyRegistry dingtalkSsoPolicyRegistry(DingtalkSsoProperties properties,
            DirectorySourceRegistry sources, IamAppClientRepository clients) {
        var policies = new ArrayList<DingtalkSsoPolicy>();
        if (properties.configured()) {
            var client = InternalDingtalkRegistration.registeredClient(clients);
            var source = sources.source("employees");
            var link = DingtalkLoginUrl.parse(URI.create(properties.getUrl()));
            policies.add(new DingtalkSsoPolicy(client.appId(), client.clientCode(), source.key(),
                    link.scanPage(), link.applicationBase(), link.applicationBase().resolve("login/dingtalk/callback"),
                    link.channel(), link.externalAppId()));
        }
        return new DingtalkSsoPolicyRegistry(policies);
    }

    @Bean
    @ConditionalOnMissingBean(DingtalkSsoTokenDecoder.class)
    public DingtalkSsoTokenDecoder dingtalkSsoTokenDecoder(Clock clock) {
        return new DingtalkSsoTokenDecoder(clock);
    }
}
