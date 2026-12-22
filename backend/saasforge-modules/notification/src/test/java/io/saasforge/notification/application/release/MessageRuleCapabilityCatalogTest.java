package io.saasforge.notification.application.release;

import io.saasforge.event.action.ActionCatalog;
import io.saasforge.event.catalog.EventCatalog;
import io.saasforge.event.catalog.EventDefinition;
import io.saasforge.notification.adapter.metadata.MessageEventRuleMetadataSchema.Content;
import io.saasforge.notification.application.context.NotificationContextEnricherCatalog;
import io.saasforge.notification.application.recipient.FixedRecipientsStrategyResolver;
import io.saasforge.notification.application.recipient.MessageRecipientStrategyCatalog;
import io.saasforge.notification.application.recipient.bizref.BizReferenceRecipientLookupCatalog;
import io.saasforge.notification.application.templateroute.MessageTemplateRouteStrategyCatalog;
import io.saasforge.notification.domain.MessageTriggerKey;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class MessageRuleCapabilityCatalogTest {
    @Test void capabilitiesPinOnlyCurrentNativeSemanticContractsAndRejectRemovedExtensions() {
        var events = mock(EventCatalog.class); var actions = mock(ActionCatalog.class);
        var nativeEvent = new EventDefinition("generic.changed", "Original label", "Description", "test", "GENERIC", 1, true, Map.of());
        when(events.find("generic.changed", 1)).thenReturn(Optional.of(nativeEvent));
        var catalog = new MessageRuleCapabilityCatalog(events, actions,
                new MessageRecipientStrategyCatalog(List.of(new FixedRecipientsStrategyResolver())),
                new MessageTemplateRouteStrategyCatalog(List.of()), new NotificationContextEnricherCatalog(List.of()),
                new BizReferenceRecipientLookupCatalog(List.of()), List.of());
        var content = new Content("rule", "Rule", MessageTriggerKey.event("generic.changed", 1), 0, "{}",
                "[{\"strategyType\":\"FIXED_RECIPIENTS\",\"configPayload\":{\"recipients\":[]}}]", "[]", "[]", "{}", "{}", null, null, null);
        var portable = new MessageRulePortableContent(List.of()).export(content).content();
        var requirements = catalog.require(content.triggerKey(), portable);
        assertThat(requirements).hasSize(2);
        when(events.find("generic.changed", 1)).thenReturn(Optional.of(new EventDefinition("generic.changed", "New label", "New description", "test", "GENERIC", 1, true, Map.of())));
        assertThat(catalog.require(content.triggerKey(), portable)).isEqualTo(requirements);
        when(events.find("generic.changed", 1)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> catalog.require(content.triggerKey(), portable)).isInstanceOf(IllegalArgumentException.class);
    }
}
