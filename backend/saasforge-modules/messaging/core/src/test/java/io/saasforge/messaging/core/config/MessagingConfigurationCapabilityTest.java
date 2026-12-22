package io.saasforge.messaging.core.config;

import io.saasforge.messaging.core.config.service.MessagingConnectionService;
import io.saasforge.messaging.port.config.MessagingConnectionRepository;
import org.junit.jupiter.api.Test;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

class MessagingConfigurationCapabilityTest {
    @Test void rejectsUnavailableBrokerBeforeEncryptingOrPersistingAnything() {
        var repository = mock(MessagingConnectionRepository.class);
        var service = new MessagingConnectionService(repository, action -> { }, Clock.systemUTC(), () -> 100L,
                new io.saasforge.messaging.adapter.runtime.RegisteredBrokerSettingsValidator(List.of()));
        assertThatThrownBy(() -> service.create(MessagingConfigurationServiceTest.context(11L), io.saasforge.metadata.MetadataOwner.app(11L),
                "jobs", "Jobs", new KafkaConnectionSettings(List.of("fixture:9092"), "PLAINTEXT", "NONE", Duration.ofSeconds(3)), CredentialUpdate.clear()))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("unavailable");
        verifyNoInteractions(repository);
    }
    @Test void revalidatesCapabilitiesWhenSavingAndActivatingAPreviouslyValidRevision() {
        var repository = new MessagingConfigurationServiceTest.MemoryConnections(); var ids = new AtomicLong(1000); var deny = new AtomicBoolean();
        var service = new MessagingConnectionService(repository, action -> { }, Clock.systemUTC(), ids::incrementAndGet,
                settings -> { if (deny.get()) throw new IllegalArgumentException("unsupported TLS configuration"); });
        var owner = io.saasforge.metadata.MetadataOwner.app(11L); var context = MessagingConfigurationServiceTest.context(11L);
        var settings = new KafkaConnectionSettings(List.of("fixture:9092"), "PLAINTEXT", "NONE", Duration.ofSeconds(3));
        var root = service.create(context, owner, "jobs", "Jobs", settings, CredentialUpdate.clear());
        var revision = repository.revisions(owner, root.id(), 1, 1).items().getFirst(); deny.set(true);
        assertThatThrownBy(() -> service.revise(context, owner, root.id(), root.versionNo(), "Jobs", settings, CredentialUpdate.clear()))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("TLS");
        assertThatThrownBy(() -> service.activate(context, owner, root.id(), root.versionNo(), revision.id()))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("TLS");
    }
}
