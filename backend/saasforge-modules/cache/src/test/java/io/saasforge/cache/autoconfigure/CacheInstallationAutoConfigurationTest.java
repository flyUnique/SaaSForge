package io.saasforge.cache.autoconfigure;

import io.saasforge.cache.application.CachePolicyChangeNotifier;
import io.saasforge.cache.application.CachePolicyInstallationService;
import io.saasforge.cache.core.CacheSceneRegistry;
import io.saasforge.cache.port.CachePolicyGlobalDefaultPort;
import io.saasforge.cache.port.CachePolicyRepository;
import io.saasforge.cache.port.CachePolicyVersionPort;
import io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort;
import io.saasforge.metadatarelease.port.publication.MetadataPublicationHeadRepository;
import java.time.Clock;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

class CacheInstallationAutoConfigurationTest {
    private final CachePolicyRepository repository = mock(CachePolicyRepository.class);
    private final CachePolicyVersionPort versions = mock(CachePolicyVersionPort.class);
    private final MetadataPublicationHeadRepository heads = mock(MetadataPublicationHeadRepository.class);
    private final MetadataOwnerAuthorizationPort ownership = mock(MetadataOwnerAuthorizationPort.class);
    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(CacheInstallationAutoConfiguration.class))
            .withBean(CachePolicyRepository.class, () -> repository)
            .withBean(CachePolicyVersionPort.class, () -> versions)
            .withBean(MetadataPublicationHeadRepository.class, () -> heads)
            .withBean(CacheSceneRegistry.class, () -> new CacheSceneRegistry(List.of()))

            .withBean(Clock.class, Clock::systemUTC)
            .withBean(CachePolicyChangeNotifier.class, () -> new CachePolicyChangeNotifier(() -> { }, () -> { }));

    @Test void registersOneOwnedServiceWithMandatoryAuthorizationAndNoStartupIo() {
        runner.withBean(MetadataOwnerAuthorizationPort.class, () -> ownership).run(context -> {
            assertThat(context).hasNotFailed().hasSingleBean(CachePolicyInstallationService.class)
                    .hasSingleBean(CachePolicyGlobalDefaultPort.class);
            verifyNoInteractions(repository, versions, heads, ownership);
        });
    }
    @Test void missingFreshOwnerAuthorizationBacksOff() {
        runner.run(context -> assertThat(context).hasNotFailed().doesNotHaveBean(CachePolicyInstallationService.class));
    }

}
