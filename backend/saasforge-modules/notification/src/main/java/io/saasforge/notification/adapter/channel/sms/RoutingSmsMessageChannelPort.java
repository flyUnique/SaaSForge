package io.saasforge.notification.adapter.channel.sms;

import io.saasforge.notification.domain.MessageChannel;
import io.saasforge.notification.domain.RecipientType;
import io.saasforge.notification.port.MessageChannelPort;
import io.saasforge.notification.port.NotificationProviderExecution;
import io.saasforge.notification.port.SendMessageCommand;
import io.saasforge.notification.port.SendMessageResult;
import io.saasforge.notification.port.SmsRecipientResolverPort;

import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.function.Predicate;
import java.util.regex.Pattern;

public class RoutingSmsMessageChannelPort implements MessageChannelPort {

    private static final Pattern E164_PHONE_NUMBER = Pattern.compile("^\\+[1-9]\\d{1,14}$");

    private final String providerCode;
    private final List<SmsRecipientResolverPort> recipientResolvers;
    private final List<SmsSender> senders;
    private final MessageChannelPort unconfigured;

    public RoutingSmsMessageChannelPort(
            String providerCode,
            List<SmsRecipientResolverPort> recipientResolvers,
            List<SmsSender> senders
    ) {
        this(providerCode, recipientResolvers, senders, null);
    }

    public RoutingSmsMessageChannelPort(String providerCode, List<SmsRecipientResolverPort> recipientResolvers,
            List<SmsSender> senders, MessageChannelPort unconfigured) {
        this.unconfigured = unconfigured;
        this.providerCode = providerCode == null || providerCode.isBlank() ? "sms-router" : providerCode.trim();
        this.recipientResolvers = recipientResolvers == null ? List.of() : List.copyOf(recipientResolvers);
        this.senders = (senders == null ? List.<SmsSender>of() : senders)
                .stream()
                .filter(Objects::nonNull)
                .sorted(Comparator.comparingInt(SmsSender::order))
                .toList();
    }

    @Override
    public MessageChannel channel() {
        return MessageChannel.SMS;
    }

    @Override
    public String providerCode() {
        return providerCode;
    }

    @Override
    public boolean requiresProviderExecution() {
        return senders.stream().anyMatch(sender -> sender.configured() && sender.requiresTrustedExecution());
    }

    @Override
    public SendMessageResult send(SendMessageCommand command) {
        return send(command, null);
    }

    @Override
    public SendMessageResult send(SendMessageCommand command, NotificationProviderExecution execution) {
        return prepare(command).send(execution);
    }

    @Override
    public PreparedSend prepare(SendMessageCommand command) {
        Objects.requireNonNull(command, "command must not be null");
        if (command.channel() != MessageChannel.SMS) {
            return new PreparedSend(false, execution -> rejected("SMS_CHANNEL_MISMATCH", "SMS router received a non-SMS delivery"));
        }
        if (unconfigured != null && senders.stream().noneMatch(SmsSender::configured)) return unconfigured.prepare(command);
        String phone = normalizePhoneNumber(resolvePhoneNumber(command));
        if (phone == null) {
            return new PreparedSend(false, execution -> rejected("SMS_RECIPIENT_INVALID", "SMS recipient is not configured or invalid"));
        }
        var sender = select(command, phone);
        if (sender == null) {
            return new PreparedSend(false, execution -> rejected("SMS_PROVIDER_UNAVAILABLE", "No SMS provider supports this delivery"));
        }
        return prepareSelected(command, sender, phone);
    }

    @Override
    public boolean requiresSmsRoutePin() {
        return senders.stream().anyMatch(SmsSender::pinsRoute);
    }

    @Override
    public void freezeProvider(SendMessageCommand command) {
        String phone = normalizePhoneNumber(resolvePhoneNumber(command));
        if (phone == null) return;
        var sender = select(command, phone);
        if (sender != null && sender.pinsRoute()) sender.freeze(command);
    }

    @Override
    public PreparedSend preparePinnedSms(SendMessageCommand command, String route) {
        String phone = normalizePhoneNumber(resolvePhoneNumber(command));
        var sender = selectPinned(command, route, phone);
        return sender == null ? MessageChannelPort.super.preparePinnedSms(command, route) : prepareSelected(command, sender, phone);
    }

    /** Recheck the same ordered routing and scoped recipient resolution used for the actual send. */
    public boolean matchesManagedRecipient(SendMessageCommand command, String route, String provider,
            Predicate<String> wireRecipientMatches) {
        String phone = normalizePhoneNumber(resolvePhoneNumber(command));
        if (phone == null) return false;
        var sender = select(command, phone);
        return sender != null && sender.requiresTrustedExecution(new SmsSenderContext(command, phone)) && route.equals(sender.providerRoute())
                && provider.equals(sender.providerCode()) && wireRecipientMatches.test(phone);
    }

    public boolean matchesPinnedManagedRecipient(SendMessageCommand command, String route, Predicate<String> wireRecipientMatches) {
        String phone = normalizePhoneNumber(resolvePhoneNumber(command));
        return selectPinned(command, route, phone) != null && wireRecipientMatches.test(phone);
    }

    private SmsSender selectPinned(SendMessageCommand command, String route, String phone) {
        if (phone == null) return null;
        var context = new SmsSenderContext(command, phone);
        return senders.stream().filter(sender -> sender.requiresTrustedExecution(context) && route.equals(sender.providerRoute())
                        && sender.supports(context)).findFirst().orElse(null);
    }

    private SmsSender select(SendMessageCommand command, String phone) {
        var context = new SmsSenderContext(command, phone);
        for (SmsSender sender : senders) {
            if ((!hasText(command.providerRoute()) || command.providerRoute().equals(sender.providerRoute()))
                    && sender.supports(context)) return sender;
        }
        return null;
    }

    private static PreparedSend prepareSelected(SendMessageCommand command, SmsSender sender, String phone) {
        return new PreparedSend(sender.requiresTrustedExecution(new SmsSenderContext(command, phone)), execution ->
                withActualProviderCode(sender, sender.send(new SmsSenderContext(command, phone, execution))));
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

    private static String normalizePhoneNumber(String phoneNumber) {
        if (!hasText(phoneNumber)) {
            return null;
        }
        String trimmed = phoneNumber.trim().replaceAll("[\\s-]", "");
        if (trimmed.matches("^1\\d{10}$")) {
            return "+86" + trimmed;
        }
        if (trimmed.matches("^86\\d{11}$")) {
            return "+" + trimmed;
        }
        if (E164_PHONE_NUMBER.matcher(trimmed).matches()) {
            return trimmed;
        }
        return null;
    }

    private static SendMessageResult withActualProviderCode(SmsSender sender, SendMessageResult result) {
        if (result == null) {
            return new SendMessageResult(
                    false,
                    null,
                    "REJECTED",
                    "SMS_SEND_FAILED",
                    "SMS provider returned no result",
                    sender.providerCode()
            );
        }
        if (hasText(result.actualProviderCode())) {
            return result;
        }
        return new SendMessageResult(
                result.accepted(),
                result.providerMessageId(),
                result.providerStatus(),
                result.errorCode(),
                result.errorMessage(),
                sender.providerCode(),
                result.failureDisposition()
        );
    }

    private static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }

    private static SendMessageResult rejected(String errorCode, String errorMessage) {
        return new SendMessageResult(false, null, "REJECTED", errorCode, errorMessage);
    }
}
