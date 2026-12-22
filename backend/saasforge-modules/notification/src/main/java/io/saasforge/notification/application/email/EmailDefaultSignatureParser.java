package io.saasforge.notification.application.email;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.notification.application.NotificationException;
import io.saasforge.error.ErrorType;

import java.util.ArrayList;
import java.util.List;

/** Shared native account signature decoder used by rendering and file execution checks. */
public final class EmailDefaultSignatureParser {
    private static final ObjectMapper JSON = JsonContractSupport.strictMapper();
    private EmailDefaultSignatureParser() { }
    public static EmailDefaultSignature parse(String configPayload) {
        try {
            JsonNode root = JSON.readTree(configPayload == null || configPayload.isBlank() ? "{}" : configPayload);
            if (root == null || !root.isObject()) throw invalid("email default signature config must be an object");
            return parseNode(root.get("defaultSignature"));
        } catch (JacksonException exception) {
            throw invalid("email default signature config is invalid");
        }
    }

    public static EmailDefaultSignature parseNode(JsonNode node) {
        if (node == null || node.isNull()) return EmailDefaultSignature.empty();
        if (!node.isObject()) throw invalid("defaultSignature must be an object");
        return new EmailDefaultSignature(optionalText(node.get("textTemplate")), optionalText(node.get("htmlTemplate")), inlineImages(node.get("inlineImages")));
    }

    private static List<EmailInlineImageRule> inlineImages(JsonNode node) {
        if (node == null || node.isNull()) {
            return List.of();
        }
        if (!node.isArray()) {
            throw invalid("email default signature inlineImages config is invalid");
        }
        List<EmailInlineImageRule> inlineImages = new ArrayList<>();
        for (JsonNode item : node) {
            if (item == null || !item.isObject()) {
                throw invalid("email default signature inlineImage config is invalid");
            }
            String cid = optionalText(item.get("cid"));
            String fileCode = optionalText(item.get("fileCode"));
            if (cid == null || fileCode == null) {
                throw invalid("email default signature inlineImage config is invalid");
            }
            inlineImages.add(new EmailInlineImageRule(cid, fileCode));
        }
        return List.copyOf(inlineImages);
    }

    private static String optionalText(JsonNode node) {
        if (node == null || node.isNull()) {
            return null;
        }
        if (!node.isTextual()) {
            throw invalid("email default signature field must be text");
        }
        return blankToNull(node.textValue());
    }


    private static String blankToNull(String value) { return value == null || value.isBlank() ? null : value; }
    private static NotificationException invalid(String message) {
        return new NotificationException(ErrorType.BAD_REQUEST, "EMAIL_SIGNATURE_REQUIRED", message);
    }
}
