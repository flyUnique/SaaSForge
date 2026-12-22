package io.saasforge.notification.application;

import io.saasforge.error.ErrorType;
import java.util.Map;
import java.util.regex.Pattern;

public final class MessageTemplatePlaceholderValidator {
    private static final Pattern PLACEHOLDER = Pattern.compile("\\{\\{([^{}]+)}}");
    private MessageTemplatePlaceholderValidator() { }
    public static void validate(String content, Map<String, TemplateVariableDefinition> variables) {
        if (content == null) return;
        var matcher = PLACEHOLDER.matcher(content);
        while (matcher.find()) {
            if (!variables.containsKey(matcher.group(1))) throw new NotificationException(ErrorType.BAD_REQUEST,
                    "NOTIFICATION_TEMPLATE_VARIABLE_INVALID", "template placeholder is not declared: " + matcher.group(1));
        }
    }
}
