package io.saasforge.notification.application.recipient;

import io.saasforge.error.ErrorType;
import io.saasforge.notification.application.NotificationException;
import io.saasforge.notification.domain.MessageChannel;
import io.saasforge.notification.domain.RecipientType;
import io.saasforge.notification.port.MessageRecipientStrategyResolverPort;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

public final class FixedRecipientsStrategyResolver implements MessageRecipientStrategyResolverPort {

    private static final String STRATEGY_TYPE = "FIXED_RECIPIENTS";
    private static final Pattern ADDRESS_HASH_PATTERN = Pattern.compile("^(sha256:)?[A-Fa-f0-9]{64}$");
    private static final Set<String> RAW_ADDRESS_FIELDS = Set.of(
            "email", "phone", "mobile", "address", "plainAddress", "recipientAddress"
    );
    private static final Set<String> TOP_LEVEL_FIELDS = Set.of("recipients");
    private static final Set<String> RECIPIENT_FIELDS = Set.of(
            "recipientType", "recipientId", "addressHash", "addressMask", "channels"
    );
    private static final MessageRecipientStrategyDefinition DEFINITION = new MessageRecipientStrategyDefinition(
            STRATEGY_TYPE,
            "固定收件人",
            "规则配置中指定的固定收件人",
            "notification",
            List.of(MessageChannel.INBOX, MessageChannel.EMAIL, MessageChannel.SMS, MessageChannel.DINGTALK, MessageChannel.HTTP_CALLBACK),
            List.of(MessageChannel.INBOX),
            configSchema(),
            false,
            Map.of("recipients", List.of()),
            Map.of(
                    "editor", "FIXED_RECIPIENTS",
                    "description", "用于少量固定收件人；内部用户群体请优先使用 IAM_AUDIENCE"
            ),
            List.of(),
            List.of(
                    new RecipientStrategyExample(
                            "固定平台用户",
                            "向一个明确的平台内部用户发送站内信",
                            Map.of("recipients", List.of(Map.of(
                                    "recipientType", RecipientType.SYS_USER.name(),
                                    "recipientId", "1001",
                                    "channels", List.of(MessageChannel.INBOX.name())
                            )))
                    ),
                    new RecipientStrategyExample(
                            "固定钉钉群",
                            "向一个已配置的钉钉群发送群机器人通知",
                            Map.of("recipients", List.of(Map.of(
                                    "recipientType", RecipientType.DINGTALK_GROUP.name(),
                                    "recipientId", "ops-alerts",
                                    "channels", List.of(MessageChannel.DINGTALK.name())
                            )))
                    )
            ),
            List.of("直接邮箱或手机号只能保存 hash 和 mask，不能保存明文地址")
    );

    @Override
    public MessageRecipientStrategyDefinition definition() {
        return DEFINITION;
    }

    @Override
    public void validateConfigPayload(RecipientStrategyBinding binding) {
        List<MessageChannel> bindingChannels = binding.channels().isEmpty()
                ? DEFINITION.defaultChannels()
                : binding.channels();
        Map<String, Object> config = binding.configPayload();
        validateRecipientConfig(config, bindingChannels);
    }

    @Override
    public RecipientStrategyResolution resolve(ResolveMessageRecipientsCommand command) {
        Map<String, Object> config = command.configPayload();
        rejectUnexpectedFields(config, TOP_LEVEL_FIELDS);
        Object configuredRecipients = config.get("recipients");
        if (!(configuredRecipients instanceof List<?> recipients)) {
            throw invalid("recipients must be an array");
        }
        List<ResolvedMessageRecipient> resolved = new ArrayList<>();
        for (Object value : recipients) {
            if (!(value instanceof Map<?, ?> rawRecipient)) {
                throw invalid("recipient must be an object");
            }
            Map<String, Object> recipient = castMap(rawRecipient);
            ResolvedMessageRecipient candidate = resolveRecipient(recipient, command.requestedChannels());
            if (candidate != null) {
                resolved.add(candidate);
            }
        }
        RecipientStrategyResolutionStatus status = resolved.isEmpty()
                ? RecipientStrategyResolutionStatus.EMPTY
                : RecipientStrategyResolutionStatus.RESOLVED;
        return new RecipientStrategyResolution(
                resolved,
                new RecipientStrategyResolutionSummary(
                        STRATEGY_TYPE,
                        command.requestedChannels(),
                        resolved.size(),
                        status,
                        null,
                        null
                )
        );
    }

    private static void validateRecipientConfig(
            Map<String, Object> config,
            List<MessageChannel> bindingChannels
    ) {
        rejectUnexpectedFields(config, TOP_LEVEL_FIELDS);
        Object configuredRecipients = config.get("recipients");
        if (!(configuredRecipients instanceof List<?> recipients)) {
            throw invalid("recipients must be an array");
        }
        for (Object value : recipients) {
            if (!(value instanceof Map<?, ?> rawRecipient)) {
                throw invalid("recipient must be an object");
            }
            resolveRecipient(castMap(rawRecipient), bindingChannels, true);
        }
    }

    private static ResolvedMessageRecipient resolveRecipient(
            Map<String, Object> recipient,
            List<MessageChannel> requestedChannels
    ) {
        return resolveRecipient(recipient, requestedChannels, false);
    }

    private static ResolvedMessageRecipient resolveRecipient(
            Map<String, Object> recipient,
            List<MessageChannel> requestedChannels,
            boolean requireConfiguredChannelsSubset
    ) {
        rejectUnexpectedFields(recipient, RECIPIENT_FIELDS);
        RecipientType recipientType = recipientType(recipient.get("recipientType"));
        String recipientId = requiredText(recipient, "recipientId");
        String addressHash = optionalText(recipient.get("addressHash"));
        String addressMask = optionalText(recipient.get("addressMask"));
        validateAddressHash(addressHash);
        List<MessageChannel> channels = channels(recipient.get("channels"), recipientType);
        if (!DEFINITION.supportedChannels().containsAll(channels)) {
            throw invalid("recipient channels are not supported");
        }
        validateRecipientChannelCompatibility(recipientType, channels);
        if (requireConfiguredChannelsSubset && !requestedChannels.containsAll(channels)) {
            throw invalid("recipient channels must be a subset of strategy binding channels");
        }
        channels = channels.stream().filter(requestedChannels::contains).toList();
        if (channels.isEmpty()) {
            return null;
        }
        return new ResolvedMessageRecipient(
                recipientType,
                recipientId,
                addressHash,
                addressMask,
                channels,
                STRATEGY_TYPE,
                directAddressAllowed(recipientType)
        );
    }

    private static List<MessageChannel> channels(Object value, RecipientType recipientType) {
        if (value == null) {
            return defaultChannels(recipientType);
        }
        if (!(value instanceof List<?> rawChannels)) {
            throw invalid("recipient channels must be an array");
        }
        LinkedHashSet<MessageChannel> channels = new LinkedHashSet<>();
        for (Object rawChannel : rawChannels) {
            if (!(rawChannel instanceof String channelName)) {
                throw invalid("recipient channel is invalid");
            }
            try {
                channels.add(MessageChannel.valueOf(channelName));
            } catch (IllegalArgumentException exception) {
                throw invalid("recipient channel is invalid");
            }
        }
        return List.copyOf(channels);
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

    private static boolean directAddressAllowed(RecipientType recipientType) {
        return recipientType == RecipientType.EMAIL_ADDRESS || recipientType == RecipientType.PHONE_NUMBER;
    }

    private static void validateRecipientChannelCompatibility(
            RecipientType recipientType,
            List<MessageChannel> channels
    ) {
        for (MessageChannel channel : channels) {
            if (!defaultChannels(recipientType).contains(channel)) {
                throw invalid("recipient channel is incompatible with recipientType");
            }
        }
    }

    private static RecipientType recipientType(Object value) {
        if (!(value instanceof String type) || type.isBlank()) {
            throw invalid("recipientType is required");
        }
        try {
            return RecipientType.valueOf(type);
        } catch (IllegalArgumentException exception) {
            throw invalid("recipientType is invalid");
        }
    }

    private static Map<String, Object> castMap(Map<?, ?> source) {
        java.util.LinkedHashMap<String, Object> result = new java.util.LinkedHashMap<>();
        for (Map.Entry<?, ?> entry : source.entrySet()) {
            if (!(entry.getKey() instanceof String key)) {
                throw invalid("recipient must be an object");
            }
            result.put(key, entry.getValue());
        }
        return Collections.unmodifiableMap(result);
    }

    private static void rejectUnexpectedFields(Map<String, Object> value, Set<String> allowedFields) {
        if (value.keySet().stream().anyMatch(RAW_ADDRESS_FIELDS::contains)) {
            throw invalid("raw address fields are not allowed");
        }
        if (!allowedFields.containsAll(value.keySet())) {
            throw invalid("recipient strategy config contains unsupported fields");
        }
    }

    private static String requiredText(Map<String, Object> value, String fieldName) {
        String text = optionalText(value.get(fieldName));
        requireText(text, fieldName);
        return text;
    }

    private static String optionalText(Object value) {
        return value instanceof String text && !text.isBlank() ? text : null;
    }

    private static void requireText(String value, String fieldName) {
        if (value == null || value.isBlank()) {
            throw invalid(fieldName + " is required");
        }
    }

    private static void validateAddressHash(String value) {
        if (value != null && !ADDRESS_HASH_PATTERN.matcher(value).matches()) {
            throw invalid("addressHash format is invalid");
        }
    }

    private static Map<String, Object> configSchema() {
        return Map.of(
                "type", "object",
                "required", List.of("recipients"),
                "additionalProperties", false,
                "properties", Map.of(
                        "recipients", Map.of(
                                "type", "array",
                                "items", Map.of(
                                        "type", "object",
                                        "required", List.of("recipientType", "recipientId"),
                                        "additionalProperties", false,
                                        "properties", Map.of(
                                                "recipientType", Map.of(
                                                        "type", "string",
                                                        "enum", List.of(
                                                                "SYS_USER", "CUSTOMER", "EXTERNAL_SUBJECT",
                                                                "EMAIL_ADDRESS", "PHONE_NUMBER", "DINGTALK_GROUP", "HTTP_CALLBACK_TARGET"
                                                        )
                                                ),
                                                "recipientId", Map.of("type", "string"),
                                                "addressHash", Map.of(
                                                        "type", "string",
                                                        "pattern", ADDRESS_HASH_PATTERN.pattern()
                                                ),
                                                "addressMask", Map.of("type", "string"),
                                                "channels", Map.of(
                                                        "type", "array",
                                                        "items", Map.of(
                                                                "type", "string",
                                                                "enum", List.of("INBOX", "EMAIL", "SMS", "DINGTALK", "HTTP_CALLBACK")
                                                        )
                                                )
                                        )
                                )
                        )
                )
        );
    }

    private static NotificationException invalid(String message) {
        return new NotificationException(ErrorType.BAD_REQUEST, "NOTIFICATION_RECIPIENT_STRATEGY_INVALID", message);
    }
}
