package io.saasforge.notification.application.email;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;
import io.saasforge.error.ErrorType;
import io.saasforge.notification.application.NotificationException;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public class EmailChannelPayloadCodec {

    private static final String ERROR_CODE = "EMAIL_CHANNEL_PAYLOAD_INVALID";
    private static final ObjectMapper JSON = new tools.jackson.databind.json.JsonMapper();

    public String encode(EmailChannelPayloadSnapshot snapshot) {
        EmailChannelPayloadSnapshot safeSnapshot = snapshot == null
                ? EmailChannelPayloadSnapshot.empty()
                : snapshot;
        ObjectNode root = JSON.createObjectNode();
        root.put("version", safeSnapshot.version() <= 0 ? 1 : safeSnapshot.version());
        ObjectNode email = root.putObject("email");
        putNullable(email, "contentType", safeSnapshot.contentType() == null ? null : safeSnapshot.contentType().name());
        email.put("signatureMode", safeSnapshot.signatureMode().name());
        putNullable(email, "channelAccountId", safeSnapshot.channelAccountId() == null
                ? null
                : String.valueOf(safeSnapshot.channelAccountId()));
        ArrayNode inlineImages = email.putArray("inlineImages");
        for (EmailInlineImageSnapshot inlineImage : safeSnapshot.inlineImages()) {
            ObjectNode node = inlineImages.addObject();
            putNullable(node, "cid", inlineImage.cid());
            putNullable(node, "fileCode", inlineImage.fileCode());
            putNullable(node, "filename", inlineImage.filename());
            putNullable(node, "contentType", inlineImage.contentType());
            if (inlineImage.sizeBytes() == null) {
                node.putNull("sizeBytes");
            } else {
                node.put("sizeBytes", inlineImage.sizeBytes());
            }
            putNullable(node, "checksumSha256", inlineImage.checksumSha256());
            putNullable(node, "bizType", inlineImage.bizType());
            putNullable(node, "bizId", inlineImage.bizId());
            putNullable(node, "bizRole", inlineImage.bizRole());
        }
        ArrayNode attachments = email.putArray("attachments");
        for (EmailAttachmentSnapshot attachment : safeSnapshot.attachments()) {
            ObjectNode node = attachments.addObject();
            putNullable(node, "source", attachment.source());
            putNullable(node, "fileCode", attachment.fileCode());
            putNullable(node, "filename", attachment.filename());
            putNullable(node, "contentType", attachment.contentType());
            if (attachment.sizeBytes() == null) {
                node.putNull("sizeBytes");
            } else {
                node.put("sizeBytes", attachment.sizeBytes());
            }
            putNullable(node, "checksumSha256", attachment.checksumSha256());
            node.put("required", attachment.required());
            putNullable(node, "bizType", attachment.bizType());
            putNullable(node, "bizId", attachment.bizId());
            putNullable(node, "bizRole", attachment.bizRole());
            putNullable(node, "resolutionStatus", attachment.resolutionStatus());
            putNullable(node, "errorCode", attachment.errorCode());
        }
        try {
            return JSON.writeValueAsString(root);
        } catch (JacksonException exception) {
            throw invalid("email channel payload cannot be encoded");
        }
    }

    public EmailChannelPayloadSnapshot decode(String payload) {
        try {
            JsonNode root = JSON.readTree(payload == null || payload.isBlank() ? "{}" : payload);
            if (root == null || !root.isObject()) {
                throw invalid("email channel payload must be a JSON object");
            }
            JsonNode email = root.get("email");
            if (email == null || email.isNull()) {
                return EmailChannelPayloadSnapshot.empty();
            }
            if (!email.isObject()) {
                throw invalid("email channel payload email field must be an object");
            }
            return new EmailChannelPayloadSnapshot(
                    positiveInt(root.get("version"), 1),
                    nullableEnum(email.get("contentType"), EmailContentType.class),
                    nullableEnum(email.get("signatureMode"), EmailSignatureMode.class),
                    nullableLong(email.get("channelAccountId")),
                    inlineImages(email.get("inlineImages")),
                    attachments(email.get("attachments"))
            );
        } catch (JacksonException exception) {
            throw invalid("email channel payload is invalid JSON");
        }
    }

    private static List<EmailInlineImageSnapshot> inlineImages(JsonNode node) {
        if (node == null || node.isNull()) {
            return List.of();
        }
        if (!node.isArray()) {
            throw invalid("email inlineImages must be an array");
        }
        List<EmailInlineImageSnapshot> inlineImages = new ArrayList<>();
        for (JsonNode inlineImage : node) {
            if (inlineImage == null || !inlineImage.isObject()) {
                throw invalid("email inlineImage snapshot must be an object");
            }
            inlineImages.add(new EmailInlineImageSnapshot(
                    optionalText(inlineImage.get("cid")),
                    optionalText(inlineImage.get("fileCode")),
                    optionalText(inlineImage.get("filename")),
                    optionalText(inlineImage.get("contentType")),
                    nullableLong(inlineImage.get("sizeBytes")),
                    optionalText(inlineImage.get("checksumSha256")),
                    optionalText(inlineImage.get("bizType")),
                    optionalText(inlineImage.get("bizId")),
                    optionalText(inlineImage.get("bizRole"))
            ));
        }
        return List.copyOf(inlineImages);
    }

    private static List<EmailAttachmentSnapshot> attachments(JsonNode node) {
        if (node == null || node.isNull()) {
            return List.of();
        }
        if (!node.isArray()) {
            throw invalid("email attachments must be an array");
        }
        List<EmailAttachmentSnapshot> attachments = new ArrayList<>();
        for (JsonNode attachment : node) {
            if (attachment == null || !attachment.isObject()) {
                throw invalid("email attachment snapshot must be an object");
            }
            attachments.add(new EmailAttachmentSnapshot(
                    optionalText(attachment.get("source")),
                    optionalText(attachment.get("fileCode")),
                    optionalText(attachment.get("filename")),
                    optionalText(attachment.get("contentType")),
                    nullableLong(attachment.get("sizeBytes")),
                    optionalText(attachment.get("checksumSha256")),
                    optionalBoolean(attachment.get("required"), true),
                    optionalText(attachment.get("bizType")),
                    optionalText(attachment.get("bizId")),
                    optionalText(attachment.get("bizRole")),
                    optionalText(attachment.get("resolutionStatus")),
                    optionalText(attachment.get("errorCode"))
            ));
        }
        return List.copyOf(attachments);
    }

    private static int positiveInt(JsonNode node, int defaultValue) {
        if (node == null || node.isNull()) {
            return defaultValue;
        }
        if (!node.canConvertToInt() || node.intValue() <= 0) {
            throw invalid("version must be positive");
        }
        return node.intValue();
    }

    private static <E extends Enum<E>> E nullableEnum(JsonNode node, Class<E> enumType) {
        String value = optionalText(node);
        if (value == null) {
            return null;
        }
        try {
            return Enum.valueOf(enumType, value.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException exception) {
            throw invalid("enum value is invalid: " + value);
        }
    }

    private static Long nullableLong(JsonNode node) {
        if (node == null || node.isNull()) {
            return null;
        }
        if (node.isTextual()) {
            try {
                return Long.parseLong(node.textValue());
            } catch (NumberFormatException exception) {
                throw invalid("long value is invalid");
            }
        }
        if (!node.canConvertToLong()) {
            throw invalid("long value is invalid");
        }
        return node.longValue();
    }

    private static String optionalText(JsonNode node) {
        if (node == null || node.isNull()) {
            return null;
        }
        if (!node.isTextual()) {
            throw invalid("text value is invalid");
        }
        return node.textValue();
    }

    private static boolean optionalBoolean(JsonNode node, boolean defaultValue) {
        if (node == null || node.isNull()) {
            return defaultValue;
        }
        if (!node.isBoolean()) {
            throw invalid("boolean value is invalid");
        }
        return node.booleanValue();
    }

    private static void putNullable(ObjectNode node, String fieldName, String value) {
        if (value == null) {
            node.putNull(fieldName);
            return;
        }
        node.put(fieldName, value);
    }

    private static NotificationException invalid(String message) {
        return new NotificationException(ErrorType.BAD_REQUEST, ERROR_CODE, message);
    }
}
