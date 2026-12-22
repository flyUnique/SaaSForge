package io.saasforge.notification.application.templateroute.sms;

import io.saasforge.notification.application.templateroute.MessageTemplateRouteResolution;
import io.saasforge.notification.application.templateroute.MessageTemplateRouteStrategyDefinition;
import io.saasforge.notification.application.templateroute.ResolveMessageTemplateRouteCommand;
import io.saasforge.notification.domain.MessageChannel;
import io.saasforge.notification.domain.RecipientType;
import io.saasforge.notification.port.MessageTemplateRouteStrategyResolverPort;
import io.saasforge.notification.port.SmsRecipientResolverPort;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

public final class SmsRegionTemplateRouteStrategyResolver implements MessageTemplateRouteStrategyResolverPort {

    public static final String STRATEGY_TYPE = "SMS_REGION";

    private static final MessageTemplateRouteStrategyDefinition DEFINITION = new MessageTemplateRouteStrategyDefinition(
            STRATEGY_TYPE,
            "短信地区",
            "按短信收件人地区选择模板",
            "notification",
            List.of(MessageChannel.SMS),
            Map.of()
    );

    private final List<SmsRecipientResolverPort> recipientResolvers;
    private final SmsPhoneRegionClassifier classifier;

    public SmsRegionTemplateRouteStrategyResolver(
            List<SmsRecipientResolverPort> recipientResolvers,
            SmsPhoneRegionClassifier classifier
    ) {
        this.recipientResolvers = recipientResolvers == null ? List.of() : List.copyOf(recipientResolvers);
        this.classifier = Objects.requireNonNull(classifier, "classifier must not be null");
    }

    @Override
    public MessageTemplateRouteStrategyDefinition definition() {
        return DEFINITION;
    }

    @Override
    public MessageTemplateRouteResolution resolve(ResolveMessageTemplateRouteCommand command) {
        Objects.requireNonNull(command, "command must not be null");
        if (command.binding().channel() != MessageChannel.SMS
                || !command.recipient().channels().contains(MessageChannel.SMS)) {
            return MessageTemplateRouteResolution.failed(
                    STRATEGY_TYPE,
                    "SMS_REGION_CHANNEL_UNSUPPORTED",
                    "SMS_REGION requires SMS binding and recipient"
            );
        }
        Optional<String> phoneNumber = directPhoneNumber(command).or(() -> resolvedPhoneNumber(command));
        if (phoneNumber.isEmpty()) {
            return MessageTemplateRouteResolution.failed(
                    STRATEGY_TYPE,
                    "SMS_REGION_PHONE_UNRESOLVED",
                    "SMS recipient phone number cannot be resolved"
            );
        }
        return classifier.classify(phoneNumber.get())
                .map(region -> MessageTemplateRouteResolution.resolved(STRATEGY_TYPE, region.routeKey()))
                .orElseGet(() -> MessageTemplateRouteResolution.unmatched(
                        STRATEGY_TYPE,
                        "SMS_REGION_UNMATCHED",
                        "SMS recipient region is unsupported"
                ));
    }

    private static Optional<String> directPhoneNumber(ResolveMessageTemplateRouteCommand command) {
        if (command.recipient().recipientType() == RecipientType.PHONE_NUMBER
                && command.recipient().directAddressAllowed()
                && command.recipient().recipientId() != null
                && !command.recipient().recipientId().isBlank()) {
            return Optional.of(command.recipient().recipientId());
        }
        return Optional.empty();
    }

    private Optional<String> resolvedPhoneNumber(ResolveMessageTemplateRouteCommand command) {
        for (SmsRecipientResolverPort resolver : recipientResolvers) {
            Optional<String> resolved = resolver.resolvePhoneNumber(
                    command.context().tenantId(),
                    command.context().appId(),
                    command.recipient().recipientType(),
                    command.recipient().recipientId(),
                    command.recipient().addressHash()
            );
            if (resolved.isPresent()) {
                return resolved;
            }
        }
        return Optional.empty();
    }
}
