package io.saasforge.app.iam.config;

import io.saasforge.iam.adapter.directory.dingtalk.DingtalkDirectoryConnection;
import io.saasforge.iam.adapter.directory.dingtalk.DingtalkDirectoryGateway;
import io.saasforge.iam.core.directory.DirectorySourceDefinition;
import io.saasforge.iam.core.directory.DirectorySourceKey;
import io.saasforge.iam.port.IamAppClientRepository;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;

import java.net.URI;
import java.net.http.HttpClient;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Set;

@Configuration(proxyBeanMethods = false)
@Import(ConfiguredDirectorySourceConfiguration.class)
@EnableConfigurationProperties(DingtalkDirectoryProperties.class)
public class DingtalkDirectoryConfiguration {
    @Bean(destroyMethod = "close")
    @ConditionalOnMissingBean(name = "dingtalkDirectoryHttpClient")
    public HttpClient dingtalkDirectoryHttpClient() {
        return HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5))
                .followRedirects(HttpClient.Redirect.NEVER).build();
    }

    @Bean
    public DirectorySourceContribution dingtalkDirectorySourceContribution(DingtalkDirectoryProperties properties,
            @org.springframework.beans.factory.annotation.Qualifier("dingtalkDirectoryHttpClient") HttpClient dingtalkDirectoryHttpClient,
            IamAppClientRepository clients, Clock clock) {
        if (!properties.configured()) {
            return new DirectorySourceContribution(List.of());
        }
        var client = InternalDingtalkRegistration.registeredClient(clients);
        var key = new DirectorySourceKey("employees", properties.getEnterpriseNamespace());
        var definition = new DirectorySourceDefinition(key, "External directory users", Set.of(client.appCode()), 100);
        var connection = new DingtalkDirectoryConnection(key, URI.create(properties.getUrl()),
                properties.getKey(), Duration.ofSeconds(10), 4 * 1024 * 1024);
        var gateway = new DingtalkDirectoryGateway(connection, dingtalkDirectoryHttpClient, clock);
        return new DirectorySourceContribution(List.of(new DirectorySourceContribution.Entry(definition, gateway)));
    }
}
