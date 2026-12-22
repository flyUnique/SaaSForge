package io.saasforge.notification.port;

import io.saasforge.notification.domain.MessageChannel;
import io.saasforge.notification.domain.MessageContentFormat;
import io.saasforge.notification.domain.RecipientType;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

public record SendMessageCommand(
        Long tenantId,
        Long sourceAppId,
        Long deliveryId,
        MessageChannel channel,
        MessageContentFormat contentFormat,
        String providerCode,
        Long accountId,
        RecipientType recipientType,
        String recipientId,
        String recipientAddressHash,
        String recipientAddressMask,
        boolean directRecipientAddressAllowed,
        String subject,
        String body,
        String providerTemplateId,
        String providerSignName,
        Map<String, String> variables,
        String traceId,
        SmsProviderSendMode providerSendMode,
        String providerRoute,
        Map<String, String> providerOptions,
        EmailSendOptions emailOptions,
        io.saasforge.notification.domain.http.NotificationDeliveryExecution execution
) {

    public SendMessageCommand(Long tenantId, Long sourceAppId, Long deliveryId, MessageChannel channel,
            MessageContentFormat contentFormat, String providerCode, Long accountId, RecipientType recipientType,
            String recipientId, String recipientAddressHash, String recipientAddressMask, boolean directRecipientAddressAllowed,
            String subject, String body, String providerTemplateId, String providerSignName, Map<String,String> variables,
            String traceId, SmsProviderSendMode providerSendMode, String providerRoute, Map<String,String> providerOptions,
            EmailSendOptions emailOptions) {
        this(tenantId,sourceAppId,deliveryId,channel,contentFormat,providerCode,accountId,recipientType,recipientId,
                recipientAddressHash,recipientAddressMask,directRecipientAddressAllowed,subject,body,providerTemplateId,
                providerSignName,variables,traceId,providerSendMode,providerRoute,providerOptions,emailOptions,null);
    }

    public SendMessageCommand(
            Long tenantId,
            Long sourceAppId,
            Long deliveryId,
            MessageChannel channel,
            MessageContentFormat contentFormat,
            String providerCode,
            Long accountId,
            RecipientType recipientType,
            String recipientId,
            String recipientAddressHash,
            String recipientAddressMask,
            boolean directRecipientAddressAllowed,
            String subject,
            String body,
            String providerTemplateId,
            String providerSignName,
            Map<String, String> variables,
            String traceId
    ) {
        this(
                tenantId, sourceAppId, deliveryId, channel, contentFormat, providerCode, accountId,
                recipientType, recipientId, recipientAddressHash, recipientAddressMask,
                directRecipientAddressAllowed, subject, body, providerTemplateId,
                providerSignName, variables, traceId, SmsProviderSendMode.TEMPLATE_CODE,
                null, Map.of(), null
        );
    }

    public SendMessageCommand(
            Long tenantId,
            Long sourceAppId,
            Long deliveryId,
            MessageChannel channel,
            String providerCode,
            Long accountId,
            RecipientType recipientType,
            String recipientId,
            String recipientAddressHash,
            String recipientAddressMask,
            boolean directRecipientAddressAllowed,
            String subject,
            String body,
            String providerTemplateId,
            String providerSignName,
            Map<String, String> variables,
            String traceId
    ) {
        this(
                tenantId,
                sourceAppId,
                deliveryId,
                channel,
                MessageContentFormat.PLAIN_TEXT,
                providerCode,
                accountId,
                recipientType,
                recipientId,
                recipientAddressHash,
                recipientAddressMask,
                directRecipientAddressAllowed,
                subject,
                body,
                providerTemplateId,
                providerSignName,
                variables,
                traceId,
                SmsProviderSendMode.TEMPLATE_CODE,
                null,
                Map.of(),
                null
        );
    }

    public SendMessageCommand(
            Long tenantId,
            Long sourceAppId,
            Long deliveryId,
            MessageChannel channel,
            MessageContentFormat contentFormat,
            String providerCode,
            Long accountId,
            RecipientType recipientType,
            String recipientId,
            String recipientAddressHash,
            String recipientAddressMask,
            boolean directRecipientAddressAllowed,
            String subject,
            String body,
            String providerTemplateId,
            String providerSignName,
            Map<String, String> variables,
            String traceId,
            SmsProviderSendMode providerSendMode,
            String providerRoute,
            Map<String, String> providerOptions
    ) {
        this(
                tenantId, sourceAppId, deliveryId, channel, contentFormat, providerCode, accountId,
                recipientType, recipientId, recipientAddressHash, recipientAddressMask,
                directRecipientAddressAllowed, subject, body, providerTemplateId,
                providerSignName, variables, traceId, providerSendMode, providerRoute,
                providerOptions, null
        );
    }

    public SendMessageCommand(
            Long tenantId,
            Long sourceAppId,
            Long deliveryId,
            MessageChannel channel,
            String providerCode,
            Long accountId,
            RecipientType recipientType,
            String recipientId,
            String recipientAddressHash,
            String recipientAddressMask,
            boolean directRecipientAddressAllowed,
            String subject,
            String body,
            String providerTemplateId,
            String providerSignName,
            Map<String, String> variables,
            String traceId,
            SmsProviderSendMode providerSendMode,
            String providerRoute,
            Map<String, String> providerOptions
    ) {
        this(
                tenantId,
                sourceAppId,
                deliveryId,
                channel,
                MessageContentFormat.PLAIN_TEXT,
                providerCode,
                accountId,
                recipientType,
                recipientId,
                recipientAddressHash,
                recipientAddressMask,
                directRecipientAddressAllowed,
                subject,
                body,
                providerTemplateId,
                providerSignName,
                variables,
                traceId,
                providerSendMode,
                providerRoute,
                providerOptions,
                null
        );
    }

    public SendMessageCommand(
            Long tenantId,
            Long sourceAppId,
            Long deliveryId,
            MessageChannel channel,
            String providerCode,
            Long accountId,
            RecipientType recipientType,
            String recipientId,
            String recipientAddressHash,
            String recipientAddressMask,
            boolean directRecipientAddressAllowed,
            String subject,
            String body,
            String providerTemplateId,
            String providerSignName,
            Map<String, String> variables,
            String traceId,
            SmsProviderSendMode providerSendMode,
            String providerRoute,
            Map<String, String> providerOptions,
            EmailSendOptions emailOptions
    ) {
        this(
                tenantId, sourceAppId, deliveryId, channel, MessageContentFormat.PLAIN_TEXT,
                providerCode, accountId, recipientType, recipientId, recipientAddressHash,
                recipientAddressMask, directRecipientAddressAllowed, subject, body,
                providerTemplateId, providerSignName, variables, traceId, providerSendMode,
                providerRoute, providerOptions, emailOptions
        );
    }

    public SendMessageCommand {
        if (sourceAppId == null || sourceAppId <= 0) {
            throw new IllegalArgumentException("sourceAppId must be positive");
        }
        if (contentFormat == null) {
            throw new IllegalArgumentException("contentFormat must not be null");
        }
        providerSendMode = providerSendMode == null ? SmsProviderSendMode.TEMPLATE_CODE : providerSendMode;
        providerRoute = providerRoute == null || providerRoute.isBlank() ? null : providerRoute.trim();
        variables = variables == null
                ? Map.of()
                : Collections.unmodifiableMap(new LinkedHashMap<>(variables));
        providerOptions = providerOptions == null
                ? Map.of()
                : Collections.unmodifiableMap(new LinkedHashMap<>(providerOptions));
    }
}
