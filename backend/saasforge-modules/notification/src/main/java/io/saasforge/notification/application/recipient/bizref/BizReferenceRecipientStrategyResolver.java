package io.saasforge.notification.application.recipient.bizref;

import io.saasforge.error.ErrorType;
import io.saasforge.notification.application.NotificationException;
import io.saasforge.notification.application.recipient.MessageRecipientStrategyDefinition;
import io.saasforge.notification.application.recipient.RecipientStrategyBinding;
import io.saasforge.notification.application.recipient.RecipientStrategyResolution;
import io.saasforge.notification.application.recipient.RecipientStrategyResolutionStatus;
import io.saasforge.notification.application.recipient.RecipientStrategyResolutionSummary;
import io.saasforge.notification.application.recipient.ResolveMessageRecipientsCommand;
import io.saasforge.notification.domain.MessageChannel;
import io.saasforge.notification.port.BizReferenceRecipientLookupPort;
import io.saasforge.notification.port.MessageRecipientStrategyResolverPort;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

public final class BizReferenceRecipientStrategyResolver implements MessageRecipientStrategyResolverPort {

    public static final String STRATEGY_TYPE = "BIZ_REFERENCE_RECIPIENT";
    private static final String LOOKUP_KEY_FIELD = "lookupKey";
    private static final String RECIPIENTS_FIELD = "recipients";
    private static final String FIELD_KEY_FIELD = "fieldKey";
    private static final String CHANNELS_FIELD = "channels";
    private static final String REQUIRED_FIELD = "required";

    private static final MessageRecipientStrategyDefinition DEFINITION = new MessageRecipientStrategyDefinition(
            STRATEGY_TYPE,
            "业务引用收件人",
            "通过触发上下文的 bizType + bizId 查询业务对象并解析收件人字段",
            "notification",
            List.of(MessageChannel.INBOX, MessageChannel.EMAIL, MessageChannel.SMS),
            List.of(MessageChannel.INBOX),
            configSchema(),
            true,
            Map.of(RECIPIENTS_FIELD, List.of()),
            Map.of("editor", STRATEGY_TYPE),
            List.of(),
            List.of(),
            List.of("查询对象和字段由后端白名单注册；字段 key 不是数据库列名")
    );

    private final BizReferenceRecipientLookupCatalog lookupCatalog;

    public BizReferenceRecipientStrategyResolver(BizReferenceRecipientLookupCatalog lookupCatalog) {
        this.lookupCatalog = Objects.requireNonNull(lookupCatalog, "lookupCatalog must not be null");
    }

    @Override
    public MessageRecipientStrategyDefinition definition() {
        return DEFINITION;
    }

    @Override
    public void validateConfigPayload(RecipientStrategyBinding binding) {
        Map<String, Object> configPayload = binding.configPayload();
        String lookupKey = requiredString(configPayload.get(LOOKUP_KEY_FIELD), LOOKUP_KEY_FIELD);
        BizReferenceRecipientLookupPort lookup = lookupCatalog.find(lookupKey)
                .orElseThrow(() -> invalid("unknown lookupKey: " + lookupKey));
        List<BizReferenceRecipientRequest> requests = recipientRequests(configPayload.get(RECIPIENTS_FIELD));
        if (requests.isEmpty()) {
            throw invalid("recipients must not be empty");
        }
        for (BizReferenceRecipientRequest request : requests) {
            BizReferenceRecipientFieldDefinition field = fieldByKey(lookup.definition(), request.fieldKey());
            if (!field.supportedChannels().containsAll(request.channels())) {
                throw invalid("unsupported channel for fieldKey: " + request.fieldKey());
            }
        }
    }

    @Override
    public RecipientStrategyResolution resolve(ResolveMessageRecipientsCommand command) {
        if (command == null) {
            return empty(List.of(), "BIZ_REFERENCE_COMMAND_MISSING", "recipient command is missing");
        }
        List<MessageChannel> requestedChannels = command.requestedChannels();
        if (isBlank(command.bizType()) || isBlank(command.bizId())) {
            return empty(requestedChannels, "BIZ_REFERENCE_MISSING", "bizType and bizId are required");
        }
        String lookupKey = optionalString(command.configPayload().get(LOOKUP_KEY_FIELD));
        BizReferenceRecipientLookupPort lookup = lookupCatalog.find(lookupKey).orElse(null);
        if (lookup == null) {
            return failed(requestedChannels, "BIZ_REFERENCE_LOOKUP_UNKNOWN", "business reference lookup is unknown");
        }
        if (!lookup.definition().supportsBizType(command.bizType())) {
            return empty(
                    requestedChannels,
                    "BIZ_REFERENCE_LOOKUP_NOT_APPLICABLE",
                    "business reference lookup does not support bizType"
            );
        }
        List<BizReferenceRecipientRequest> requests = recipientRequests(command.configPayload().get(RECIPIENTS_FIELD))
                .stream()
                .map(request -> filteredRequest(request, requestedChannels))
                .filter(request -> !request.channels().isEmpty())
                .toList();
        if (requests.isEmpty()) {
            return empty(requestedChannels, null, null);
        }
        try {
            return lookup.resolve(new BizReferenceRecipientLookupCommand(
                    command.context(),
                    command.triggerKey(),
                    command.bizType(),
                    command.bizId(),
                    command.variables(),
                    requests
            ));
        } catch (RuntimeException exception) {
            return failed(
                    requestedChannels,
                    "BIZ_REFERENCE_RECIPIENT_RESOLUTION_FAILED",
                    "business reference recipient lookup failed"
            );
        }
    }

    private static BizReferenceRecipientRequest filteredRequest(
            BizReferenceRecipientRequest request,
            List<MessageChannel> requestedChannels
    ) {
        Set<MessageChannel> requested = requestedChannels == null ? Set.of() : Set.copyOf(requestedChannels);
        List<MessageChannel> channels = request.channels().stream()
                .filter(requested::contains)
                .toList();
        return new BizReferenceRecipientRequest(request.fieldKey(), channels, request.required());
    }

    private static BizReferenceRecipientFieldDefinition fieldByKey(
            BizReferenceRecipientLookupDefinition definition,
            String fieldKey
    ) {
        return definition.fields().stream()
                .filter(field -> field.fieldKey().equals(fieldKey))
                .findFirst()
                .orElseThrow(() -> invalid("unknown fieldKey: " + fieldKey));
    }

    private static List<BizReferenceRecipientRequest> recipientRequests(Object value) {
        if (!(value instanceof List<?> rawItems)) {
            throw invalid("recipients must be an array");
        }
        return rawItems.stream()
                .map(BizReferenceRecipientStrategyResolver::recipientRequest)
                .toList();
    }

    private static BizReferenceRecipientRequest recipientRequest(Object value) {
        if (!(value instanceof Map<?, ?> rawItem)) {
            throw invalid("recipient must be an object");
        }
        String fieldKey = requiredString(rawItem.get(FIELD_KEY_FIELD), FIELD_KEY_FIELD);
        return new BizReferenceRecipientRequest(
                fieldKey,
                channels(rawItem.get(CHANNELS_FIELD)),
                booleanValue(rawItem.get(REQUIRED_FIELD))
        );
    }

    private static List<MessageChannel> channels(Object value) {
        if (!(value instanceof List<?> rawChannels) || rawChannels.isEmpty()) {
            throw invalid("channels must be a non-empty array");
        }
        LinkedHashSet<MessageChannel> channels = new LinkedHashSet<>();
        for (Object rawChannel : rawChannels) {
            channels.add(channel(rawChannel));
        }
        return List.copyOf(channels);
    }

    private static MessageChannel channel(Object value) {
        if (value instanceof MessageChannel channel) {
            return channel;
        }
        if (value instanceof String rawChannel) {
            try {
                return MessageChannel.valueOf(rawChannel);
            } catch (IllegalArgumentException exception) {
                throw invalid("channel is invalid");
            }
        }
        throw invalid("channel is invalid");
    }

    private static boolean booleanValue(Object value) {
        return value instanceof Boolean bool && bool;
    }

    private static String requiredString(Object value, String fieldName) {
        String text = optionalString(value);
        if (text == null) {
            throw invalid(fieldName + " is required");
        }
        return text;
    }

    private static String optionalString(Object value) {
        if (!(value instanceof String text) || text.isBlank()) {
            return null;
        }
        return text.trim();
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    private static RecipientStrategyResolution empty(
            List<MessageChannel> channels,
            String errorCode,
            String errorMessage
    ) {
        return resolution(channels, RecipientStrategyResolutionStatus.EMPTY, errorCode, errorMessage);
    }

    private static RecipientStrategyResolution failed(
            List<MessageChannel> channels,
            String errorCode,
            String errorMessage
    ) {
        return resolution(channels, RecipientStrategyResolutionStatus.FAILED, errorCode, errorMessage);
    }

    private static RecipientStrategyResolution resolution(
            List<MessageChannel> channels,
            RecipientStrategyResolutionStatus status,
            String errorCode,
            String errorMessage
    ) {
        return new RecipientStrategyResolution(
                List.of(),
                new RecipientStrategyResolutionSummary(
                        STRATEGY_TYPE,
                        channels == null ? List.of() : channels,
                        0,
                        status,
                        errorCode,
                        errorMessage
                )
        );
    }

    private static NotificationException invalid(String message) {
        return new NotificationException(ErrorType.BAD_REQUEST, "NOTIFICATION_RECIPIENT_STRATEGY_INVALID", message);
    }

    private static Map<String, Object> configSchema() {
        return Map.of(
                "type", "object",
                "required", List.of(LOOKUP_KEY_FIELD, RECIPIENTS_FIELD),
                "properties", Map.of(
                        LOOKUP_KEY_FIELD, Map.of("type", "string"),
                        RECIPIENTS_FIELD, Map.of("type", "array")
                ),
                "additionalProperties", false
        );
    }
}
