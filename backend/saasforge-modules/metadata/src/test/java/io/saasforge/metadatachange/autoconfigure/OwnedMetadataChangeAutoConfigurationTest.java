package io.saasforge.metadatachange.autoconfigure;

import io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort;
import io.saasforge.metadatachange.application.OwnedMetadataChangeService;
import io.saasforge.metadatachange.core.MetadataResourceRegistry;
import io.saasforge.metadatachange.port.MetadataRevisionRepository;
import java.time.Clock;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

class OwnedMetadataChangeAutoConfigurationTest {
    private final MetadataRevisionRepository history = mock(MetadataRevisionRepository.class);
    private final MetadataOwnerAuthorizationPort authority = mock(MetadataOwnerAuthorizationPort.class);
    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(OwnedMetadataChangeAutoConfiguration.class))
            .withBean(MetadataRevisionRepository.class, () -> history)
            .withBean(MetadataResourceRegistry.class, () -> new MetadataResourceRegistry(List.of(), List.of()))
            .withBean(Clock.class, Clock::systemUTC);

    @Test void requiresFreshOwnerAuthorityWithoutRegisteringAnUnprotectedFallback() {
        runner.run(context -> assertThat(context).hasNotFailed().doesNotHaveBean(OwnedMetadataChangeService.class));
    }
    @Test void registersWithoutHistoryOrAuthorizationIo() {
        runner.withBean(MetadataOwnerAuthorizationPort.class, () -> authority).run(context -> {
            assertThat(context).hasNotFailed().hasSingleBean(OwnedMetadataChangeService.class);
            verifyNoInteractions(history, authority);
        });
    }
}
