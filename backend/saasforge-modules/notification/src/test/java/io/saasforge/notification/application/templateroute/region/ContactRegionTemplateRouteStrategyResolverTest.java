package io.saasforge.notification.application.templateroute.region;

import io.saasforge.notification.application.TemplateBinding;
import io.saasforge.notification.application.TemplateRouteStrategyBinding;
import io.saasforge.notification.application.recipient.ResolvedMessageRecipient;
import io.saasforge.notification.application.templateroute.MessageTemplateRouteResolution;
import io.saasforge.notification.application.templateroute.MessageTemplateRouteResolutionStatus;
import io.saasforge.notification.application.templateroute.ResolveMessageTemplateRouteCommand;
import io.saasforge.notification.domain.MessageChannel;
import io.saasforge.notification.domain.MessageTriggerKey;
import io.saasforge.notification.domain.RecipientType;
import io.saasforge.notification.port.SmsRecipientResolverPort;
import io.saasforge.security.AppContext;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityDataScope;
import io.saasforge.security.SecurityRoles;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class ContactRegionTemplateRouteStrategyResolverTest {

    private static final String ADDRESS_HASH =
            "abcdef0123456789abcdef0123456789abcdef0123456789abcdef0123456789";

    @Test
    void resolvesEmailRouteFromBusinessRegionResolver() {
        ContactRegionTemplateRouteStrategyResolver resolver = new ContactRegionTemplateRouteStrategyResolver(
                List.of(command -> Optional.of(TemplateRouteRegion.HONG_KONG)),
                List.of(),
                new io.saasforge.notification.application.templateroute.sms.DefaultSmsPhoneRegionClassifier()
        );

        MessageTemplateRouteResolution resolution = resolver.resolve(emailCommand());

        assertThat(resolution.status()).isEqualTo(MessageTemplateRouteResolutionStatus.RESOLVED);
        assertThat(resolution.routeKey()).isEqualTo("HONG_KONG");
    }

    @Test
    void doesNotInferEmailRegionWhenNoBusinessResolverMatches() {
        ContactRegionTemplateRouteStrategyResolver resolver = new ContactRegionTemplateRouteStrategyResolver(
                List.of(),
                List.of(),
                new io.saasforge.notification.application.templateroute.sms.DefaultSmsPhoneRegionClassifier()
        );

        MessageTemplateRouteResolution resolution = resolver.resolve(emailCommand());

        assertThat(resolution.status()).isEqualTo(MessageTemplateRouteResolutionStatus.UNMATCHED);
        assertThat(resolution.errorCode()).isEqualTo("CONTACT_REGION_UNMATCHED");
    }

    @Test
    void fallsBackToSmsRecipientPhoneRegion() {
        SmsRecipientResolverPort smsResolver = (tenantId, sourceAppId, recipientType, recipientId, addressHash) ->
                Optional.of("+85261234567");
        ContactRegionTemplateRouteStrategyResolver resolver = new ContactRegionTemplateRouteStrategyResolver(
                List.of(),
                List.of(smsResolver),
                new io.saasforge.notification.application.templateroute.sms.DefaultSmsPhoneRegionClassifier()
        );

        MessageTemplateRouteResolution resolution = resolver.resolve(protectedSmsCommand());

        assertThat(resolution.status()).isEqualTo(MessageTemplateRouteResolutionStatus.RESOLVED);
        assertThat(resolution.routeKey()).isEqualTo("HONG_KONG");
    }

    @Test
    void exposesEmailAndSmsStrategyDefinition() {
        ContactRegionTemplateRouteStrategyResolver resolver = new ContactRegionTemplateRouteStrategyResolver(
                List.of(),
                List.of(),
                new io.saasforge.notification.application.templateroute.sms.DefaultSmsPhoneRegionClassifier()
        );

        assertThat(resolver.definition().strategyType()).isEqualTo("CONTACT_REGION");
        assertThat(resolver.definition().supportedChannels())
                .containsExactly(MessageChannel.EMAIL, MessageChannel.SMS);
    }

    private static ResolveMessageTemplateRouteCommand emailCommand() {
        return command(
                MessageChannel.EMAIL,
                MessageTriggerKey.event("partner.channel-onboarding-submitted", 1),
                new ResolvedMessageRecipient(
                        RecipientType.EMAIL_ADDRESS,
                        "channel-onboarding-application:2001:email",
                        ADDRESS_HASH,
                        "p***@example.com",
                        List.of(MessageChannel.EMAIL),
                        "SERVICE_REQUEST_APPLICANT",
                        false
                )
        );
    }

    private static ResolveMessageTemplateRouteCommand protectedSmsCommand() {
        return command(
                MessageChannel.SMS,
                MessageTriggerKey.event("verification.sms-code-requested", 1),
                new ResolvedMessageRecipient(
                        RecipientType.PHONE_NUMBER,
                        "1001",
                        ADDRESS_HASH,
                        "+852****4567",
                        List.of(MessageChannel.SMS),
                        "VERIFICATION_CHALLENGE_RECIPIENT",
                        false
                )
        );
    }

    private static ResolveMessageTemplateRouteCommand command(
            MessageChannel channel,
            MessageTriggerKey triggerKey,
            ResolvedMessageRecipient recipient
    ) {
        return new ResolveMessageTemplateRouteCommand(
                adminContext(),
                "trigger-1",
                triggerKey,
                "channel_onboarding_application",
                "2001",
                new TemplateBinding(
                        channel,
                        channel == MessageChannel.EMAIL
                                ? "partner_channel_onboarding_submitted_email"
                                : "verification_sms_code",
                        true,
                        new TemplateRouteStrategyBinding("CONTACT_REGION", true, Map.of()),
                        List.of(),
                        null
                ),
                recipient,
                Map.of("code", "123456"),
                Map.of()
        );
    }

    private static SecurityContext adminContext() {
        return new SecurityContext(
                new TenantContext(1L, "platform", "PLATFORM", "Platform Console", 1),
                new AppContext(1L, "app-one", "App One", 0L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 1001L, "Admin", "INTERNAL"),
                Set.of(SecurityRoles.SUPER_ADMIN),
                Set.of("*"),
                List.of(new SecurityDataScope("*", DataScopeType.ALL, null)),
                "trace-route-test"
        );
    }
}
