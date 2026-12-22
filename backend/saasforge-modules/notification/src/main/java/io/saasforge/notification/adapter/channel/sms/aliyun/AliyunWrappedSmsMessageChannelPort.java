package io.saasforge.notification.adapter.channel.sms.aliyun;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.notification.adapter.channel.sms.SmsSender;
import io.saasforge.notification.adapter.channel.sms.SmsSenderContext;
import io.saasforge.notification.domain.MessageChannel;
import io.saasforge.notification.domain.RecipientType;
import io.saasforge.notification.port.MessageChannelPort;
import io.saasforge.notification.port.NotificationProviderExecution;
import io.saasforge.notification.port.SendFailureDisposition;
import io.saasforge.notification.port.SendMessageCommand;
import io.saasforge.notification.port.SendMessageResult;
import io.saasforge.notification.port.SmsRecipientResolverPort;
import io.saasforge.notification.port.sms.aliyun.AliyunWrappedSmsResponse;
import io.saasforge.notification.port.sms.aliyun.AliyunWrappedSmsRoute;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Pattern;

public class AliyunWrappedSmsMessageChannelPort implements MessageChannelPort, SmsSender {

    private static final ObjectMapper JSON = new tools.jackson.databind.json.JsonMapper();
    private static final Pattern PHONE_NUMBER = Pattern.compile("^\\+?[0-9]{6,20}$");
    public static final String PROVIDER_ROUTE = AliyunWrappedSmsRoute.DOMESTIC_ROUTE;

    private final AliyunWrappedSmsProperties properties;
    private final List<SmsRecipientResolverPort> recipientResolvers;
    private final AliyunWrappedSmsGateway gateway;

    public AliyunWrappedSmsMessageChannelPort(
            AliyunWrappedSmsProperties properties,
            SmsRecipientResolverPort recipientResolver,
            AliyunWrappedSmsGateway gateway
    ) {
        this(properties, List.of(recipientResolver), gateway);
    }

    public AliyunWrappedSmsMessageChannelPort(
            AliyunWrappedSmsProperties properties,
            List<SmsRecipientResolverPort> recipientResolvers,
            AliyunWrappedSmsGateway gateway
    ) {
        this.properties = Objects.requireNonNull(properties, "properties must not be null");
        this.recipientResolvers = recipientResolvers == null ? List.of() : List.copyOf(recipientResolvers);
        this.gateway = Objects.requireNonNull(gateway, "gateway must not be null");
    }

    @Override
    public MessageChannel channel() {
        return MessageChannel.SMS;
    }

    @Override
    public String providerCode() {
        return properties.getProviderCode();
    }

    @Override
    public String providerRoute() {
        return PROVIDER_ROUTE;
    }

    @Override
    public int order() {
        return 100;
    }

    @Override
    public boolean supports(SmsSenderContext context) {
        Objects.requireNonNull(context, "context must not be null");
        if (context.command().providerRoute() != null && !PROVIDER_ROUTE.equals(context.command().providerRoute())) {
            return false;
        }
        return context.isMainlandChinaNumber();
    }

    @Override
    public SendMessageResult send(SendMessageCommand command) {
        Objects.requireNonNull(command, "command must not be null");
        if (command.channel() != MessageChannel.SMS) {
            return rejected("SMS_CHANNEL_MISMATCH", "SMS channel received a non-SMS delivery");
        }
        String phoneNumber = resolvePhoneNumber(command);
        if (!isPhoneNumber(phoneNumber)) {
            return rejected("SMS_RECIPIENT_INVALID", "SMS recipient is not configured or invalid");
        }
        return sendDomestic(command, phoneNumber, false, null);
    }

    @Override
    public SendMessageResult send(SmsSenderContext context) {
        Objects.requireNonNull(context, "context must not be null");
        if (!supports(context)) {
            return rejected("SMS_PROVIDER_UNSUPPORTED", "Aliyun domestic SMS does not support this delivery");
        }
        return sendDomestic(context.command(), context.phoneNumber(), true, context.execution());
    }

    boolean ready() { return gateway.ready(PROVIDER_ROUTE); }

    private SendMessageResult sendDomestic(SendMessageCommand command, String phoneNumber, boolean includeActualProviderCode,
            NotificationProviderExecution execution) {
        String signName = resolveSignName(command);
        if (!hasText(signName)) {
            return rejected(
                    "SMS_SIGN_NAME_REQUIRED",
                    "Aliyun wrapper requires signName; set template configPayload.signName"
            );
        }
        AliyunWrappedSmsRequest request = request(command, AliyunWrappedSmsRoute.domesticRecipient(phoneNumber), signName);
        if (request == null) {
            return rejected("SMS_MESSAGE_MISSING", "SMS provider template ID or message body is required");
        }
        return result(gateway.send(PROVIDER_ROUTE, command, execution, request),
                includeActualProviderCode ? providerCode() : null);
    }

    static SendMessageResult result(AliyunWrappedSmsResponse response, String providerCode) {
        if (response == null) response = AliyunWrappedSmsResponse.unknown();
        boolean accepted = isAccepted(response);
        return new SendMessageResult(accepted, null, response.code(), accepted ? null : response.errorCode(),
                accepted ? null : response.disposition() == SendFailureDisposition.UNKNOWN
                        ? "SMS acceptance is unknown" : "Aliyun wrapper SMS delivery failed",
                providerCode, response.disposition());
    }

    static boolean isAccepted(AliyunWrappedSmsResponse response) {
        return response != null && isSuccessCode(response.code());
    }

    private static boolean isSuccessCode(String code) {
        return code != null && "200".equals(code.trim());
    }

    private AliyunWrappedSmsRequest request(SendMessageCommand command, String phoneNumber, String signName) {
        if (hasText(command.providerTemplateId())) {
            return new AliyunWrappedSmsRequest(
                    properties.getApiCode(),
                    phoneNumber,
                    signName,
                    command.providerTemplateId(),
                    templateParam(command),
                    null
            );
        }
        if (!hasText(command.body())) {
            return null;
        }
        return new AliyunWrappedSmsRequest(
                properties.getApiCode(),
                phoneNumber,
                signName,
                null,
                null,
                command.body()
        );
    }

    private String resolveSignName(SendMessageCommand command) {
        if (hasText(command.providerSignName())) {
            return command.providerSignName().trim();
        }
        return null;
    }

    private String resolvePhoneNumber(SendMessageCommand command) {
        for (SmsRecipientResolverPort resolver : recipientResolvers) {
            String resolvedPhoneNumber = resolver.resolvePhoneNumber(
                            command.tenantId(),
                            command.sourceAppId(),
                            command.recipientType(),
                            command.recipientId(),
                            command.recipientAddressHash()
                    )
                    .orElse(null);
            if (resolvedPhoneNumber != null) {
                return resolvedPhoneNumber;
            }
        }
        if (command.directRecipientAddressAllowed()
                && command.recipientType() == RecipientType.PHONE_NUMBER
                && hasText(command.recipientId())) {
            return command.recipientId();
        }
        return null;
    }

    private static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }

    private static boolean isPhoneNumber(String phoneNumber) {
        return phoneNumber != null && PHONE_NUMBER.matcher(phoneNumber).matches();
    }

    private static String templateParam(SendMessageCommand command) {
        try {
            Map<String, String> variables = command.variables() == null ? Map.of() : command.variables();
            return JSON.writeValueAsString(new LinkedHashMap<>(variables));
        } catch (JacksonException exception) {
            throw new IllegalArgumentException("failed to serialize SMS template parameters", exception);
        }
    }

    private static SendMessageResult rejected(String errorCode, String errorMessage) {
        return new SendMessageResult(false, null, "REJECTED", errorCode, errorMessage);
    }
}
