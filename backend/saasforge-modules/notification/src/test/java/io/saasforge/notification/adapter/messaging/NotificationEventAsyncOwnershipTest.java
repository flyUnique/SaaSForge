package io.saasforge.notification.adapter.messaging;

import io.saasforge.event.catalog.DefaultEventCatalog;
import io.saasforge.event.catalog.EventDefinition;
import io.saasforge.event.catalog.EventDefinitionProvider;
import io.saasforge.event.model.EventEnvelope;
import io.saasforge.event.model.StandardEventContext;
import io.saasforge.notification.application.CreateNotificationFromTriggerCommand;
import io.saasforge.notification.application.NotificationApplicationService;
import io.saasforge.notification.application.NotificationTriggerResult;
import io.saasforge.security.AppContext;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class NotificationEventAsyncOwnershipTest {
    @Test
    void synchronousListenerSkipsOnlyExplicitlyOwnedVersionWhileNormalAndDedicatedDelegateStillRoute() {
        var commands = new ArrayList<CreateNotificationFromTriggerCommand>();
        var service = mock(NotificationApplicationService.class);
        when(service.createFromTrigger(any())).thenAnswer(call -> {
            commands.add(call.getArgument(0)); return NotificationTriggerResult.noMatch();
        });
        var catalog = new DefaultEventCatalog(List.of(new EventDefinitionProvider() {
            public String sourceModule() { return "notification"; }
            public String providerId() { return "notification-ownership-test"; }
            public Collection<EventDefinition> definitions() {
                return List.of(new EventDefinition("test.owned", "Owned", "Owned", "notification", "test", 1, true, Map.of()),
                        new EventDefinition("test.normal", "Normal", "Normal", "notification", "test", 1, true, Map.of()));
            }
        }));
        io.saasforge.security.AppContextResolver apps = id -> new AppContext(id, "app-" + id, "App " + id, 1);
        var global = new NotificationEventListener(service, catalog, apps,
                List.of((type, version) -> type.equals("test.owned") && version == 1));
        global.onEvent(envelope("test.owned"));
        assertThat(commands).isEmpty();
        global.onEvent(envelope("test.normal"));
        assertThat(commands).hasSize(1);
        assertThat(commands.getFirst().triggerKey().code()).isEqualTo("test.normal");
        new NotificationEventListener(service, catalog, apps).onEvent(envelope("test.owned"));
        assertThat(commands).hasSize(2);
        assertThat(commands.getLast().triggerKey().code()).isEqualTo("test.owned");
        assertThat(commands.getLast().context().appId()).isEqualTo(10L);
        assertThat(commands.getLast().context().tenantId()).isEqualTo(1L);
    }
    private static EventEnvelope envelope(String type) {
        return new EventEnvelope("event-1", type, 1, "test", "3", Instant.parse("2026-10-23T12:00:00Z"), Map.of(),
                new StandardEventContext(1L, new AppContext(10L, "app-10", "App 10", 1), "trace-1").toEventContext().values());
    }
}
