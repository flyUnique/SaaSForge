package io.saasforge.metadatarelease.autoconfigure;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.metadatarelease.port.routing.RouteStore;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import javax.sql.DataSource;
import static org.assertj.core.api.Assertions.assertThat;

class MetadataRoutingPersistenceAutoConfigurationTest {
    @Test void registersProductionStoreWithoutAnyBusinessResource() {
        new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(MetadataRoutingPersistenceAutoConfiguration.class))
                .withBean(DataSource.class, DriverManagerDataSource::new).withBean(ObjectMapper.class, ObjectMapper::new)
                .run(context -> { assertThat(context).hasNotFailed(); assertThat(context).hasSingleBean(RouteStore.class); });
    }
    @Test void noStoreWithoutDataSource() {
        new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(MetadataRoutingPersistenceAutoConfiguration.class))
                .run(context -> assertThat(context).doesNotHaveBean(RouteStore.class));
    }
}
