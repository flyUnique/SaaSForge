package io.saasforge.notification.adapter.channel.sms.tencent;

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
import io.saasforge.notification.port.TencentCloudSmsCredentialPort.Denied;
import io.saasforge.notification.port.TencentCloudSmsCredentialPort.NativePolicy;
import io.saasforge.notification.port.TencentCloudSmsCredentialPort.TransportFailure;
import io.saasforge.notification.port.TencentCloudSmsCredentialPort.Unknown;
import io.saasforge.notification.port.sms.tencent.TencentCloudSmsRequest;
import io.saasforge.notification.port.sms.tencent.TencentCloudSmsResponse;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.regex.Pattern;

public class TencentCloudSmsMessageChannelPort implements MessageChannelPort, SmsSender {

    private static final Pattern E164_PHONE_NUMBER = Pattern.compile("^\\+[1-9]\\d{1,14}$");
    public static final String PROVIDER_ROUTE = "TENCENT_CLOUD";

    private final TencentCloudSmsProperties properties;
    private final TencentCloudSmsGateway gateway;
    private final List<SmsRecipientResolverPort> recipientResolvers;

    public TencentCloudSmsMessageChannelPort(TencentCloudSmsProperties properties, TencentCloudSmsGateway gateway) {
        this(properties, gateway, List.of());
    }

    public TencentCloudSmsMessageChannelPort(
            TencentCloudSmsProperties properties,
            TencentCloudSmsGateway gateway,
            List<SmsRecipientResolverPort> recipientResolvers
    ) {
        this.properties = Objects.requireNonNull(properties, "properties must not be null");
        this.gateway = Objects.requireNonNull(gateway, "gateway must not be null");
        this.recipientResolvers = recipientResolvers == null ? List.of() : List.copyOf(recipientResolvers);
    }

    @Override
    public MessageChannel channel() {
        return MessageChannel.SMS;
    }

    @Override
    public String providerCode() {
        var target = gateway.managedTarget();
        return target == null ? properties.getProviderCode() : target.providerCode();
    }

    @Override
    public String providerRoute() {
        return PROVIDER_ROUTE;
    }

    @Override
    public int order() {
        return 300;
    }

    @Override
    public boolean requiresTrustedExecution() {
        return gateway.managed();
    }

    @Override
    public boolean requiresTrustedExecution(SmsSenderContext context) {
        return gateway.managed(context.command());
    }

    public boolean configured() { return gateway.configured(); }

    public boolean legacyAvailable() { return gateway.legacyAvailable(); }

    public Optional<NativePolicy> readyPolicy(Long appId) { return gateway.readyPolicy(appId); }

    @Override
    public void freeze(SendMessageCommand command) {
        gateway.freeze(command);
    }

    Optional<NativePolicy> readyPolicy() {
        return gateway.readyPolicy();
    }

    @Override
    public boolean requiresProviderExecution() {
        return requiresTrustedExecution();
    }

    @Override
    public boolean supports(SmsSenderContext context) {
        Objects.requireNonNull(context, "context must not be null");
        return gateway.available(context.command()) && (context.command().providerRoute() == null
                || PROVIDER_ROUTE.equals(context.command().providerRoute()));
    }

    @Override
    public SendMessageResult send(SendMessageCommand command) {
        return send(command, null);
    }

    @Override
    public SendMessageResult send(SendMessageCommand command, NotificationProviderExecution execution) {
        Objects.requireNonNull(command, "command must not be null");
        if (command.channel() != MessageChannel.SMS) {
            return rejected("SMS_CHANNEL_MISMATCH", "SMS channel received a non-SMS delivery");
        }

        String phoneNumber = resolvePhoneNumber(command);
        if (!isE164PhoneNumber(phoneNumber)) {
            return rejected("SMS_RECIPIENT_INVALID", "SMS recipient is not configured or invalid");
        }
        return sendResolved(command, phoneNumber, execution, false);
    }

    @Override
    public SendMessageResult send(SmsSenderContext context) {
        Objects.requireNonNull(context, "context must not be null");
        SendMessageCommand command = context.command();
        if (command.channel() != MessageChannel.SMS) {
            return rejected("SMS_CHANNEL_MISMATCH", "SMS channel received a non-SMS delivery");
        }
        if (!isE164PhoneNumber(context.phoneNumber())) {
            return rejected("SMS_RECIPIENT_INVALID", "SMS recipient is not configured or invalid");
        }
        return sendResolved(command, context.phoneNumber(), context.execution(), true);
    }

    private SendMessageResult sendResolved(
            SendMessageCommand command,
            String phoneNumber,
            NotificationProviderExecution execution,
            boolean includeActualProviderCode
    ) {
        if (command.providerTemplateId() == null || command.providerTemplateId().isBlank()) {
            return rejected("SMS_TEMPLATE_ID_MISSING", "SMS provider template ID is required");
        }

        String provider = null;
        try {
            var target = gateway.managedTarget(command);
            var request = new TencentCloudSmsRequest(
                    target == null ? properties.getSdkAppId() : target.sdkAppId(),
                    phoneNumber,
                    command.providerTemplateId(),
                    templateParameters(command),
                    target == null ? properties.getSign() : target.sign(),
                    target == null ? properties.getSenderId() : target.senderId(),
                    command.traceId());
            provider = target == null ? properties.getProviderCode() : target.providerCode();
            TencentCloudSmsResponse response = gateway.send(command, execution, request);
            if (response != null && "Ok".equals(response.code())) {
                return new SendMessageResult(
                        true,
                        response.serialNo(),
                        response.code(),
                        null,
                        null,
                        includeActualProviderCode ? provider : null
                );
            }
            return new SendMessageResult(
                    false,
                    response == null ? null : response.serialNo(),
                    response == null ? "REJECTED" : response.code(),
                    "SMS_SEND_FAILED",
                    "Tencent Cloud SMS delivery failed",
                    target == null ? null : provider
            );
        } catch (Denied exception) {
            return new SendMessageResult(false, null, "REJECTED", "TENCENT_SMS_CREDENTIAL_DENIED",
                    "Tencent Cloud SMS credential use was denied", provider, SendFailureDisposition.PERMANENT);
        } catch (Unknown exception) {
            return new SendMessageResult(false, null, "UNKNOWN", "TENCENT_SMS_ACCEPTANCE_UNKNOWN",
                    "Tencent Cloud SMS acceptance is unknown", provider, SendFailureDisposition.UNKNOWN);
        } catch (TransportFailure exception) {
            return rejected("SMS_SEND_FAILED", "Tencent Cloud SMS delivery failed");
        } catch (RuntimeException exception) {
            if (gateway.managed()) throw exception;
            return rejected("SMS_SEND_FAILED", "Tencent Cloud SMS delivery failed");
        }
    }

    private String resolvePhoneNumber(SendMessageCommand command) {
        String configuredPhoneNumber = properties.resolveRecipientPhoneNumber(
                command.recipientId(),
                command.recipientAddressHash()
        );
        if (configuredPhoneNumber != null) {
            return configuredPhoneNumber;
        }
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

    private static boolean isE164PhoneNumber(String phoneNumber) {
        return phoneNumber != null && E164_PHONE_NUMBER.matcher(phoneNumber).matches();
    }

    private static List<String> templateParameters(SendMessageCommand command) {
        return command.variables() == null ? List.of() : List.copyOf(command.variables().values());
    }

    private static SendMessageResult rejected(String errorCode, String errorMessage) {
        return new SendMessageResult(false, null, "REJECTED", errorCode, errorMessage);
    }
}
