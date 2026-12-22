package io.saasforge.notification.application;

import io.saasforge.notification.domain.MessageChannel;
import io.saasforge.notification.domain.MessageContentFormat;
import io.saasforge.notification.domain.MessageTemplate;
import io.saasforge.notification.domain.MessageType;

/** Explicit published or installation-plan content, without a fabricated template/version identity. */
@FunctionalInterface
public interface MessageRuleTemplateLookup {
    Content require(String templateCode, MessageChannel channel);
    record Content(MessageType messageType, MessageContentFormat contentFormat, String subjectTemplate,
                   String bodyTemplate, String variablesSchema) {
        public static Content of(MessageTemplate template) {
            return new Content(template.messageType(), template.contentFormat(), template.subjectTemplate(), template.bodyTemplate(), template.variablesSchema());
        }
    }
}
