package io.saasforge.metadatarelease.autoconfigure;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.metadatarelease.adapter.persistence.jdbc.JdbcRouteStore;
import io.saasforge.metadatarelease.port.routing.RouteStore;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration;
import org.springframework.context.annotation.Bean;
import javax.sql.DataSource;

@AutoConfiguration(after = DataSourceAutoConfiguration.class)
@ConditionalOnBean(DataSource.class)
public class MetadataRoutingPersistenceAutoConfiguration {
    @Bean
    @ConditionalOnMissingBean(RouteStore.class)
    public RouteStore metadataRouteStore(DataSource source, ObjectMapper mapper) {
        return new JdbcRouteStore(source, mapper);
    }
}
