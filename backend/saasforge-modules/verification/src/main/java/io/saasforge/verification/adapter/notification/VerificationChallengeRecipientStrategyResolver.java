package io.saasforge.verification.adapter.notification;

import io.saasforge.notification.application.recipient.MessageRecipientStrategyDefinition;
import io.saasforge.notification.application.recipient.RecipientStrategyExample;
import io.saasforge.notification.application.recipient.RecipientStrategyBinding;
import io.saasforge.notification.application.recipient.RecipientStrategyResolution;
import io.saasforge.notification.application.recipient.RecipientStrategyResolutionStatus;
import io.saasforge.notification.application.recipient.RecipientStrategyResolutionSummary;
import io.saasforge.notification.application.recipient.RecipientStrategyTriggerReference;
import io.saasforge.notification.application.recipient.ResolvedMessageRecipient;
import io.saasforge.notification.application.recipient.ResolveMessageRecipientsCommand;
import io.saasforge.notification.domain.MessageChannel;
import io.saasforge.notification.domain.MessageTriggerKind;
import io.saasforge.notification.domain.RecipientType;
import io.saasforge.notification.port.MessageRecipientStrategyResolverPort;
import io.saasforge.verification.domain.VerificationChannel;
import io.saasforge.verification.domain.VerificationChallenge;
import io.saasforge.verification.port.VerificationRepository;

import java.util.List;
import java.util.Map;
import java.util.Objects;

public class VerificationChallengeRecipientStrategyResolver implements MessageRecipientStrategyResolverPort {

    public static final String STRATEGY_TYPE = "VERIFICATION_CHALLENGE_RECIPIENT";

    private static final MessageRecipientStrategyDefinition DEFINITION = new MessageRecipientStrategyDefinition(
            STRATEGY_TYPE,
            "Verification challenge recipient",
            "Resolves the verification challenge recipient referenced by the trigger id",
            "verification",
            List.of(MessageChannel.SMS, MessageChannel.EMAIL),
            List.of(MessageChannel.SMS, MessageChannel.EMAIL),
            Map.of(),
            false,
            Map.of(),
            noConfigUiSchema(),
            List.of(
                    new RecipientStrategyTriggerReference(
                            MessageTriggerKind.EVENT,
                            "verification.sms-code-requested",
                            1,
                            null
                    ),
                    new RecipientStrategyTriggerReference(
                            MessageTriggerKind.EVENT,
                            "verification.email-code-requested",
                            1,
                            null
                    )
            ),
            List.of(new RecipientStrategyExample(
                    "验证码挑战收件人",
                    "按 verification challenge 的触发上下文解析手机号或邮箱",
                    Map.of()
            )),
            List.of("该策略只能用于 verification 验证码请求事件")
    );

    private final VerificationRepository repository;

    public VerificationChallengeRecipientStrategyResolver(VerificationRepository repository) {
        this.repository = Objects.requireNonNull(repository, "repository must not be null");
    }

    @Override
    public MessageRecipientStrategyDefinition definition() {
        return DEFINITION;
    }

    @Override
    public void validateConfigPayload(RecipientStrategyBinding binding) {
        if (!binding.configPayload().isEmpty()) {
            throw new IllegalArgumentException("verification challenge recipient strategy does not accept config");
        }
        if (!binding.channels().isEmpty()
                && binding.channels().stream().anyMatch(channel -> channel != MessageChannel.SMS
                && channel != MessageChannel.EMAIL)) {
            throw new IllegalArgumentException("verification challenge recipient strategy only supports SMS and EMAIL");
        }
    }

    @Override
    public RecipientStrategyResolution resolve(ResolveMessageRecipientsCommand command) {
        Objects.requireNonNull(command, "command must not be null");
        VerificationChannel channel = verificationChannel(command.triggerKey());
        if (channel == null || !command.requestedChannels().contains(messageChannel(channel))) {
            return empty(command.requestedChannels());
        }
        Long challengeId = challengeId(command.triggerId());
        if (challengeId == null) {
            return empty(command.requestedChannels());
        }
        return repository.findChallengeById(command.context().tenantId(), challengeId)
                .filter(challenge -> challenge.channel() == channel)
                .filter(challenge -> Objects.equals(challenge.bizType(), command.bizType()))
                .filter(challenge -> challenge.bizId() == null || Objects.equals(challenge.bizId(), command.bizId()))
                .map(challenge -> resolved(command.requestedChannels(), channel, challenge))
                .orElseGet(() -> empty(command.requestedChannels()));
    }

    private static RecipientStrategyResolution resolved(
            List<MessageChannel> requestedChannels,
            VerificationChannel channel,
            VerificationChallenge challenge
    ) {
        ResolvedMessageRecipient recipient = new ResolvedMessageRecipient(
                recipientType(channel),
                String.valueOf(challenge.id()),
                challenge.recipientHash(),
                challenge.recipientMask(),
                List.of(messageChannel(channel)),
                STRATEGY_TYPE,
                false
        );
        return new RecipientStrategyResolution(
                List.of(recipient),
                new RecipientStrategyResolutionSummary(
                        STRATEGY_TYPE,
                        requestedChannels,
                        1,
                        RecipientStrategyResolutionStatus.RESOLVED,
                        null,
                        null
                )
        );
    }

    private static VerificationChannel verificationChannel(io.saasforge.notification.domain.MessageTriggerKey triggerKey) {
        if (NotificationVerificationNotificationPort.SMS_CODE_REQUESTED_TRIGGER.equals(triggerKey)) {
            return VerificationChannel.SMS;
        }
        if (NotificationVerificationNotificationPort.EMAIL_CODE_REQUESTED_TRIGGER.equals(triggerKey)) {
            return VerificationChannel.EMAIL;
        }
        return null;
    }

    private static MessageChannel messageChannel(VerificationChannel channel) {
        return switch (channel) {
            case SMS -> MessageChannel.SMS;
            case EMAIL -> MessageChannel.EMAIL;
        };
    }

    private static RecipientType recipientType(VerificationChannel channel) {
        return switch (channel) {
            case SMS -> RecipientType.PHONE_NUMBER;
            case EMAIL -> RecipientType.EMAIL_ADDRESS;
        };
    }

    private static RecipientStrategyResolution empty(List<MessageChannel> requestedChannels) {
        return new RecipientStrategyResolution(
                List.of(),
                new RecipientStrategyResolutionSummary(
                        STRATEGY_TYPE,
                        requestedChannels,
                        0,
                        RecipientStrategyResolutionStatus.EMPTY,
                        null,
                        null
                )
        );
    }

    private static Long challengeId(String triggerId) {
        if (triggerId == null || triggerId.isBlank()) {
            return null;
        }
        String rawChallengeId = triggerId;
        int separator = triggerId.indexOf(':');
        if (separator >= 0) {
            rawChallengeId = triggerId.substring(0, separator);
        }
        try {
            return Long.valueOf(rawChallengeId);
        } catch (NumberFormatException exception) {
            return null;
        }
    }

    private static Map<String, Object> noConfigUiSchema() {
        return Map.of(
                "editor", "NONE",
                "hidden", true,
                "emptyText", "该策略无需配置，会根据触发上下文解析收件人"
        );
    }
}
