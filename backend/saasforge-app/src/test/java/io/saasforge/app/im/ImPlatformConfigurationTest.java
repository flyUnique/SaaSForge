package io.saasforge.app.im;

import io.saasforge.app.im.config.ImPlatformConfiguration;
import io.saasforge.app.im.web.ImApiService;
import io.saasforge.im.port.ImAgentPort;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import static org.assertj.core.api.Assertions.assertThat;

class ImPlatformConfigurationTest {
    @Test void missingActualDependenciesBacksOffWithoutAddingRawClockOrTransactionBeans() {
        new ApplicationContextRunner().withUserConfiguration(ImPlatformConfiguration.class).run(context->{
            assertThat(context).hasNotFailed().doesNotHaveBean(ImApiService.class).doesNotHaveBean(ImAgentPort.class)
                    .doesNotHaveBean(java.time.Clock.class).doesNotHaveBean(org.springframework.transaction.support.TransactionOperations.class);
        });
    }
    @Test void missingActualDependenciesNeverCreateAcceptingServices() {
        new ApplicationContextRunner().withUserConfiguration(ImPlatformConfiguration.class)
                .run(context->assertThat(context).hasNotFailed().doesNotHaveBean(ImApiService.class));
    }
    @Test void transportIsDefaultAndAnExplicitExternalAdapterOverridesIt() {
        var runner = new ApplicationContextRunner().withConfiguration(org.springframework.boot.autoconfigure.AutoConfigurations.of(io.saasforge.app.im.config.ImChannelTransportConfiguration.class));
        runner.run(context ->
                assertThat(context.getBean(io.saasforge.app.im.channel.ImHttpTransport.class)).isInstanceOf(io.saasforge.app.im.channel.PinnedImHttpTransport.class));
        var external = org.mockito.Mockito.mock(io.saasforge.app.im.channel.ImHttpTransport.class);
        runner.withBean(io.saasforge.app.im.channel.ImHttpTransport.class,() -> external).run(context -> {
            assertThat(context).hasSingleBean(io.saasforge.app.im.channel.ImHttpTransport.class);
            assertThat(context.getBean(io.saasforge.app.im.channel.ImHttpTransport.class)).isSameAs(external);
        });
    }

}
