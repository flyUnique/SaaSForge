package io.saasforge.notification.adapter.channel.sms.aliyun;

import io.saasforge.notification.adapter.channel.sms.SmsSenderContext;
import io.saasforge.notification.domain.MessageChannel;
import io.saasforge.notification.domain.RecipientType;
import io.saasforge.common.http.BoundedPinnedHttpTransport;
import io.saasforge.notification.port.AliyunWrappedSmsCredentialPort;
import io.saasforge.notification.port.NotificationProviderExecution;
import io.saasforge.notification.port.SendFailureDisposition;
import io.saasforge.notification.port.SendMessageCommand;
import io.saasforge.notification.port.SendMessageResult;
import io.saasforge.notification.port.SmsProviderSendMode;
import io.saasforge.notification.port.sms.aliyun.AliyunWrappedSmsResponse;
import io.saasforge.notification.port.sms.aliyun.AliyunWrappedSmsRoute;
import io.saasforge.security.AppContext;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

class AliyunWrappedSmsMessageChannelPortTest {

    @Test
    void unownedInvocationNeverReachesTheTlsReceiver() throws Exception {
        var requests = new java.util.concurrent.atomic.AtomicInteger();
        try (var identity = io.saasforge.testsupport.ControlledHttpsIdentity.create(java.util.List.of("localhost"))) {
            var server = com.sun.net.httpserver.HttpsServer.create(new java.net.InetSocketAddress("127.0.0.1", 0), 0);
            server.setHttpsConfigurator(new com.sun.net.httpserver.HttpsConfigurator(identity.sslContext()));
            server.createContext("/sms/sendSyncSms", exchange -> {
                requests.incrementAndGet();
                exchange.getRequestBody().readAllBytes();
                var reply = "{\"code\":200}".getBytes(java.nio.charset.StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(200, reply.length);
                try (var body = exchange.getResponseBody()) {
                    body.write(reply);
                }
            });
            server.start();
            try {
                var properties = properties();
                properties.setEndpoint("https://localhost:" + server.getAddress().getPort() + "/sms/sendSyncSms");
                var credentials = new AliyunWrappedSmsCredentialPort() {
                    @Override public boolean ready(AliyunWrappedSmsRoute route) { return false; }
                    @Override public AliyunWrappedSmsResponse send(AliyunWrappedSmsRoute route, SendMessageCommand command,
                            NotificationProviderExecution execution, String wireRecipient, AuthorizedSend operation) {
                        throw new AssertionError("Unowned send reached credential admission");
                    }
                };
                var gateway = new HttpAliyunWrappedSmsGateway(properties, credentials,
                        new BoundedPinnedHttpTransport(identity.sslContext()),
                        (uri, timeout) -> java.util.List.of(java.net.InetAddress.getLoopbackAddress()), java.time.Clock.systemUTC());
                var sender = new AliyunWrappedSmsMessageChannelPort(properties,
                        (tenant, app, type, id, hash) -> Optional.of("15755362637"), gateway);
                var result = sender.send(directContentCommand("synthetic confidential body"));
                assertThat(result.errorCode()).isEqualTo("SMS_CREDENTIAL_EXECUTION_REQUIRED");
                var execution = new NotificationProviderExecution(SecurityContext.systemExecution(
                        new TenantContext(1L, "fixture", "PLATFORM", "Fixture", 0L),
                        new AppContext(1L, "fixture", "Fixture", 0L), "fixture", "fixture-job:1"),
                        1L, new NotificationProviderExecution.JobAttempt(1L, 1), java.time.Instant.now().plusSeconds(10));
                var otherPath = new AliyunWrappedSmsRequest("959", "15755362637", "Fixture", null, null, "body",
                        properties.getEndpoint() + "/wrong-path", null, null, null, null, null, null, null, null);
                assertThat(gateway.send(AliyunWrappedSmsMessageChannelPort.PROVIDER_ROUTE,
                        directContentCommand("body"), execution, otherPath).errorCode())
                        .isEqualTo("SMS_CREDENTIAL_TARGET_MISMATCH");
                assertThat(requests).hasValue(0);
            } finally {
                server.stop(0);
            }
        }
    }

    @Test
    void mapsSendCommandToAliyunWrapperRequest() {
        RecordingGateway gateway = new RecordingGateway(new AliyunWrappedSmsResponse("200", null, null));
        AliyunWrappedSmsMessageChannelPort port = new AliyunWrappedSmsMessageChannelPort(
                properties(),
                (tenantId, sourceAppId, recipientType, recipientId, addressHash) -> Long.valueOf(1L).equals(sourceAppId) ? Optional.of("15755362637") : Optional.empty(),
                gateway
        );

        SendMessageResult result = port.send(command(Map.of("code", "123456")));

        assertThat(result.accepted()).isTrue();
        assertThat(gateway.request).isEqualTo(new AliyunWrappedSmsRequest(
                "959",
                "15755362637",
                "云帐房",
                "SMS_475255322",
                "{\"code\":\"123456\"}",
                null
        ));
    }

    @Test
    void mapsDirectContentSendCommandToAliyunWrapperMessageRequest() {
        RecordingGateway gateway = new RecordingGateway(new AliyunWrappedSmsResponse("200", null, null));
        AliyunWrappedSmsMessageChannelPort port = new AliyunWrappedSmsMessageChannelPort(
                properties(),
                (tenantId, sourceAppId, recipientType, recipientId, addressHash) -> Long.valueOf(1L).equals(sourceAppId) ? Optional.of("15755362637") : Optional.empty(),
                gateway
        );

        SendMessageResult result = port.send(directContentCommand("Your verification code is 123456."));

        assertThat(result.accepted()).isTrue();
        assertThat(gateway.request).isEqualTo(new AliyunWrappedSmsRequest(
                "959",
                "15755362637",
                "云帐房",
                null,
                null,
                "Your verification code is 123456."
        ));
    }

    @Test
    void rejectsMissingResolvedPhoneWithoutCallingGateway() {
        RecordingGateway gateway = new RecordingGateway(new AliyunWrappedSmsResponse("200", null, null));
        AliyunWrappedSmsMessageChannelPort port = new AliyunWrappedSmsMessageChannelPort(
                properties(),
                (tenantId, sourceAppId, recipientType, recipientId, addressHash) -> Optional.empty(),
                gateway
        );

        SendMessageResult result = port.send(command(Map.of("code", "123456")));

        assertThat(result.accepted()).isFalse();
        assertThat(result.errorCode()).isEqualTo("SMS_RECIPIENT_INVALID");
        assertThat(gateway.request).isNull();
    }

    @Test
    void sendsToDirectPhoneRecipientIdWhenNoResolverMapsIt() {
        RecordingGateway gateway = new RecordingGateway(new AliyunWrappedSmsResponse("200", null, null));
        AliyunWrappedSmsMessageChannelPort port = new AliyunWrappedSmsMessageChannelPort(
                properties(),
                (tenantId, sourceAppId, recipientType, recipientId, addressHash) -> Optional.empty(),
                gateway
        );

        SendMessageResult result = port.send(command("15755362637", Map.of("code", "123456"), true));

        assertThat(result.accepted()).isTrue();
        assertThat(gateway.request.phoneNumbers()).isEqualTo("15755362637");
    }

    @Test
    void rejectsDirectPhoneRecipientIdWithoutExplicitAuthorization() {
        RecordingGateway gateway = new RecordingGateway(new AliyunWrappedSmsResponse("200", null, null));
        AliyunWrappedSmsMessageChannelPort port = new AliyunWrappedSmsMessageChannelPort(
                properties(),
                (tenantId, sourceAppId, recipientType, recipientId, addressHash) -> Optional.empty(),
                gateway
        );

        SendMessageResult result = port.send(command("15755362637", Map.of("code", "123456"), false));

        assertThat(result.accepted()).isFalse();
        assertThat(result.errorCode()).isEqualTo("SMS_RECIPIENT_INVALID");
        assertThat(gateway.request).isNull();
    }

    @Test
    void returnsFailureWhenProviderCodeIsNotSuccess() {
        RecordingGateway gateway = new RecordingGateway(new AliyunWrappedSmsResponse("1001", "SMS_SEND_FAILED", SendFailureDisposition.RETRYABLE));
        AliyunWrappedSmsMessageChannelPort port = new AliyunWrappedSmsMessageChannelPort(
                properties(),
                (tenantId, sourceAppId, recipientType, recipientId, addressHash) -> Long.valueOf(1L).equals(sourceAppId) ? Optional.of("15755362637") : Optional.empty(),
                gateway
        );

        SendMessageResult result = port.send(command(Map.of("code", "123456")));

        assertThat(result.accepted()).isFalse();
        assertThat(result.providerStatus()).isEqualTo("1001");
        assertThat(result.errorMessage()).isEqualTo("Aliyun wrapper SMS delivery failed");
    }

    @Test
    void rejectsNon200Code() {
        RecordingGateway gateway = new RecordingGateway(new AliyunWrappedSmsResponse("1", "SMS_SEND_FAILED", SendFailureDisposition.RETRYABLE));
        AliyunWrappedSmsMessageChannelPort port = new AliyunWrappedSmsMessageChannelPort(
                properties(),
                (tenantId, sourceAppId, recipientType, recipientId, addressHash) -> Long.valueOf(1L).equals(sourceAppId) ? Optional.of("15755362637") : Optional.empty(),
                gateway
        );

        SendMessageResult result = port.send(command(Map.of("code", "123456")));

        assertThat(result.accepted()).isFalse();
        assertThat(result.providerStatus()).isEqualTo("1");
    }

    @Test
    void acceptsOnlyHttpStyle200Code() {
        assertThat(AliyunWrappedSmsMessageChannelPort.isAccepted(
                new AliyunWrappedSmsResponse("200", null, null)
        )).isTrue();
        assertThat(AliyunWrappedSmsMessageChannelPort.isAccepted(
                new AliyunWrappedSmsResponse("0", "SMS_SEND_FAILED", SendFailureDisposition.RETRYABLE)
        )).isFalse();
        assertThat(AliyunWrappedSmsMessageChannelPort.isAccepted(
                new AliyunWrappedSmsResponse("209", "SMS_SEND_FAILED", SendFailureDisposition.RETRYABLE)
        )).isFalse();
    }

    @Test
    void usesCommandSignName() {
        RecordingGateway gateway = new RecordingGateway(new AliyunWrappedSmsResponse("200", null, null));
        AliyunWrappedSmsMessageChannelPort port = new AliyunWrappedSmsMessageChannelPort(
                properties(),
                (tenantId, sourceAppId, recipientType, recipientId, addressHash) -> Long.valueOf(1L).equals(sourceAppId) ? Optional.of("15755362637") : Optional.empty(),
                gateway
        );

        SendMessageResult result = port.send(command("3001", Map.of("code", "123456"), false, "模板签名"));

        assertThat(result.accepted()).isTrue();
        assertThat(gateway.request.signName()).isEqualTo("模板签名");
    }

    @Test
    void rejectsMissingSignName() {
        RecordingGateway gateway = new RecordingGateway(new AliyunWrappedSmsResponse("200", null, null));
        AliyunWrappedSmsMessageChannelPort port = new AliyunWrappedSmsMessageChannelPort(
                properties(),
                (tenantId, sourceAppId, recipientType, recipientId, addressHash) -> Long.valueOf(1L).equals(sourceAppId) ? Optional.of("15755362637") : Optional.empty(),
                gateway
        );

        SendMessageResult result = port.send(command("3001", Map.of("code", "123456"), false, null));

        assertThat(result.accepted()).isFalse();
        assertThat(result.errorCode()).isEqualTo("SMS_SIGN_NAME_REQUIRED");
        assertThat(gateway.request).isNull();
    }

    @Test
    void normalizesMainlandE164ToLocalNumberForProvider() {
        RecordingGateway gateway = new RecordingGateway(new AliyunWrappedSmsResponse("200", null, null));
        AliyunWrappedSmsMessageChannelPort port = new AliyunWrappedSmsMessageChannelPort(
                properties(),
                (tenantId, sourceAppId, recipientType, recipientId, addressHash) -> Optional.empty(),
                gateway
        );

        SendMessageResult result = port.send(command("+8615850570616", Map.of("code", "123456"), true));

        assertThat(result.accepted()).isTrue();
        assertThat(gateway.request.phoneNumbers()).isEqualTo("15850570616");
    }

    @Test
    void domesticSenderSupportsOnlyMainlandAutoRoute() {
        AliyunWrappedSmsMessageChannelPort sender = new AliyunWrappedSmsMessageChannelPort(
                properties(),
                (tenantId, sourceAppId, recipientType, recipientId, addressHash) -> Optional.empty(),
                (route, command, execution, request) -> new AliyunWrappedSmsResponse("200", null, null)
        );

        assertThat(sender.providerRoute()).isEqualTo("ALIYUN_DOMESTIC");
        assertThat(sender.supports(context("+8615850570616", SmsProviderSendMode.TEMPLATE_CODE, null))).isTrue();
        assertThat(sender.supports(context("+85251234567", SmsProviderSendMode.TEMPLATE_CODE, null))).isFalse();
        assertThat(sender.supports(context("+8615850570616", SmsProviderSendMode.TEMPLATE_CODE, "ALIYUN_GLOBAL"))).isFalse();
    }

    @Test
    void globalSenderMapsDirectContentToAliyunInternationalRequest() {
        RecordingGateway gateway = new RecordingGateway(new AliyunWrappedSmsResponse("200", null, null));
        AliyunWrappedGlobalSmsSender sender = new AliyunWrappedGlobalSmsSender(globalProperties(), gateway);

        SendMessageResult result = sender.send(context(
                "+85251234567",
                SmsProviderSendMode.DIRECT_CONTENT,
                "ALIYUN_GLOBAL",
                null,
                "Your verification code is 123456.",
                Map.of(),
                Map.of(
                        "providerSmsType", "OTP",
                        "globalTaskId", "3001",
                        "globalValidityPeriod", "300",
                        "globalChannelId", "channel-1"
                )
        ));

        assertThat(result.accepted()).isTrue();
        assertThat(gateway.request).isEqualTo(new AliyunWrappedSmsRequest(
                "960",
                null,
                null,
                null,
                null,
                "Your verification code is 123456.",
                "https://example.test/sms/sendBatchMessageToGlobe",
                "+85251234567",
                "Platform Console",
                "OTP",
                "3001",
                300L,
                "channel-1",
                "ap-southeast-5",
                "dysmsapi.ap-southeast-5.aliyuncs.com"
        ));
    }

    @Test
    void globalSenderRejectsTemplateCodeModeWithoutCallingGateway() {
        RecordingGateway gateway = new RecordingGateway(new AliyunWrappedSmsResponse("200", null, null));
        AliyunWrappedGlobalSmsSender sender = new AliyunWrappedGlobalSmsSender(globalProperties(), gateway);

        SendMessageResult result = sender.send(context(
                "+85251234567",
                SmsProviderSendMode.TEMPLATE_CODE,
                "ALIYUN_GLOBAL",
                "SMS_475255322",
                "ignored body",
                Map.of("code", "123456"),
                Map.of()
        ));

        assertThat(result.accepted()).isFalse();
        assertThat(result.errorCode()).isEqualTo("SMS_GLOBAL_DIRECT_CONTENT_REQUIRED");
        assertThat(gateway.request).isNull();
    }

    private static AliyunWrappedSmsProperties properties() {
        AliyunWrappedSmsProperties properties = new AliyunWrappedSmsProperties();
        properties.setEnabled(true);
        properties.setEndpoint("https://example.test/sms/sendSyncSms");
        properties.setApiCode("959");
        properties.setRequestTimeout(Duration.ofSeconds(10));
        return properties;
    }

    private static AliyunWrappedSmsProperties globalProperties() {
        AliyunWrappedSmsProperties properties = properties();
        properties.setGlobalEnabled(true);
        properties.setGlobalProviderCode("aliyun-global-sms");
        properties.setGlobalEndpoint("https://example.test/sms/sendBatchMessageToGlobe");
        properties.setGlobalApiCode("960");
        properties.setGlobalFrom("Platform Console");
        properties.setGlobalRegion("ap-southeast-5");
        properties.setGlobalEndpointOverride("dysmsapi.ap-southeast-5.aliyuncs.com");
        return properties;
    }

    private static SendMessageCommand command(Map<String, String> variables) {
        return command("3001", variables);
    }

    private static SendMessageCommand directContentCommand(String body) {
        return new SendMessageCommand(
                1L,
                1L,
                3001L,
                MessageChannel.SMS,
                "aliyun-wrapper-sms",
                null,
                RecipientType.PHONE_NUMBER,
                "3001",
                "phone-hash",
                "157****2637",
                false,
                null,
                body,
                null,
                "云帐房",
                Map.of(),
                "trace-1"
        );
    }

    private static SendMessageCommand command(String recipientId, Map<String, String> variables) {
        return command(recipientId, variables, false);
    }

    private static SendMessageCommand command(
            String recipientId,
            Map<String, String> variables,
            boolean directRecipientAddressAllowed
    ) {
        return command(recipientId, variables, directRecipientAddressAllowed, "云帐房");
    }

    private static SendMessageCommand command(
            String recipientId,
            Map<String, String> variables,
            boolean directRecipientAddressAllowed,
            String providerSignName
    ) {
        return new SendMessageCommand(
                1L,
                1L,
                3001L,
                MessageChannel.SMS,
                "aliyun-wrapper-sms",
                null,
                RecipientType.PHONE_NUMBER,
                recipientId,
                "phone-hash",
                "157****2637",
                directRecipientAddressAllowed,
                null,
                "验证码",
                "SMS_475255322",
                providerSignName,
                new LinkedHashMap<>(variables),
                "trace-1"
        );
    }

    private static SmsSenderContext context(
            String phoneNumber,
            SmsProviderSendMode sendMode,
            String providerRoute
    ) {
        return context(
                phoneNumber,
                sendMode,
                providerRoute,
                "SMS_475255322",
                "验证码",
                Map.of("code", "123456"),
                Map.of()
        );
    }

    private static SmsSenderContext context(
            String phoneNumber,
            SmsProviderSendMode sendMode,
            String providerRoute,
            String providerTemplateId,
            String body,
            Map<String, String> variables,
            Map<String, String> providerOptions
    ) {
        SendMessageCommand command = new SendMessageCommand(
                1L,
                1L,
                3001L,
                MessageChannel.SMS,
                "sms-router",
                null,
                RecipientType.PHONE_NUMBER,
                phoneNumber,
                "phone-hash",
                "157****2637",
                true,
                null,
                body,
                providerTemplateId,
                "云帐房",
                new LinkedHashMap<>(variables),
                "trace-1",
                sendMode,
                providerRoute,
                providerOptions
        );
        return new SmsSenderContext(command, phoneNumber);
    }

    private static final class RecordingGateway implements AliyunWrappedSmsGateway {

        private final AliyunWrappedSmsResponse response;
        private AliyunWrappedSmsRequest request;

        private RecordingGateway(AliyunWrappedSmsResponse response) {
            this.response = response;
        }

        @Override
        public AliyunWrappedSmsResponse send(String route, SendMessageCommand command, NotificationProviderExecution execution,
                AliyunWrappedSmsRequest request) {
            this.request = request;
            return response;
        }
    }
}
