package io.saasforge.app.iam.config;

import io.saasforge.iam.core.directory.ConfiguredDirectorySourceRegistry;
import io.saasforge.iam.core.directory.DirectorySourceDefinition;
import io.saasforge.iam.core.directory.DirectorySourceKey;
import io.saasforge.iam.port.directory.DirectorySourceRegistry;
import io.saasforge.iam.port.directory.UserDirectoryGateway;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.ArrayList;
import java.util.HashMap;

@Configuration(proxyBeanMethods = false)
public class ConfiguredDirectorySourceConfiguration {
    @Bean
    @ConditionalOnMissingBean(DirectorySourceRegistry.class)
    DirectorySourceRegistry directorySourceRegistry(java.util.List<DirectorySourceContribution> contributions) {
        var definitions = new ArrayList<DirectorySourceDefinition>();
        var gateways = new HashMap<DirectorySourceKey, UserDirectoryGateway>();
        for (var contribution : contributions) {
            for (var entry : contribution.entries()) {
                if (gateways.putIfAbsent(entry.definition().key(), entry.gateway()) != null) {
                    throw new IllegalArgumentException("Directory source coordinate is registered more than once");
                }
                definitions.add(entry.definition());
            }
        }
        return new ConfiguredDirectorySourceRegistry(definitions, gateways);
    }
}
