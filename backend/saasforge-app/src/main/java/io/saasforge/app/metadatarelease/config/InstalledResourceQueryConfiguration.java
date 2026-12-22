package io.saasforge.app.metadatarelease.config;

import io.saasforge.app.metadatarelease.adapter.MetadataReleaseAdapterConfiguration;
import io.saasforge.app.metadatarelease.query.InstalledResourceQueryService;
import io.saasforge.security.AuthorizationPort;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.core.env.Environment;

import javax.sql.DataSource;

@AutoConfiguration(after = MetadataReleaseAdapterConfiguration.class)
@ConditionalOnBean(DataSource.class)
public class InstalledResourceQueryConfiguration {
    @Bean
    @ConditionalOnMissingBean
    InstalledResourceQueryService installedResourceQueryService(
            DataSource dataSource, Environment environment, ObjectProvider<AuthorizationPort> authorization) {
        return new InstalledResourceQueryService(dataSource, MetadataReleaseEnvironmentResolver.resolve(environment),
                authorization.getIfAvailable());
    }
}
