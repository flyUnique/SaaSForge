package io.saasforge.notification.application.email;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.error.ErrorType;
import io.saasforge.notification.application.NotificationException;
import io.saasforge.notification.application.TemplateVariableDefinition;
import io.saasforge.notification.application.TemplateVariableSchemaParser;
import io.saasforge.notification.domain.MessageTemplate;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class EmailTemplateConfigurationParser {

    private static final String ERROR_CODE = "EMAIL_TEMPLATE_CONFIG_INVALID";
    private static final int MAX_ATTACHMENT_COUNT = 10;
    private static final int MAX_INLINE_IMAGE_COUNT = 5;
    private static final Pattern PLACEHOLDER = Pattern.compile("\\{\\{([^{}]+)}}");
    private static final Pattern INLINE_IMAGE_CID = Pattern.compile("[A-Za-z0-9._-]{1,80}");
    private static final ObjectMapper JSON = io.saasforge.common.json.JsonContractSupport.strictMapper();

    private final TemplateVariableSchemaParser variableSchemaParser;

    public EmailTemplateConfigurationParser() {
        this(new TemplateVariableSchemaParser());
    }

    public EmailTemplateConfigurationParser(TemplateVariableSchemaParser variableSchemaParser) {
        this.variableSchemaParser = Objects.requireNonNull(
                variableSchemaParser,
                "variableSchemaParser must not be null"
        );
    }

    public EmailTemplateConfiguration parse(MessageTemplate template) {
        Objects.requireNonNull(template, "template must not be null");
        return parse(template.configPayload(), template.variablesSchema());
    }

    public EmailTemplateConfiguration parse(String configPayload, String variablesSchema) {
        JsonNode root = readObject(configPayload, "configPayload must be a JSON object");
        JsonNode email = root.get("email");
        if (email == null || email.isNull()) {
            return EmailTemplateConfiguration.empty();
        }
        if (!email.isObject()) {
            throw invalid("email config must be an object");
        }
        if (email.has("contentType")) throw invalid("email.contentType is unsupported; use template contentFormat");
        requireFields(email, Set.of("signature", "inlineImages", "attachments"), "email");
        Map<String, TemplateVariableDefinition> variables = variableSchemaParser.parse(variablesSchema);
        return new EmailTemplateConfiguration(
                parseSignature(email.get("signature"), variables),
                parseInlineImages(email.get("inlineImages"), "email inlineImage"),
                parseAttachments(email.get("attachments"), variables)
        );
    }

    private static JsonNode readObject(String payload, String message) {
        try {
            JsonNode root = JSON.readTree(payload);
            if (root == null || !root.isObject()) {
                throw invalid(message);
            }
            return root;
        } catch (JacksonException exception) {
            throw invalid(message);
        }
    }

    private static EmailSignatureConfiguration parseSignature(
            JsonNode node,
            Map<String, TemplateVariableDefinition> variables
    ) {
        if (node == null || node.isNull()) {
            return EmailSignatureConfiguration.none();
        }
        if (!node.isObject()) {
            throw invalid("email.signature must be an object");
        }
        requireFields(node, Set.of("mode", "contentTemplate", "inlineImages"), "email.signature");
        EmailSignatureMode mode = node.has("mode")
                ? parseEnum(node.get("mode"), EmailSignatureMode.class, "email.signature.mode is invalid")
                : EmailSignatureMode.NONE;
        String contentTemplate = optionalText(node.get("contentTemplate"), "email.signature.contentTemplate is invalid");
        if (mode == EmailSignatureMode.TEMPLATE_CUSTOM) {
            if (isBlank(contentTemplate)) {
                throw invalid("custom email signature content is required");
            }
            validatePlaceholders(contentTemplate, variables, "email signature placeholder is not declared: ");
            return new EmailSignatureConfiguration(
                    mode,
                    contentTemplate,
                    parseInlineImages(node.get("inlineImages"), "email signature inlineImage")
            );
        }
        var images = parseInlineImages(node.get("inlineImages"), "email signature inlineImage");
        if (contentTemplate != null || !images.isEmpty()) throw invalid("Only TEMPLATE_CUSTOM accepts signature content and images");
        return new EmailSignatureConfiguration(mode, null, List.of());
    }

    private static List<EmailInlineImageRule> parseInlineImages(JsonNode node, String label) {
        if (node == null || node.isNull()) {
            return List.of();
        }
        if (!node.isArray()) {
            throw invalid(label + "s must be an array");
        }
        if (node.size() > MAX_INLINE_IMAGE_COUNT) {
            throw invalid(label + "s exceed maximum count");
        }
        List<EmailInlineImageRule> inlineImages = new ArrayList<>();
        Set<String> seenCids = new HashSet<>();
        for (JsonNode item : node) {
            if (item == null || !item.isObject()) {
                throw invalid(label + " must be an object");
            }
            requireFields(item, Set.of("cid", "fileCode"), label);
            String cid = requiredText(item.get("cid"), label + " cid is required");
            String fileCode = requiredText(item.get("fileCode"), label + " fileCode is required");
            validateCid(cid, seenCids, label);
            inlineImages.add(new EmailInlineImageRule(cid, fileCode));
        }
        return List.copyOf(inlineImages);
    }

    private static void validateCid(String cid, Set<String> seenCids, String label) {
        if (!INLINE_IMAGE_CID.matcher(cid).matches()) {
            throw invalid(label + " cid is invalid");
        }
        if (!seenCids.add(cid)) {
            throw invalid(label + " cid is duplicated");
        }
    }

    private static List<EmailAttachmentRule> parseAttachments(
            JsonNode node,
            Map<String, TemplateVariableDefinition> variables
    ) {
        if (node == null || node.isNull()) {
            return List.of();
        }
        if (!node.isArray()) {
            throw invalid("email.attachments must be an array");
        }
        if (node.size() > MAX_ATTACHMENT_COUNT) {
            throw invalid("email attachments exceed maximum count");
        }
        List<EmailAttachmentRule> attachments = new ArrayList<>();
        for (JsonNode attachment : node) {
            attachments.add(parseAttachment(attachment, variables));
        }
        return attachments;
    }

    private static EmailAttachmentRule parseAttachment(
            JsonNode node,
            Map<String, TemplateVariableDefinition> variables
    ) {
        if (node == null || !node.isObject()) {
            throw invalid("email attachment must be an object");
        }
        requireFields(node, Set.of("source", "fileCode", "variableName", "displayName", "required", "binding"), "email attachment");
        EmailAttachmentSource source = parseEnum(
                node.get("source"),
                EmailAttachmentSource.class,
                "email attachment source is invalid"
        );
        String fileCode = optionalText(node.get("fileCode"), "email attachment fileCode is invalid");
        String variableName = optionalText(node.get("variableName"), "email attachment variableName is invalid");
        String displayName = optionalText(node.get("displayName"), "email attachment displayName is invalid");
        boolean required = optionalBoolean(node.get("required"), true, "email attachment required flag is invalid");
        validateDisplayName(displayName);
        EmailAttachmentBindingRule binding = parseBinding(node.get("binding"));
        if (source == EmailAttachmentSource.STATIC_FILE) {
            if (variableName != null || binding != null) throw invalid("Static email attachment cannot declare context variables or binding");
            if (isBlank(fileCode)) {
                throw invalid("static email attachment fileCode is required");
            }
            return new EmailAttachmentRule(source, fileCode, null, displayName, required, binding);
        }
        if (fileCode != null) throw invalid("Context email attachment cannot declare a static fileCode");
        if (isBlank(variableName)) {
            throw invalid("context email attachment variableName is required");
        }
        if (!variables.containsKey(variableName)) {
            throw invalid("context email attachment variable is not declared: " + variableName);
        }
        if (binding == null) {
            throw invalid("context email attachment binding is required");
        }
        return new EmailAttachmentRule(source, null, variableName, displayName, required, binding);
    }

    private static EmailAttachmentBindingRule parseBinding(JsonNode node) {
        if (node == null || node.isNull()) {
            return null;
        }
        if (!node.isObject()) {
            throw invalid("email attachment binding must be an object");
        }
        requireFields(node, Set.of("bizTypeField", "bizIdField", "bizRole"), "email attachment binding");
        String bizTypeField = requiredText(node.get("bizTypeField"), "email attachment binding.bizTypeField is required");
        String bizIdField = requiredText(node.get("bizIdField"), "email attachment binding.bizIdField is required");
        String bizRole = requiredText(node.get("bizRole"), "email attachment binding.bizRole is required");
        return new EmailAttachmentBindingRule(bizTypeField, bizIdField, bizRole);
    }

    private static void requireFields(JsonNode node, Set<String> allowed, String label) {
        var names = node.propertyNames().iterator();
        while (names.hasNext()) if (!allowed.contains(names.next())) throw invalid(label + " contains an unsupported field");
    }

    private static <E extends Enum<E>> E parseEnum(JsonNode node, Class<E> type, String message) {
        String value = requiredText(node, message);
        try {
            return Enum.valueOf(type, value.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException exception) {
            throw invalid(message);
        }
    }

    private static String requiredText(JsonNode node, String message) {
        String value = optionalText(node, message);
        if (isBlank(value)) {
            throw invalid(message);
        }
        return value;
    }

    private static String optionalText(JsonNode node, String message) {
        if (node == null || node.isNull()) {
            return null;
        }
        if (!node.isTextual()) {
            throw invalid(message);
        }
        return node.textValue();
    }

    private static boolean optionalBoolean(JsonNode node, boolean defaultValue, String message) {
        if (node == null || node.isNull()) {
            return defaultValue;
        }
        if (!node.isBoolean()) {
            throw invalid(message);
        }
        return node.booleanValue();
    }

    private static void validatePlaceholders(
            String content,
            Map<String, TemplateVariableDefinition> variables,
            String messagePrefix
    ) {
        Matcher matcher = PLACEHOLDER.matcher(content);
        while (matcher.find()) {
            String variableName = matcher.group(1);
            if (!variables.containsKey(variableName)) {
                throw invalid(messagePrefix + variableName);
            }
        }
    }

    private static void validateDisplayName(String displayName) {
        if (displayName == null) {
            return;
        }
        boolean hasControlCharacter = displayName.codePoints().anyMatch(Character::isISOControl);
        if (hasControlCharacter) {
            throw invalid("email attachment displayName contains control characters");
        }
    }

    private static NotificationException invalid(String message) {
        return new NotificationException(ErrorType.BAD_REQUEST, ERROR_CODE, message);
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
