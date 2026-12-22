package io.saasforge.notification.application.templateroute.region;

import io.saasforge.notification.application.templateroute.MessageTemplateRouteResolution;
import io.saasforge.notification.application.templateroute.MessageTemplateRouteStrategyDefinition;
import io.saasforge.notification.application.templateroute.ResolveMessageTemplateRouteCommand;
import io.saasforge.notification.application.templateroute.sms.SmsPhoneRegionClassifier;
import io.saasforge.notification.domain.MessageChannel;
import io.saasforge.notification.domain.RecipientType;
import io.saasforge.notification.port.ContactRegionResolverPort;
import io.saasforge.notification.port.MessageTemplateRouteStrategyResolverPort;
import io.saasforge.notification.port.SmsRecipientResolverPort;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

public final class ContactRegionTemplateRouteStrategyResolver implements MessageTemplateRouteStrategyResolverPort {

    public static final String STRATEGY_TYPE = "CONTACT_REGION";

    private static final List<MessageChannel> SUPPORTED_CHANNELS = List.of(MessageChannel.EMAIL, MessageChannel.SMS);
    private static final MessageTemplateRouteStrategyDefinition DEFINITION = new MessageTemplateRouteStrategyDefinition(
            STRATEGY_TYPE,
            "联系人地区",
            "按业务联系人地区选择邮件或短信模板",
            "notification",
            SUPPORTED_CHANNELS,
            Map.of()
    );

    private final List<ContactRegionResolverPort> regionResolvers;
    private final List<SmsRecipientResolverPort> smsRecipientResolvers;
    private final SmsPhoneRegionClassifier smsPhoneRegionClassifier;

    public ContactRegionTemplateRouteStrategyResolver(
            List<ContactRegionResolverPort> regionResolvers,
            List<SmsRecipientResolverPort> smsRecipientResolvers,
            SmsPhoneRegionClassifier smsPhoneRegionClassifier
    ) {
        this.regionResolvers = regionResolvers == null ? List.of() : List.copyOf(regionResolvers);
        this.smsRecipientResolvers = smsRecipientResolvers == null ? List.of() : List.copyOf(smsRecipientResolvers);
        this.smsPhoneRegionClassifier = Objects.requireNonNull(
                smsPhoneRegionClassifier,
                "smsPhoneRegionClassifier must not be null"
        );
    }

    @Override
    public MessageTemplateRouteStrategyDefinition definition() {
        return DEFINITION;
    }

    @Override
    public MessageTemplateRouteResolution resolve(ResolveMessageTemplateRouteCommand command) {
        Objects.requireNonNull(command, "command must not be null");
        MessageChannel channel = command.binding().channel();
        if (!SUPPORTED_CHANNELS.contains(channel) || !command.recipient().channels().contains(channel)) {
            return MessageTemplateRouteResolution.failed(
                    STRATEGY_TYPE,
                    "CONTACT_REGION_CHANNEL_UNSUPPORTED",
                    "CONTACT_REGION requires EMAIL or SMS binding and recipient"
            );
        }
        try {
            return resolvedBusinessRegion(command)
                    .or(() -> smsPhoneRegion(command))
                    .map(region -> MessageTemplateRouteResolution.resolved(STRATEGY_TYPE, region.routeKey()))
                    .orElseGet(() -> MessageTemplateRouteResolution.unmatched(
                            STRATEGY_TYPE,
                            "CONTACT_REGION_UNMATCHED",
                            "contact region cannot be resolved"
                    ));
        } catch (RuntimeException exception) {
            return MessageTemplateRouteResolution.failed(
                    STRATEGY_TYPE,
                    "CONTACT_REGION_RESOLUTION_FAILED",
                    "contact region resolver failed"
            );
        }
    }

    private Optional<TemplateRouteRegion> resolvedBusinessRegion(ResolveMessageTemplateRouteCommand command) {
        for (ContactRegionResolverPort resolver : regionResolvers) {
            Optional<TemplateRouteRegion> region = resolver.resolveRegion(command);
            if (region.isPresent()) {
                return region;
            }
        }
        return Optional.empty();
    }

    private Optional<TemplateRouteRegion> smsPhoneRegion(ResolveMessageTemplateRouteCommand command) {
        if (command.binding().channel() != MessageChannel.SMS) {
            return Optional.empty();
        }
        return directPhoneNumber(command)
                .or(() -> resolvedPhoneNumber(command))
                .flatMap(phoneNumber -> smsPhoneRegionClassifier.classify(phoneNumber)
                        .map(region -> TemplateRouteRegion.valueOf(region.name())));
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
        for (SmsRecipientResolverPort resolver : smsRecipientResolvers) {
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
