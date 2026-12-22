package io.saasforge.fileparsing.autoconfigure;

import io.saasforge.asynctask.core.AsyncJobService;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.asynctask.port.AsyncJobTrigger;
import io.saasforge.event.autoconfigure.EventRuntimeAutoConfiguration;
import io.saasforge.event.catalog.EventCatalog;
import io.saasforge.event.catalog.EventDefinitionProvider;
import io.saasforge.event.listener.DomainEventListener;
import io.saasforge.fileparsing.adapter.delivery.FileParseHttpDeliveryJobHandler;
import io.saasforge.fileparsing.application.delivery.FileParseDeliveryCredentials;
import io.saasforge.fileparsing.application.delivery.FileParseDeliverySubscriptionRegistry;
import java.util.List;
import io.saasforge.fileparsing.port.FileParseCompletionPublisher;
import io.saasforge.security.AppContext;
import io.saasforge.security.AppContextResolver;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import java.time.Clock;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class FileParsingDeliveryAutoConfigurationTest {
    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(EventRuntimeAutoConfiguration.class, FileParsingDeliveryAutoConfiguration.class))
            .withBean(ObjectMapper.class, JsonMapper::new)
            .withBean(AppContextResolver.class, () -> id -> new AppContext(id, "app-" + id, "App " + id, 1))
            .withBean(AsyncJobService.class, () -> new AsyncJobService(mock(AsyncJobRepository.class),
                    new AtomicLong(100)::incrementAndGet, Clock.systemUTC(), AsyncJobTrigger.scheduled()));
    @Test
    void registersCompletionEventsWithoutAnInstalledDeliveryOwner() {
        runner.run(context -> {
            assertThat(context).hasNotFailed().hasSingleBean(FileParseCompletionPublisher.class)
                    .doesNotHaveBean(FileParseDeliverySubscriptionRegistry.class)
                    .doesNotHaveBean(FileParseHttpDeliveryJobHandler.class);
            assertThat(context.getBeansOfType(DomainEventListener.class)).isEmpty();
            var definitions = context.getBeansOfType(EventDefinitionProvider.class).values().stream()
                    .flatMap(provider -> provider.definitions().stream()).toList();
            assertThat(definitions).hasSize(3).allSatisfy(definition -> {
                assertThat(definition.schemaVersion()).isEqualTo(1);
                assertThat(definition.notificationTriggerable()).isTrue();
                assertThat(definition.fields()).doesNotContainKeys("candidate", "endpoint", "credential");
            });
            assertThat(context).hasSingleBean(EventCatalog.class);
        });
    }

    @Test
    void assemblesManagedListenersAndHandlerWithInstalledDeliveryOwner() {
        runner.withBean(FileParseDeliverySubscriptionRegistry.class, () -> (app, tenant) -> List.of())
                .withBean(FileParseDeliveryCredentials.class, () -> mock(FileParseDeliveryCredentials.class))
                .run(context -> {
                    assertThat(context).hasNotFailed().hasSingleBean(FileParseHttpDeliveryJobHandler.class);
                    assertThat(context.getBeansOfType(DomainEventListener.class)).hasSize(3);
                });
    }
}
