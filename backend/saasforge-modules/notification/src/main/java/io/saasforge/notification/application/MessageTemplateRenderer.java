package io.saasforge.notification.application;

import io.saasforge.notification.domain.MessageTemplate;

import java.util.Map;

public interface MessageTemplateRenderer {

    RenderedMessage render(MessageTemplate template, Map<String, String> variables);

    String renderFragment(String template, Map<String, String> variables);
}
