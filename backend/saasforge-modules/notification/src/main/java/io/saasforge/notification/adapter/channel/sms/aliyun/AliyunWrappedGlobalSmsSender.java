package io.saasforge.notification.adapter.channel.sms.aliyun;

import io.saasforge.notification.adapter.channel.sms.SmsSender;
import io.saasforge.notification.adapter.channel.sms.SmsSenderContext;
import io.saasforge.notification.domain.MessageChannel;
import io.saasforge.notification.port.SendMessageCommand;
import io.saasforge.notification.port.SendMessageResult;
import io.saasforge.notification.port.SmsProviderSendMode;
import io.saasforge.notification.port.sms.aliyun.AliyunWrappedSmsRoute;

import java.util.Objects;

public class AliyunWrappedGlobalSmsSender implements SmsSender {

    public static final String PROVIDER_ROUTE = AliyunWrappedSmsRoute.GLOBAL_ROUTE;

    private final AliyunWrappedSmsProperties properties;
    private final AliyunWrappedSmsGateway gateway;

    public AliyunWrappedGlobalSmsSender(
            AliyunWrappedSmsProperties properties,
            AliyunWrappedSmsGateway gateway
    ) {
        this.properties = Objects.requireNonNull(properties, "properties must not be null");
        this.gateway = Objects.requireNonNull(gateway, "gateway must not be null");
    }

    @Override
    public String providerCode() {
        return properties.getGlobalProviderCode();
    }

    @Override
    public String providerRoute() {
        return PROVIDER_ROUTE;
    }

    @Override
    public int order() {
        return 200;
    }

    @Override
    public boolean requiresTrustedExecution() { return true; }

    public boolean isCredentialReady() { return gateway.ready(PROVIDER_ROUTE); }

    @Override
    public boolean supports(SmsSenderContext context) {
        Objects.requireNonNull(context, "context must not be null");
        if (!properties.isGlobalEnabled()) {
            return false;
        }
        if (context.command().providerRoute() != null) {
            return PROVIDER_ROUTE.equals(context.command().providerRoute());
        }
        return context.isInternationalNumber();
    }

    @Override
    public SendMessageResult send(SmsSenderContext context) {
        Objects.requireNonNull(context, "context must not be null");
        SendMessageCommand command = context.command();
        if (command.channel() != MessageChannel.SMS) {
            return rejected("SMS_CHANNEL_MISMATCH", "Aliyun global SMS received a non-SMS delivery");
        }
        if (command.providerSendMode() != SmsProviderSendMode.DIRECT_CONTENT) {
            return rejected(
                    "SMS_GLOBAL_DIRECT_CONTENT_REQUIRED",
                    "Aliyun global SMS requires DIRECT_CONTENT providerSendMode"
            );
        }
        if (!hasText(command.body())) {
            return rejected("SMS_MESSAGE_MISSING", "Aliyun global SMS message body is required");
        }
        AliyunWrappedSmsRequest request = new AliyunWrappedSmsRequest(
                properties.getGlobalApiCode(),
                null,
                null,
                null,
                null,
                command.body(),
                properties.getGlobalEndpoint(),
                context.phoneNumber(),
                firstNonBlank(command.providerOptions().get("globalFrom"), properties.getGlobalFrom()),
                firstNonBlank(command.providerOptions().get("providerSmsType"), properties.getGlobalSmsType()),
                firstNonBlank(command.providerOptions().get("globalTaskId"), String.valueOf(command.deliveryId())),
                longOption(command.providerOptions().get("globalValidityPeriod"), properties.getGlobalValidityPeriod()),
                firstNonBlank(command.providerOptions().get("globalChannelId"), properties.getGlobalChannelId()),
                firstNonBlank(command.providerOptions().get("globalRegion"), properties.getGlobalRegion()),
                firstNonBlank(command.providerOptions().get("globalEndpointOverride"), properties.getGlobalEndpointOverride())
        );
        return AliyunWrappedSmsMessageChannelPort.result(gateway.send(PROVIDER_ROUTE, command, context.execution(), request),
                providerCode());
    }

    private static Long longOption(String value, Long fallback) {
        if (!hasText(value)) {
            return fallback;
        }
        try {
            return Long.valueOf(value.trim());
        } catch (NumberFormatException exception) {
            throw new IllegalArgumentException("Aliyun global SMS validityPeriod must be a number", exception);
        }
    }

    private static String firstNonBlank(String primary, String fallback) {
        if (primary != null && !primary.isBlank()) {
            return primary.trim();
        }
        if (fallback != null && !fallback.isBlank()) {
            return fallback.trim();
        }
        return null;
    }

    private static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }

    private static SendMessageResult rejected(String errorCode, String errorMessage) {
        return new SendMessageResult(false, null, "REJECTED", errorCode, errorMessage);
    }
}
