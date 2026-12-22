package io.saasforge.notification.adapter.channel.sms.tencent;

import io.saasforge.notification.adapter.channel.sms.SmsSenderContext;
import io.saasforge.notification.domain.MessageChannel;
import io.saasforge.notification.domain.RecipientType;
import io.saasforge.notification.port.SendMessageCommand;
import io.saasforge.notification.port.SendMessageResult;
import io.saasforge.notification.port.SmsProviderSendMode;
import io.saasforge.notification.port.SmsRecipientResolverPort;
import io.saasforge.notification.port.sms.tencent.TencentCloudSmsRequest;
import io.saasforge.notification.port.sms.tencent.TencentCloudSmsResponse;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class TencentCloudSmsMessageChannelPortTest {

    @Test
    void sendsOneE164RecipientWithConfiguredTemplateParameters() {
        RecordingGateway gateway = new RecordingGateway(new TencentCloudSmsResponse("serial-1", "Ok", "accepted"));
        TencentCloudSmsMessageChannelPort port = new TencentCloudSmsMessageChannelPort(
                properties(Map.of(
                        "recipient-1", "+85251234567",
                        "phone-hash-1", "+85259876543"
                )),
                gateway
        );

        SendMessageResult result = port.send(command(
                MessageChannel.SMS,
                "recipient-1",
                "phone-hash-1",
                "template-100",
                ordered("customer", "Ada", "date", "2026-07-31")
        ));

        assertThat(result).isEqualTo(new SendMessageResult(true, "serial-1", "Ok", null, null));
        assertThat(gateway.callCount).isEqualTo(1);
        assertThat(gateway.request).isEqualTo(new TencentCloudSmsRequest(
                "1400123456", "+85251234567", "template-100", List.of("Ada", "2026-07-31"),
                "SaaSForge", "SAASFORGE", "trace-1"
        ));
    }

    @Test
    void sendsToDirectE164RecipientIdWhenNoResolverMapsIt() {
        RecordingGateway gateway = new RecordingGateway(new TencentCloudSmsResponse("serial-1", "Ok", "accepted"));
        TencentCloudSmsMessageChannelPort port = new TencentCloudSmsMessageChannelPort(properties(Map.of()), gateway);

        SendMessageResult result = port.send(command(
                MessageChannel.SMS,
                "+85251234567",
                null,
                "template-100",
                ordered("code", "123456"),
                true
        ));

        assertThat(result.accepted()).isTrue();
        assertThat(gateway.request.phoneNumber()).isEqualTo("+85251234567");
    }

    @Test
    void rejectsDirectE164RecipientIdWithoutExplicitAuthorization() {
        RecordingGateway gateway = new RecordingGateway(new TencentCloudSmsResponse("serial-1", "Ok", "accepted"));
        TencentCloudSmsMessageChannelPort port = new TencentCloudSmsMessageChannelPort(properties(Map.of()), gateway);

        SendMessageResult result = port.send(command(
                MessageChannel.SMS,
                "+85251234567",
                null,
                "template-100",
                ordered("code", "123456"),
                false
        ));

        assertThat(result.accepted()).isFalse();
        assertThat(result.errorCode()).isEqualTo("SMS_RECIPIENT_INVALID");
        assertThat(gateway.callCount).isZero();
    }

    @Test
    void sendsRecipientResolvedByBusinessResolver() {
        RecordingGateway gateway = new RecordingGateway(new TencentCloudSmsResponse("serial-1", "Ok", "accepted"));
        SmsRecipientResolverPort resolver = (tenantId, sourceAppId, recipientType, recipientId, addressHash) ->
                "partner-phone:1001".equals(recipientId) && Long.valueOf(1L).equals(sourceAppId)
                        ? java.util.Optional.of("+85251234567")
                        : java.util.Optional.empty();
        TencentCloudSmsMessageChannelPort port = new TencentCloudSmsMessageChannelPort(
                properties(Map.of()), gateway, List.of(resolver));

        SendMessageResult result = port.send(command(
                MessageChannel.SMS,
                "partner-phone:1001",
                "partner-phone-hash",
                "template-100",
                ordered("code", "123456")
        ));

        assertThat(result.accepted()).isTrue();
        assertThat(gateway.request.phoneNumber()).isEqualTo("+85251234567");
    }

    @Test
    void rejectsUnmappedRecipientWithoutCallingGateway() {
        RecordingGateway gateway = new RecordingGateway(new TencentCloudSmsResponse("serial-1", "Ok", "accepted"));
        TencentCloudSmsMessageChannelPort port = new TencentCloudSmsMessageChannelPort(properties(Map.of()), gateway);

        SendMessageResult result = port.send(command(
                MessageChannel.SMS, "unknown-recipient", "unknown-hash", "template-100", ordered()
        ));

        assertThat(result).isEqualTo(new SendMessageResult(
                false, null, "REJECTED", "SMS_RECIPIENT_INVALID", "SMS recipient is not configured or invalid"
        ));
        assertThat(gateway.callCount).isZero();
        assertThat(gateway.request).isNull();
    }

    @Test
    void rejectsRecipientThatIsNotE164WithoutCallingGateway() {
        RecordingGateway gateway = new RecordingGateway(new TencentCloudSmsResponse("serial-1", "Ok", "accepted"));
        TencentCloudSmsMessageChannelPort port = new TencentCloudSmsMessageChannelPort(
                properties(Map.of("recipient-1", "51234567")), gateway);

        SendMessageResult result = port.send(command(
                MessageChannel.SMS, "recipient-1", null, "template-100", ordered()
        ));

        assertThat(result).isEqualTo(new SendMessageResult(
                false, null, "REJECTED", "SMS_RECIPIENT_INVALID", "SMS recipient is not configured or invalid"
        ));
        assertThat(gateway.callCount).isZero();
        assertThat(gateway.request).isNull();
    }

    @Test
    void rejectsNonSmsChannelWithoutCallingGateway() {
        RecordingGateway gateway = new RecordingGateway(new TencentCloudSmsResponse("serial-1", "Ok", "accepted"));
        TencentCloudSmsMessageChannelPort port = new TencentCloudSmsMessageChannelPort(
                properties(Map.of("recipient-1", "+85251234567")), gateway);

        SendMessageResult result = port.send(command(
                MessageChannel.EMAIL, "recipient-1", null, "template-100", ordered()
        ));

        assertThat(result).isEqualTo(new SendMessageResult(
                false, null, "REJECTED", "SMS_CHANNEL_MISMATCH", "SMS channel received a non-SMS delivery"
        ));
        assertThat(gateway.callCount).isZero();
        assertThat(gateway.request).isNull();
    }

    @Test
    void rejectsMissingTemplateIdWithoutCallingGateway() {
        RecordingGateway gateway = new RecordingGateway(new TencentCloudSmsResponse("serial-1", "Ok", "accepted"));
        TencentCloudSmsMessageChannelPort port = new TencentCloudSmsMessageChannelPort(
                properties(Map.of("recipient-1", "+85251234567")), gateway);

        SendMessageResult result = port.send(command(
                MessageChannel.SMS, "recipient-1", null, " ", ordered()
        ));

        assertThat(result).isEqualTo(new SendMessageResult(
                false, null, "REJECTED", "SMS_TEMPLATE_ID_MISSING", "SMS provider template ID is required"
        ));
        assertThat(gateway.callCount).isZero();
        assertThat(gateway.request).isNull();
    }

    @Test
    void returnsGenericFailureWhenTencentDoesNotAcceptRequest() {
        RecordingGateway gateway = new RecordingGateway(new TencentCloudSmsResponse("serial-2", "FailedOperation", "provider detail"));
        TencentCloudSmsMessageChannelPort port = new TencentCloudSmsMessageChannelPort(
                properties(Map.of("recipient-1", "+85251234567")), gateway);

        SendMessageResult result = port.send(command(
                MessageChannel.SMS, "recipient-1", null, "template-100", ordered()
        ));

        assertThat(result).isEqualTo(new SendMessageResult(
                false, "serial-2", "FailedOperation", "SMS_SEND_FAILED", "Tencent Cloud SMS delivery failed"
        ));
    }

    @Test
    void returnsGenericFailureWhenGatewayThrows() {
        TencentCloudSmsMessageChannelPort port = new TencentCloudSmsMessageChannelPort(
                properties(Map.of("recipient-1", "+85251234567")),
                request -> {
                    throw new IllegalStateException("provider detail");
                }
        );

        SendMessageResult result = port.send(command(
                MessageChannel.SMS, "recipient-1", null, "template-100", ordered()
        ));

        assertThat(result).isEqualTo(new SendMessageResult(
                false, null, "REJECTED", "SMS_SEND_FAILED", "Tencent Cloud SMS delivery failed"
        ));
    }

    @Test
    void sendsFromResolvedRouterContextAsSmsSender() {
        RecordingGateway gateway = new RecordingGateway(new TencentCloudSmsResponse("serial-1", "Ok", "accepted"));
        TencentCloudSmsMessageChannelPort sender = new TencentCloudSmsMessageChannelPort(properties(Map.of()), gateway);

        SendMessageCommand command = new SendMessageCommand(
                1L,
                1L,
                2001L,
                MessageChannel.SMS,
                "sms-router",
                null,
                RecipientType.PHONE_NUMBER,
                "opaque-recipient",
                "phone-hash",
                "+852****4567",
                false,
                null,
                "payment reminder",
                "template-100",
                null,
                ordered("code", "123456"),
                "trace-1",
                SmsProviderSendMode.TEMPLATE_CODE,
                "TENCENT_CLOUD",
                Map.of()
        );

        SendMessageResult result = sender.send(new SmsSenderContext(command, "+85251234567"));

        assertThat(sender.providerRoute()).isEqualTo("TENCENT_CLOUD");
        assertThat(sender.supports(new SmsSenderContext(command, "+85251234567"))).isTrue();
        assertThat(result.accepted()).isTrue();
        assertThat(gateway.request.phoneNumber()).isEqualTo("+85251234567");
    }

    private static TencentCloudSmsProperties properties(Map<String, String> recipientPhoneNumbers) {
        TencentCloudSmsProperties properties = new TencentCloudSmsProperties();
        properties.setSdkAppId("1400123456");
        properties.setSign("SaaSForge");
        properties.setSenderId("SAASFORGE");
        properties.setRecipientPhoneNumbers(recipientPhoneNumbers);
        return properties;
    }

    private static SendMessageCommand command(
            MessageChannel channel,
            String recipientId,
            String recipientAddressHash,
            String providerTemplateId,
            Map<String, String> variables
    ) {
        return command(channel, recipientId, recipientAddressHash, providerTemplateId, variables, false);
    }

    private static SendMessageCommand command(
            MessageChannel channel,
            String recipientId,
            String recipientAddressHash,
            String providerTemplateId,
            Map<String, String> variables,
            boolean directRecipientAddressAllowed
    ) {
        return new SendMessageCommand(
                1L,
                1L,
                2001L,
                channel,
                "tencent-cloud-sms",
                null,
                RecipientType.PHONE_NUMBER,
                recipientId,
                recipientAddressHash,
                "+852****4567",
                directRecipientAddressAllowed,
                null,
                "payment reminder",
                providerTemplateId,
                null,
                variables,
                "trace-1"
        );
    }

    private static Map<String, String> ordered(String... values) {
        Map<String, String> variables = new LinkedHashMap<>();
        for (int index = 0; index < values.length; index += 2) {
            variables.put(values[index], values[index + 1]);
        }
        return variables;
    }

    private static final class RecordingGateway implements TencentCloudSmsGateway {

        private final TencentCloudSmsResponse response;
        private int callCount;
        private TencentCloudSmsRequest request;

        private RecordingGateway(TencentCloudSmsResponse response) {
            this.response = response;
        }

        @Override
        public TencentCloudSmsResponse send(TencentCloudSmsRequest request) {
            callCount++;
            this.request = request;
            return response;
        }
    }
}
