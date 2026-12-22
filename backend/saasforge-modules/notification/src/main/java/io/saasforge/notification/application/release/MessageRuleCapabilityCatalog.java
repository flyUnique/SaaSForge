package io.saasforge.notification.application.release;

import io.saasforge.event.action.ActionCatalog;
import io.saasforge.event.action.ActionOutcome;
import io.saasforge.event.catalog.EventCatalog;
import io.saasforge.event.catalog.EventFieldDefinition;
import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import io.saasforge.metadatarelease.core.model.CapabilityRequirement;
import io.saasforge.notification.application.context.NotificationContextEnricherCatalog;
import io.saasforge.notification.application.recipient.MessageRecipientStrategyCatalog;
import io.saasforge.notification.application.recipient.bizref.BizReferenceRecipientLookupCatalog;
import io.saasforge.notification.application.templateroute.MessageTemplateRouteStrategyCatalog;
import io.saasforge.notification.domain.MessageTriggerKey;
import io.saasforge.notification.domain.MessageTriggerKind;
import io.saasforge.notification.port.MessageRulePortableExtensionPort;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Reads registered native contracts; compatibility does not assert recipient health or external send success. */
public final class MessageRuleCapabilityCatalog {
    private final EventCatalog events;
    private final ActionCatalog actions;
    private final MessageRecipientStrategyCatalog recipients;
    private final MessageTemplateRouteStrategyCatalog routes;
    private final NotificationContextEnricherCatalog enrichers;
    private final BizReferenceRecipientLookupCatalog lookups;
    private final Map<String, MessageRulePortableExtensionPort> portableExtensions;
    private final PortableArtifactJson json = new PortableArtifactJson();
    public MessageRuleCapabilityCatalog(EventCatalog events, ActionCatalog actions, MessageRecipientStrategyCatalog recipients,
            MessageTemplateRouteStrategyCatalog routes, NotificationContextEnricherCatalog enrichers, BizReferenceRecipientLookupCatalog lookups,
            List<MessageRulePortableExtensionPort> extensions) {
        this.events = Objects.requireNonNull(events); this.actions = Objects.requireNonNull(actions); this.recipients = Objects.requireNonNull(recipients);
        this.routes = Objects.requireNonNull(routes); this.enrichers = Objects.requireNonNull(enrichers); this.lookups = Objects.requireNonNull(lookups);
        var indexed = new LinkedHashMap<String, MessageRulePortableExtensionPort>();
        for (var extension : extensions) {
            new CapabilityRequirement("NOTIFICATION_PORTABLE_EXTENSION", extension.category() + ":" + extension.code(), extension.contractVersion(), extension.contractDigest());
            if (indexed.putIfAbsent(extension.category() + ":" + extension.code(), extension) != null) throw missing();
        }
        portableExtensions = Map.copyOf(indexed);
    }
    public List<CapabilityRequirement> require(MessageTriggerKey trigger, MessageRulePortableContent.Portable content) {
        var requirements = new ArrayList<CapabilityRequirement>();
        if (trigger.kind() == MessageTriggerKind.EVENT) {
            var definition = events.find(trigger.code(), trigger.schemaVersion()).filter(value -> value.notificationTriggerable()
                    && value.eventType().equals(trigger.code()) && value.schemaVersion() == trigger.schemaVersion()).orElseThrow(MessageRuleCapabilityCatalog::missing);
            requirements.add(capability("NOTIFICATION_EVENT", trigger.code(), Integer.toString(trigger.schemaVersion()),
                    Map.of("aggregateType", definition.aggregateType(), "fields", fields(definition.fields()))));
        } else {
            var definition = actions.find(trigger.code(), ActionOutcome.valueOf(trigger.outcome()), trigger.schemaVersion())
                    .filter(value -> value.notificationTriggerable() && value.actionCode().equals(trigger.code()) && value.schemaVersion() == trigger.schemaVersion())
                    .orElseThrow(MessageRuleCapabilityCatalog::missing);
            requirements.add(capability("NOTIFICATION_ACTION", trigger.code(), Integer.toString(trigger.schemaVersion()),
                    Map.of("outcome", definition.outcome(), "fields", fields(definition.fields()))));
        }
        for (var use : content.extensions()) {
            Object facts = switch (use.category()) {
                case "RECIPIENT" -> {
                    var definition = recipients.requireDefinition(use.code());
                    yield Map.of("supportedChannels", definition.supportedChannels(), "defaultChannels", definition.defaultChannels(),
                            "configSchema", definition.configSchema(), "requiresBizReference", definition.requiresBizReference(), "applicableTriggers", definition.applicableTriggers());
                }
                case "TEMPLATE_ROUTE" -> {
                    var definition = routes.requireDefinition(use.code());
                    yield Map.of("supportedChannels", definition.supportedChannels(), "defaultConfigPayload", definition.defaultConfigPayload());
                }
                case "CONTEXT_ENRICHER" -> {
                    var definition = enrichers.definitions().stream().filter(value -> value.enricherType().equals(use.code())).findFirst().orElseThrow(MessageRuleCapabilityCatalog::missing);
                    yield Map.of("applicableTriggerCodes", definition.applicableTriggerCodes(), "requiredFields", definition.requiredFields(), "variables", definition.variables().stream()
                            .map(variable -> Map.of("variableName", variable.variableName(), "fieldType", variable.fieldType(), "required", variable.required())).toList());
                }
                case "BIZ_LOOKUP" -> {
                    var definition = lookups.find(use.code()).orElseThrow(MessageRuleCapabilityCatalog::missing).definition();
                    yield Map.of("supportedBizTypes", definition.supportedBizTypes(), "fields", definition.fields().stream().map(field -> Map.of(
                            "fieldKey", field.fieldKey(), "recipientType", field.recipientType(), "supportedChannels", field.supportedChannels(), "required", field.required())).toList());
                }
                default -> throw missing();
            };
            requirements.add(capability("NOTIFICATION_" + use.category(), use.code(), "1", facts));
            var extension = portableExtensions.get(use.category() + ":" + use.code());
            if (extension != null) requirements.add(new CapabilityRequirement("NOTIFICATION_PORTABLE_EXTENSION", use.category() + ":" + use.code(), extension.contractVersion(), extension.contractDigest()));
        }
        return requirements.stream().sorted(Comparator.comparing(CapabilityRequirement::kind).thenComparing(CapabilityRequirement::code)).toList();
    }
    private CapabilityRequirement capability(String kind, String code, String version, Object facts) {
        return new CapabilityRequirement(kind, code, version, json.digestValue(facts));
    }
    private static Map<String, Object> fields(Map<String, EventFieldDefinition> fields) {
        var facts = new LinkedHashMap<String, Object>();
        fields.forEach((name, field) -> facts.put(name, Map.of("fieldType", field.fieldType(), "required", field.required(),
                "conditionAllowed", field.conditionAllowed(), "templateAllowed", field.templateAllowed(), "sensitive", field.sensitive())));
        return facts;
    }
    private static IllegalArgumentException missing() { return new IllegalArgumentException("MESSAGE_RULE_NATIVE_CAPABILITY_UNAVAILABLE"); }
}
