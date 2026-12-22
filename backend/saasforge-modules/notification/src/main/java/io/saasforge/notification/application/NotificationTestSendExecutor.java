package io.saasforge.notification.application;

import io.saasforge.error.ErrorType;
import io.saasforge.notification.application.recipient.RecipientStrategyBinding;
import io.saasforge.notification.domain.MessageChannel;
import io.saasforge.notification.domain.MessageChannelAccount;
import io.saasforge.notification.domain.MessageDelivery;
import io.saasforge.notification.domain.MessageDeliveryStatus;
import io.saasforge.notification.domain.MessageRequest;
import io.saasforge.notification.domain.RecipientType;
import io.saasforge.notification.port.NotificationRepository;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import jakarta.mail.internet.AddressException;
import jakarta.mail.internet.InternetAddress;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.regex.Pattern;

record NotificationTestTarget(
        RecipientStrategyBinding recipientStrategy,
        String description
) {
}

record NotificationTestSendExecution(
        MessageRequest request,
        String targetDescription,
        List<MessageDelivery> deliveries
) {

    NotificationTestSendExecution {
        Objects.requireNonNull(request, "request must not be null");
        Objects.requireNonNull(targetDescription, "targetDescription must not be null");
        deliveries = deliveries == null ? List.of() : List.copyOf(deliveries);
    }
}

final class NotificationTestSendExecutor {

    private static final Pattern E164_PHONE_NUMBER = Pattern.compile("^\\+[1-9]\\d{1,14}$");

    private final NotificationRepository repository;

    NotificationTestSendExecutor(NotificationRepository repository) {
        this.repository = Objects.requireNonNull(repository, "repository must not be null");
    }

    NotificationTestTarget resolveTarget(
            SecurityContext context,
            MessageChannel channel,
            TestMessageRecipient recipient,
            String errorCodePrefix
    ) {
        Objects.requireNonNull(context, "context must not be null");
        Objects.requireNonNull(channel, "channel must not be null");
        Objects.requireNonNull(errorCodePrefix, "errorCodePrefix must not be null");
        validateRecipientShape(channel, recipient, errorCodePrefix);
        return switch (channel) {
            case SMS -> {
                String phoneNumber = requireE164Phone(recipient.phoneNumber(), errorCodePrefix);
                yield new NotificationTestTarget(
                        fixedRecipient(RecipientType.PHONE_NUMBER, phoneNumber, channel),
                        "手机号 " + maskPhone(phoneNumber)
                );
            }
            case EMAIL -> {
                String emailAddress = requireEmail(recipient.emailAddress(), errorCodePrefix);
                yield new NotificationTestTarget(
                        fixedRecipient(RecipientType.EMAIL_ADDRESS, emailAddress, channel),
                        "邮箱 " + maskEmail(emailAddress)
                );
            }
            case DINGTALK, HTTP_CALLBACK -> {
                MessageChannelAccount account = repository.findEnabledChannelAccountById(
                                context.appId(),
                                context.tenantId(),
                                channel,
                                recipient.channelAccountId()
                        )
                        .orElseThrow(() -> error(
                                errorCodePrefix + "_CHANNEL_ACCOUNT_UNAVAILABLE",
                                "selected channel account is unavailable"
                        ));
                yield new NotificationTestTarget(
                        fixedRecipient(channel == MessageChannel.HTTP_CALLBACK ? RecipientType.HTTP_CALLBACK_TARGET : RecipientType.DINGTALK_GROUP,
                                channel == MessageChannel.HTTP_CALLBACK ? account.id().toString() : account.providerCode(), channel),
                        (channel == MessageChannel.HTTP_CALLBACK ? "HTTP 回调 " : "钉钉群 ") + account.accountName()
                );
            }
            case INBOX -> {
                if (context.actor().actorType() != PrincipalType.SYS_USER) {
                    throw invalidTarget(errorCodePrefix, "inbox live send requires a SYS_USER context");
                }
                yield new NotificationTestTarget(
                        fixedRecipient(
                                RecipientType.SYS_USER,
                                String.valueOf(context.actor().actorId()),
                                channel
                        ),
                        "当前系统用户"
                );
            }
        };
    }

    record Prepared(MessageRequestResult request, Map<Long, Long> claimedVersions, Set<Long> alreadyDispatched) {
        Prepared {
            Objects.requireNonNull(request, "request must not be null");
            claimedVersions = Map.copyOf(claimedVersions);
            alreadyDispatched = Set.copyOf(alreadyDispatched);
        }

        Prepared(MessageRequestResult request) {
            this(request, Map.of(), Set.of());
        }
    }

    NotificationTestSendExecution execute(
            NotificationTestTarget target,
            Function<NotificationTestTarget, Prepared> requestCreator,
            BiFunction<Long, Long, MessageDelivery> deliveryDispatcher
    ) {
        Objects.requireNonNull(target, "target must not be null");
        Prepared prepared = Objects.requireNonNull(requestCreator.apply(target), "request result must not be null");
        MessageRequestResult result = prepared.request();
        List<MessageDelivery> dispatched = new ArrayList<>();
        for (MessageDelivery delivery : result.deliveries()) {
            Long claimedVersion = prepared.claimedVersions().get(delivery.id());
            if (!prepared.alreadyDispatched().contains(delivery.id())
                    && (dispatchable(delivery) || (delivery.status() == MessageDeliveryStatus.SENDING
                            && delivery.versionNo().equals(claimedVersion)))) {
                dispatched.add(deliveryDispatcher.apply(delivery.id(), claimedVersion));
            } else {
                dispatched.add(delivery);
            }
        }
        return new NotificationTestSendExecution(result.request(), target.description(), dispatched);
    }

    static boolean dispatchable(MessageDelivery delivery) {
        return delivery.channel() != MessageChannel.HTTP_CALLBACK && (delivery.status() == MessageDeliveryStatus.PENDING
                || delivery.status() == MessageDeliveryStatus.RETRYING);
    }

    private static void validateRecipientShape(
            MessageChannel channel,
            TestMessageRecipient recipient,
            String errorCodePrefix
    ) {
        boolean hasPhone = recipient != null
                && recipient.phoneNumber() != null
                && !recipient.phoneNumber().isBlank();
        boolean hasEmail = recipient != null
                && recipient.emailAddress() != null
                && !recipient.emailAddress().isBlank();
        boolean hasAccount = recipient != null && recipient.channelAccountId() != null;
        boolean validShape = switch (channel) {
            case SMS -> hasPhone && !hasEmail && !hasAccount;
            case EMAIL -> !hasPhone && hasEmail && !hasAccount;
            case DINGTALK, HTTP_CALLBACK -> !hasPhone && !hasEmail && hasAccount;
            case INBOX -> !hasPhone && !hasEmail && !hasAccount;
        };
        if (!validShape) {
            throw invalidTarget(errorCodePrefix, "testRecipient does not match selected channel " + channel);
        }
    }

    private static RecipientStrategyBinding fixedRecipient(
            RecipientType recipientType,
            String recipientId,
            MessageChannel channel
    ) {
        Map<String, Object> recipient = new LinkedHashMap<>();
        recipient.put("recipientType", recipientType.name());
        recipient.put("recipientId", recipientId);
        recipient.put("channels", List.of(channel.name()));
        return new RecipientStrategyBinding(
                "FIXED_RECIPIENTS",
                List.of(channel),
                true,
                Map.of("recipients", List.of(recipient))
        );
    }

    private static String requireE164Phone(String phoneNumber, String errorCodePrefix) {
        String normalized = normalizeToE164(phoneNumber);
        if (normalized == null || !E164_PHONE_NUMBER.matcher(normalized).matches()) {
            throw invalidTarget(
                    errorCodePrefix,
                    "testRecipient.phoneNumber must be E.164 or mainland mobile, e.g. +8613850010000 / 13850010000"
            );
        }
        return normalized;
    }

    private static String requireEmail(String emailAddress, String errorCodePrefix) {
        String normalized = emailAddress == null ? null : emailAddress.trim();
        if (normalized == null) {
            throw invalidTarget(errorCodePrefix, "testRecipient.emailAddress must be a valid email address");
        }
        try {
            InternetAddress parsed = new InternetAddress(normalized, true);
            parsed.validate();
            if (!normalized.equals(parsed.getAddress())) {
                throw invalidTarget(
                        errorCodePrefix,
                        "testRecipient.emailAddress must contain only one email address"
                );
            }
            return normalized;
        } catch (AddressException exception) {
            throw invalidTarget(errorCodePrefix, "testRecipient.emailAddress must be a valid email address");
        }
    }

    private static String normalizeToE164(String phoneNumber) {
        if (phoneNumber == null || phoneNumber.isBlank()) {
            return null;
        }
        String trimmed = phoneNumber.trim().replaceAll("[\\s-]", "");
        if (trimmed.matches("^1\\d{10}$")) {
            return "+86" + trimmed;
        }
        if (trimmed.matches("^86\\d{11}$")) {
            return "+" + trimmed;
        }
        return trimmed;
    }

    private static String maskPhone(String phoneNumber) {
        if (phoneNumber.length() <= 6) {
            return "****";
        }
        return phoneNumber.substring(0, 4) + "****" + phoneNumber.substring(phoneNumber.length() - 4);
    }

    private static String maskEmail(String emailAddress) {
        int separator = emailAddress.indexOf('@');
        if (separator <= 1) {
            return "***" + emailAddress.substring(Math.max(separator, 0));
        }
        return emailAddress.substring(0, 1) + "***" + emailAddress.substring(separator);
    }

    private static NotificationException invalidTarget(String errorCodePrefix, String message) {
        return error(errorCodePrefix + "_TARGET_INVALID", message);
    }

    private static NotificationException error(String code, String message) {
        return new NotificationException(ErrorType.BAD_REQUEST, code, message);
    }
}
