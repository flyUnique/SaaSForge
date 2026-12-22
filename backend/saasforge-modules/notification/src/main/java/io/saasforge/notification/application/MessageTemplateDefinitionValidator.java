package io.saasforge.notification.application;

import io.saasforge.notification.application.email.EmailTemplateConfigurationParser;
import io.saasforge.notification.domain.MessageTemplateDefinition;
import java.util.Objects;

/** Shared pure validation for authoring and owned installation content. */
public final class MessageTemplateDefinitionValidator {
    private final TemplateVariableSchemaParser variables;
    private final EmailTemplateConfigurationParser email;
    public MessageTemplateDefinitionValidator(TemplateVariableSchemaParser variables, EmailTemplateConfigurationParser email) {
        this.variables = Objects.requireNonNull(variables); this.email = Objects.requireNonNull(email);
    }
    public void validate(MessageTemplateDefinition definition) {
        var schema = variables.parse(definition.variablesSchema());
        MessageTemplatePlaceholderValidator.validate(definition.subjectTemplate(), schema);
        MessageTemplatePlaceholderValidator.validate(definition.bodyTemplate(), schema);
        MessageTemplateConfigNormalizer.validateChannels(definition.configPayload(), definition.channels(), definition.providerTemplateId());
        email.parse(definition.configPayload(), definition.variablesSchema());
    }
}
