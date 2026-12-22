package io.saasforge.notification.application.recipient;

import io.saasforge.error.ErrorType;
import io.saasforge.notification.application.NotificationException;
import io.saasforge.notification.domain.MessageChannel;
import io.saasforge.notification.domain.RecipientType;
import io.saasforge.notification.port.MessageRecipientStrategyResolverPort;

import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

public final class TriggerFieldRecipientStrategyResolver implements MessageRecipientStrategyResolverPort {

    public static final String STRATEGY_TYPE = "TRIGGER_FIELD_RECIPIENT";
    private static final Pattern FIELD_NAME = Pattern.compile("[A-Za-z][A-Za-z0-9_]{0,63}");
    private static final String RECIPIENT_TYPE_FIELD = "recipientType";
    private static final String RECIPIENT_ID_FIELD = "recipientIdField";
    private static final String RECIPIENT_ADDRESS_HASH_FIELD = "recipientAddressHashField";
    private static final String RECIPIENT_ADDRESS_MASK_FIELD = "recipientAddressMaskField";
    private static final String DIRECT_ADDRESS_ALLOWED_FIELD = "directAddressAllowed";

    private static final MessageRecipientStrategyDefinition DEFINITION = new MessageRecipientStrategyDefinition(
            STRATEGY_TYPE,
            "触发字段收件人",
            "从事件或动作变量字段读取收件人 ID",
            "notification",
            List.of(MessageChannel.INBOX, MessageChannel.EMAIL, MessageChannel.SMS, MessageChannel.DINGTALK, MessageChannel.HTTP_CALLBACK),
            List.of(MessageChannel.INBOX, MessageChannel.EMAIL, MessageChannel.SMS, MessageChannel.DINGTALK, MessageChannel.HTTP_CALLBACK),
            configSchema(),
            false,
            Map.of(),
            Map.of("editor", STRATEGY_TYPE),
            List.of(),
            List.of(),
            List.of(
                    "只能引用后端触发目录声明的低敏可信字段",
                    "邮箱和短信默认走通道解析器；只有字段本身是明文地址时才开启 directAddressAllowed"
            )
    );

    @Override
    public MessageRecipientStrategyDefinition definition() {
        return DEFINITION;
    }

    @Override
    public void validateConfigPayload(RecipientStrategyBinding binding) {
        RecipientType recipientType = recipientType(binding.configPayload().get(RECIPIENT_TYPE_FIELD));
        fieldName(binding.configPayload().get(RECIPIENT_ID_FIELD), RECIPIENT_ID_FIELD);
        optionalFieldName(binding.configPayload().get(RECIPIENT_ADDRESS_HASH_FIELD), RECIPIENT_ADDRESS_HASH_FIELD);
        optionalFieldName(binding.configPayload().get(RECIPIENT_ADDRESS_MASK_FIELD), RECIPIENT_ADDRESS_MASK_FIELD);
        boolean directAddressAllowed = directAddressAllowed(recipientType, binding.configPayload());
        if (!isAddressRecipient(recipientType)
                && binding.configPayload().containsKey(DIRECT_ADDRESS_ALLOWED_FIELD)
                && Boolean.TRUE.equals(binding.configPayload().get(DIRECT_ADDRESS_ALLOWED_FIELD))) {
            throw invalid("directAddressAllowed is only supported for email or phone recipients");
        }
        if (!isAddressRecipient(recipientType)
                && (binding.configPayload().containsKey(RECIPIENT_ADDRESS_HASH_FIELD)
                || binding.configPayload().containsKey(RECIPIENT_ADDRESS_MASK_FIELD))) {
            throw invalid("recipient address fields are only supported for email or phone recipients");
        }
        if (binding.configPayload().containsKey(DIRECT_ADDRESS_ALLOWED_FIELD)
                && !(binding.configPayload().get(DIRECT_ADDRESS_ALLOWED_FIELD) instanceof Boolean)) {
            throw invalid("directAddressAllowed must be boolean");
        }
        if (isAddressRecipient(recipientType) && !directAddressAllowed) {
            optionalFieldName(binding.configPayload().get(RECIPIENT_ADDRESS_HASH_FIELD), RECIPIENT_ADDRESS_HASH_FIELD);
        }
        validateChannels(recipientType, binding.channels());
    }

    @Override
    public RecipientStrategyResolution resolve(ResolveMessageRecipientsCommand command) {
        RecipientType recipientType = recipientType(command.configPayload().get(RECIPIENT_TYPE_FIELD));
        String recipientIdField = fieldName(command.configPayload().get(RECIPIENT_ID_FIELD), RECIPIENT_ID_FIELD);
        String recipientId = command.variables().get(recipientIdField);
        if (recipientId == null || recipientId.isBlank()) {
            return resolution(
                    List.of(),
                    command.requestedChannels(),
                    RecipientStrategyResolutionStatus.FAILED,
                    "TRIGGER_FIELD_RECIPIENT_FIELD_MISSING",
                    "trigger recipient field is missing: " + recipientIdField
            );
        }
        boolean directAddressAllowed = directAddressAllowed(recipientType, command.configPayload());
        String addressHash = addressValue(
                command.variables(),
                command.configPayload().get(RECIPIENT_ADDRESS_HASH_FIELD),
                recipientIdField,
                List.of("recipientHash", "addressHash"),
                "Hash",
                "AddressHash"
        );
        String addressMask = addressValue(
                command.variables(),
                command.configPayload().get(RECIPIENT_ADDRESS_MASK_FIELD),
                recipientIdField,
                List.of("recipientMask", "addressMask"),
                "Mask",
                "AddressMask"
        );
        if (isAddressRecipient(recipientType) && !directAddressAllowed && isBlank(addressHash)) {
            return resolution(
                    List.of(),
                    command.requestedChannels(),
                    RecipientStrategyResolutionStatus.FAILED,
                    "TRIGGER_FIELD_RECIPIENT_HASH_FIELD_MISSING",
                    "trigger recipient address hash field is missing for: " + recipientIdField
            );
        }
        List<MessageChannel> channels = compatibleChannels(recipientType, command.requestedChannels());
        if (channels.isEmpty()) {
            return resolution(
                    List.of(),
                    command.requestedChannels(),
                    RecipientStrategyResolutionStatus.EMPTY,
                    null,
                    null
            );
        }
        return resolution(
                List.of(new ResolvedMessageRecipient(
                        recipientType,
                        recipientId.trim(),
                        addressHash,
                        addressMask,
                        channels,
                        STRATEGY_TYPE,
                        directAddressAllowed
                )),
                channels,
                RecipientStrategyResolutionStatus.RESOLVED,
                null,
                null
        );
    }

    private static RecipientStrategyResolution resolution(
            List<ResolvedMessageRecipient> recipients,
            List<MessageChannel> channels,
            RecipientStrategyResolutionStatus status,
            String errorCode,
            String errorMessage
    ) {
        return new RecipientStrategyResolution(
                recipients,
                new RecipientStrategyResolutionSummary(
                        STRATEGY_TYPE,
                        channels,
                        recipients.size(),
                        status,
                        errorCode,
                        errorMessage
                )
        );
    }

    private static void validateChannels(RecipientType recipientType, List<MessageChannel> channels) {
        List<MessageChannel> requested = channels == null || channels.isEmpty()
                ? DEFINITION.defaultChannels()
                : channels;
        if (compatibleChannels(recipientType, requested).isEmpty()) {
            throw invalid("recipient channels are incompatible with recipientType");
        }
    }

    private static List<MessageChannel> compatibleChannels(RecipientType recipientType, List<MessageChannel> channels) {
        List<MessageChannel> allowed = defaultChannels(recipientType);
        return (channels == null ? List.<MessageChannel>of() : channels).stream()
                .filter(allowed::contains)
                .distinct()
                .toList();
    }

    private static List<MessageChannel> defaultChannels(RecipientType recipientType) {
        return switch (recipientType) {
            case SYS_USER, CUSTOMER, EXTERNAL_SUBJECT -> List.of(MessageChannel.INBOX);
            case EMAIL_ADDRESS -> List.of(MessageChannel.EMAIL);
            case PHONE_NUMBER -> List.of(MessageChannel.SMS);
            case DINGTALK_GROUP -> List.of(MessageChannel.DINGTALK);
            case HTTP_CALLBACK_TARGET -> List.of(MessageChannel.HTTP_CALLBACK);
        };
    }

    private static boolean directAddressAllowed(RecipientType recipientType, Map<String, Object> configPayload) {
        return isAddressRecipient(recipientType)
                && Boolean.TRUE.equals(configPayload.get(DIRECT_ADDRESS_ALLOWED_FIELD));
    }

    private static boolean isAddressRecipient(RecipientType recipientType) {
        return recipientType == RecipientType.EMAIL_ADDRESS || recipientType == RecipientType.PHONE_NUMBER;
    }

    private static RecipientType recipientType(Object value) {
        if (!(value instanceof String text) || text.isBlank()) {
            throw invalid("recipientType is required");
        }
        try {
            return RecipientType.valueOf(text);
        } catch (IllegalArgumentException exception) {
            throw invalid("recipientType is invalid");
        }
    }

    private static String fieldName(Object value, String fieldName) {
        if (!(value instanceof String text) || text.isBlank() || !FIELD_NAME.matcher(text).matches()) {
            throw invalid(fieldName + " is invalid");
        }
        return text;
    }

    private static String optionalFieldName(Object value, String fieldName) {
        if (value == null) {
            return null;
        }
        return fieldName(value, fieldName);
    }

    private static String addressValue(
            Map<String, String> variables,
            Object configuredField,
            String recipientIdField,
            List<String> fallbackFields,
            String... inferredSuffixes
    ) {
        String explicitField = optionalFieldName(configuredField, "recipient address field");
        if (explicitField != null) {
            return trimToNull(variables.get(explicitField));
        }
        for (String suffix : inferredSuffixes) {
            String value = trimToNull(variables.get(recipientIdField + suffix));
            if (value != null) {
                return value;
            }
        }
        for (String field : fallbackFields) {
            String value = trimToNull(variables.get(field));
            if (value != null) {
                return value;
            }
        }
        return null;
    }

    private static String trimToNull(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        return value.trim();
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    private static Map<String, Object> configSchema() {
        return Map.of(
                "type", "object",
                "required", List.of(RECIPIENT_TYPE_FIELD, RECIPIENT_ID_FIELD),
                "additionalProperties", false,
                "properties", Map.of(
                        RECIPIENT_TYPE_FIELD, Map.of(
                                "type", "string",
                                "enum", List.of(
                                        "SYS_USER",
                                        "CUSTOMER",
                                        "EXTERNAL_SUBJECT",
                                        "EMAIL_ADDRESS",
                                        "PHONE_NUMBER",
                                        "DINGTALK_GROUP"
                                )
                        ),
                        RECIPIENT_ID_FIELD, Map.of(
                                "type", "string",
                                "pattern", FIELD_NAME.pattern()
                        ),
                        RECIPIENT_ADDRESS_HASH_FIELD, Map.of(
                                "type", "string",
                                "pattern", FIELD_NAME.pattern()
                        ),
                        RECIPIENT_ADDRESS_MASK_FIELD, Map.of(
                                "type", "string",
                                "pattern", FIELD_NAME.pattern()
                        ),
                        DIRECT_ADDRESS_ALLOWED_FIELD, Map.of(
                                "type", "boolean"
                        )
                )
        );
    }

    private static NotificationException invalid(String message) {
        return new NotificationException(ErrorType.BAD_REQUEST, "NOTIFICATION_RECIPIENT_STRATEGY_INVALID", message);
    }
}
