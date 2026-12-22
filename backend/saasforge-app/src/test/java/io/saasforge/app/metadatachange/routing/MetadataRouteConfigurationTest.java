package io.saasforge.app.metadatachange.routing;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.metadatarelease.autoconfigure.MetadataRoutingPersistenceAutoConfiguration;
import io.saasforge.metadatarelease.core.routing.RouteRegistry;
import io.saasforge.metadatarelease.core.routing.RouteService;
import io.saasforge.metadatarelease.port.routing.RouteStore;
import io.saasforge.security.AuthorizationPort;
import io.saasforge.security.PermissionDecision;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.test.util.ReflectionTestUtils;
import javax.sql.DataSource;
import java.time.Clock;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

/** Application composition smoke: production persistence and runtime with an intentionally empty registry. */
class MetadataRouteConfigurationTest {
    @Test void registersServiceAndIndependentAuditWithNoBusinessProviders() {
        DataSource source = new DriverManagerDataSource();
        new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(MetadataRoutingPersistenceAutoConfiguration.class, MetadataRouteConfiguration.class))
                .withBean(DataSource.class, () -> source).withBean(ObjectMapper.class, ObjectMapper::new).withBean(Clock.class, Clock::systemUTC)
                .withBean(PlatformTransactionManager.class, () -> new DataSourceTransactionManager(source))

                .withBean(AuthorizationPort.class, () -> (context, request) -> PermissionDecision.allowed())
                .withPropertyValues("saasforge.env=route-test")
                .run(context -> {
                    assertThat(context).hasNotFailed(); assertThat(context).hasSingleBean(RouteStore.class);
                    assertThat(context).hasSingleBean(RouteService.class); assertThat(context).hasSingleBean(RouteRegistry.class);
                    assertThatThrownBy(() -> context.getBean(RouteRegistry.class).require("REPORT")).hasMessageContaining("unavailable");
                    assertThatThrownBy(() -> context.getBean(RouteRegistry.class).require("CACHE_POLICY")).hasMessageContaining("unavailable");
                });
    }
    @Test void explicitEnvironmentWinsOverProfileAndApollo() {
        runner().withPropertyValues("saasforge.env=explicit-test", "spring.profiles.active=profile-test", "env=apollo-test")
                .run(context -> assertThat(ReflectionTestUtils.getField(context.getBean(RouteService.class), "environment")).isEqualTo("explicit-test"));
    }
    @Test void singleProfileIsTheRoutingEnvironment() {
        runner().withPropertyValues("spring.profiles.active=profile-test", "env=apollo-test")
                .run(context -> assertThat(ReflectionTestUtils.getField(context.getBean(RouteService.class), "environment")).isEqualTo("profile-test"));
    }
    @Test void multipleProfilesFallBackToApolloEnvironment() {
        runner().withPropertyValues("spring.profiles.active=first,second", "env=apollo-test")
                .run(context -> assertThat(ReflectionTestUtils.getField(context.getBean(RouteService.class), "environment")).isEqualTo("apollo-test"));
    }
    @Test void noProfilesFallBackToApolloThenDefault() {
        runner().withPropertyValues("env=apollo-test")
                .run(context -> assertThat(ReflectionTestUtils.getField(context.getBean(RouteService.class), "environment")).isEqualTo("apollo-test"));
        runner().run(context -> assertThat(ReflectionTestUtils.getField(context.getBean(RouteService.class), "environment")).isEqualTo("default"));
    }
    private ApplicationContextRunner runner() {
        DataSource source = new DriverManagerDataSource();
        return new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(MetadataRoutingPersistenceAutoConfiguration.class, MetadataRouteConfiguration.class))
                .withBean(DataSource.class, () -> source).withBean(ObjectMapper.class, ObjectMapper::new).withBean(Clock.class, Clock::systemUTC)
                .withBean(PlatformTransactionManager.class, () -> new DataSourceTransactionManager(source))

                .withBean(AuthorizationPort.class, () -> (context, request) -> PermissionDecision.allowed());
    }

}
