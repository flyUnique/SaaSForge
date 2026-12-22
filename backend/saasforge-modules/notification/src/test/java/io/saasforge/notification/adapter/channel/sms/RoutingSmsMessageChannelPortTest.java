package io.saasforge.notification.adapter.channel.sms;

import io.saasforge.notification.domain.MessageChannel;
import io.saasforge.notification.domain.RecipientType;
import io.saasforge.notification.port.SendMessageCommand;
import io.saasforge.notification.port.SendMessageResult;
import io.saasforge.notification.port.SmsProviderSendMode;
import io.saasforge.notification.port.SmsRecipientResolverPort;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Predicate;

import static org.assertj.core.api.Assertions.assertThat;

class RoutingSmsMessageChannelPortTest {

    @Test
    void routesByExplicitProviderRouteBeforePhoneRegion() {
        RecordingSender domestic = new RecordingSender(
                "aliyun-domestic-sms",
                "ALIYUN_DOMESTIC",
                context -> context.isMainlandChinaNumber()
        );
        RecordingSender global = new RecordingSender(
                "aliyun-global-sms",
                "ALIYUN_GLOBAL",
                context -> "ALIYUN_GLOBAL".equals(context.command().providerRoute())
        );
        RoutingSmsMessageChannelPort port = router(List.of(domestic, global), emptyResolver());

        SendMessageResult result = port.send(command("+8615850570616", "ALIYUN_GLOBAL"));

        assertThat(result.accepted()).isTrue();
        assertThat(result.actualProviderCode()).isEqualTo("aliyun-global-sms");
        assertThat(global.sent).singleElement()
                .extracting(SmsSenderContext::phoneNumber)
                .isEqualTo("+8615850570616");
        assertThat(domestic.sent).isEmpty();
    }

    @Test
    void routesNonMainlandE164PhoneToInternationalSender() {
        RecordingSender domestic = new RecordingSender(
                "aliyun-domestic-sms",
                "ALIYUN_DOMESTIC",
                SmsSenderContext::isMainlandChinaNumber
        );
        RecordingSender global = new RecordingSender(
                "aliyun-global-sms",
                "ALIYUN_GLOBAL",
                SmsSenderContext::isInternationalNumber
        );
        RoutingSmsMessageChannelPort port = router(List.of(domestic, global), emptyResolver());

        SendMessageResult result = port.send(command("+85251234567", null));

        assertThat(result.accepted()).isTrue();
        assertThat(result.actualProviderCode()).isEqualTo("aliyun-global-sms");
        assertThat(global.sent).singleElement()
                .extracting(SmsSenderContext::phoneNumber)
                .isEqualTo("+85251234567");
        assertThat(domestic.sent).isEmpty();
    }

    @Test
    void normalizesMainlandLocalPhoneBeforeRouting() {
        RecordingSender domestic = new RecordingSender(
                "aliyun-domestic-sms",
                "ALIYUN_DOMESTIC",
                SmsSenderContext::isMainlandChinaNumber
        );
        RecordingSender global = new RecordingSender(
                "aliyun-global-sms",
                "ALIYUN_GLOBAL",
                SmsSenderContext::isInternationalNumber
        );
        RoutingSmsMessageChannelPort port = router(List.of(domestic, global), emptyResolver());

        SendMessageResult result = port.send(command("15850570616", null));

        assertThat(result.accepted()).isTrue();
        assertThat(result.actualProviderCode()).isEqualTo("aliyun-domestic-sms");
        assertThat(domestic.sent).singleElement()
                .extracting(SmsSenderContext::phoneNumber)
                .isEqualTo("+8615850570616");
        assertThat(global.sent).isEmpty();
    }

    @Test
    void usesResolvedPhoneBeforeDirectRecipientAddress() {
        RecordingSender global = new RecordingSender(
                "aliyun-global-sms",
                "ALIYUN_GLOBAL",
                SmsSenderContext::isInternationalNumber
        );
        SmsRecipientResolverPort resolver = (tenantId, sourceAppId, recipientType, recipientId, addressHash) ->
                Long.valueOf(1L).equals(sourceAppId) ? Optional.of("+85251234567") : Optional.empty();
        RoutingSmsMessageChannelPort port = router(List.of(global), resolver);

        SendMessageResult result = port.send(command("+8615850570616", null));

        assertThat(result.accepted()).isTrue();
        assertThat(global.sent).singleElement()
                .extracting(SmsSenderContext::phoneNumber)
                .isEqualTo("+85251234567");
    }

    @Test
    void rejectsWhenNoSenderSupportsDelivery() {
        RecordingSender sender = new RecordingSender("disabled-sms", "DISABLED", context -> false);
        RoutingSmsMessageChannelPort port = router(List.of(sender), emptyResolver());

        SendMessageResult result = port.send(command("+85251234567", null));

        assertThat(result.accepted()).isFalse();
        assertThat(result.errorCode()).isEqualTo("SMS_PROVIDER_UNAVAILABLE");
        assertThat(sender.sent).isEmpty();
    }

    @Test
    void rejectsInvalidOrUnresolvedPhoneBeforeRouting() {
        RecordingSender sender = new RecordingSender("aliyun-global-sms", "ALIYUN_GLOBAL", context -> true);
        RoutingSmsMessageChannelPort port = router(List.of(sender), emptyResolver());

        SendMessageResult result = port.send(command("bad-phone", null));

        assertThat(result.accepted()).isFalse();
        assertThat(result.errorCode()).isEqualTo("SMS_RECIPIENT_INVALID");
        assertThat(sender.sent).isEmpty();
    }

    @Test
    void refusesToReplaceThePinnedManagedRouteWhenTheSenderIsUnavailable() {
        var fallback = new RecordingSender("legacy", "OTHER_SMS", context -> true);
        var router = router(List.of(fallback), emptyResolver());
        var command = command("+85251234567", null);

        var pinned = router.preparePinnedSms(command, "TENCENT_CLOUD");
        assertThat(pinned.managed()).isTrue();
        assertThat(pinned.send(null).errorCode()).isEqualTo("SMS_PINNED_PROVIDER_UNAVAILABLE");
        assertThat(fallback.sent).isEmpty();

        assertThat(router.send(command).actualProviderCode()).isEqualTo("legacy");
        assertThat(fallback.sent).hasSize(1);
    }

    private static RoutingSmsMessageChannelPort router(
            List<SmsSender> senders,
            SmsRecipientResolverPort resolver
    ) {
        return new RoutingSmsMessageChannelPort("sms-router", List.of(resolver), senders);
    }

    private static SmsRecipientResolverPort emptyResolver() {
        return (tenantId, sourceAppId, recipientType, recipientId, addressHash) -> Optional.empty();
    }

    private static SendMessageCommand command(String recipientId, String providerRoute) {
        return new SendMessageCommand(
                1L,
                1L,
                3001L,
                MessageChannel.SMS,
                "sms-router",
                null,
                RecipientType.PHONE_NUMBER,
                recipientId,
                "phone-hash",
                "157****2637",
                true,
                null,
                "Your code is 123456.",
                null,
                null,
                Map.of(),
                "trace-1",
                SmsProviderSendMode.DIRECT_CONTENT,
                providerRoute,
                Map.of()
        );
    }

    private static final class RecordingSender implements SmsSender {

        private final String providerCode;
        private final String providerRoute;
        private final Predicate<SmsSenderContext> supports;
        private final List<SmsSenderContext> sent = new ArrayList<>();

        private RecordingSender(String providerCode, String providerRoute, Predicate<SmsSenderContext> supports) {
            this.providerCode = providerCode;
            this.providerRoute = providerRoute;
            this.supports = supports;
        }

        @Override
        public String providerCode() {
            return providerCode;
        }

        @Override
        public String providerRoute() {
            return providerRoute;
        }

        @Override
        public boolean supports(SmsSenderContext context) {
            return supports.test(context);
        }

        @Override
        public SendMessageResult send(SmsSenderContext context) {
            sent.add(context);
            return new SendMessageResult(true, providerCode + "-1", "ACCEPTED", null, null, providerCode);
        }
    }
}
