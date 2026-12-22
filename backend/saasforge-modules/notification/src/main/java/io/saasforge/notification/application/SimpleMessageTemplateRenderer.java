package io.saasforge.notification.application;

import io.saasforge.notification.domain.MessageTemplate;

import java.util.Map;
import java.util.Objects;

public class SimpleMessageTemplateRenderer implements MessageTemplateRenderer {

    @Override
    public RenderedMessage render(MessageTemplate template, Map<String, String> variables) {
        Objects.requireNonNull(template, "template must not be null");
        Map<String, String> safeVariables = variables == null ? Map.of() : variables;
        return new RenderedMessage(
                renderFragment(template.subjectTemplate(), safeVariables),
                renderFragment(template.bodyTemplate(), safeVariables)
        );
    }

    @Override
    public String renderFragment(String template, Map<String, String> variables) {
        if (template == null) {
            return null;
        }
        Map<String, String> safeVariables = variables == null ? Map.of() : variables;
        String rendered = template;
        for (Map.Entry<String, String> entry : safeVariables.entrySet()) {
            rendered = rendered.replace("{{" + entry.getKey() + "}}", entry.getValue());
        }
        return rendered;
    }
}
