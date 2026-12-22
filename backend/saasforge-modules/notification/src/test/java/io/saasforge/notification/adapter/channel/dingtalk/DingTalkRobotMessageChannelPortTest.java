package io.saasforge.notification.adapter.channel.dingtalk;

import io.saasforge.notification.adapter.memory.InMemoryNotificationRepository;
import io.saasforge.notification.application.MarkdownMessageBodyRenderer;
import io.saasforge.notification.application.email.EmailHtmlSanitizer;
import io.saasforge.notification.application.markdown.CommonmarkMarkdownMessageBodyRenderer;
import io.saasforge.notification.domain.MessageChannel;
import io.saasforge.notification.domain.MessageChannelAccount;
import io.saasforge.notification.domain.MessageChannelAccountStatus;
import io.saasforge.notification.domain.MessageContentFormat;
import io.saasforge.notification.domain.RecipientType;
import io.saasforge.notification.port.DingTalkRobotCredentialPort;
import io.saasforge.notification.port.NotificationProviderExecution;
import io.saasforge.security.SecurityContext;
import io.saasforge.notification.port.SendFailureDisposition;
import io.saasforge.notification.port.SendMessageCommand;
import io.saasforge.notification.port.SendMessageResult;
import io.saasforge.notification.port.dingtalk.DingTalkRobotResponse;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class DingTalkRobotMessageChannelPortTest {

    @Test
    void sendsMarkdownToResolvedDingTalkGroup() {
        InMemoryNotificationRepository repository = repositoryWithDingTalkAccount();
        RecordingGateway gateway = new RecordingGateway(DingTalkRobotResponse.receipt(0));
        var port = new DingTalkRobotMessageChannelPort(repository, credentials(), gateway, markdownRenderer());

        SendMessageResult result = port.send(dingTalkCommand(
                9301L, "ops-alerts", "付款成功", "订单已付款", MessageContentFormat.MARKDOWN
        ), execution());

        assertThat(result.accepted()).isTrue();
        assertThat(result.actualProviderCode()).isEqualTo("ops-alerts");
        assertThat(gateway.requests).singleElement().satisfies(request -> {
            assertThat(request.msgtype()).isEqualTo("markdown");
            assertThat(request.markdown().title()).isEqualTo("付款成功");
            assertThat(request.markdown().text()).contains("订单已付款");
        });
        assertThat(gateway.urls.getFirst()).isEqualTo(URI.create("https://oapi.dingtalk.com/robot/send"));
    }

    @Test
    void sanitizesMarkdownBeforeCallingDingTalk() {
        RecordingGateway gateway = new RecordingGateway(DingTalkRobotResponse.receipt(0));
        DingTalkRobotMessageChannelPort port = new DingTalkRobotMessageChannelPort(
                repositoryWithDingTalkAccount(),
                credentials(),
                gateway,
                markdownRenderer()
        );

        SendMessageResult result = port.send(dingTalkCommand(
                9301L,
                "ops-alerts",
                "安全提醒",
                "# 正文\n[安全](https://example.com) [危险](javascript:alert(1))\n"
                        + "![追踪](https://tracker.example/pixel.png)\n<script>alert(1)</script>",
                MessageContentFormat.MARKDOWN
        ), execution());

        assertThat(result.accepted()).isTrue();
        assertThat(gateway.requests).singleElement().satisfies(request -> assertThat(request.markdown().text())
                .contains("# 正文", "[安全](https://example.com)", "危险")
                .doesNotContain("javascript:", "tracker.example", "![", "<script", "alert(1)"));
    }

    @Test
    void sendsPlainTextWithTextRequestShape() {
        RecordingGateway gateway = new RecordingGateway(DingTalkRobotResponse.receipt(0));
        DingTalkRobotMessageChannelPort port = new DingTalkRobotMessageChannelPort(
                repositoryWithDingTalkAccount(),
                credentials(),
                gateway,
                markdownRenderer()
        );

        SendMessageResult result = port.send(dingTalkCommand(
                9301L, "ops-alerts", "付款成功", "订单已付款", MessageContentFormat.PLAIN_TEXT
        ), execution());

        assertThat(result.accepted()).isTrue();
        assertThat(gateway.requests).singleElement().satisfies(request -> {
            assertThat(request.msgtype()).isEqualTo("text");
            assertThat(request.text().content()).isEqualTo("订单已付款");
            assertThat(request.markdown()).isNull();
        });
    }

    @Test
    void serializesPlainTextRequestForHttpGateway() {
        String json = HttpDingTalkRobotGateway.toJson(DingTalkRobotRequest.text("订单已付款", false));

        assertThat(json)
                .contains("\"msgtype\":\"text\"")
                .contains("\"text\":{\"content\":\"订单已付款\"}")
                .contains("\"at\":{\"isAtAll\":false}")
                .doesNotContain("\"markdown\"");
    }

    @Test
    void rejectsHtmlAsPermanentUnsupportedFormat() {
        RecordingGateway gateway = new RecordingGateway(DingTalkRobotResponse.receipt(0));
        DingTalkRobotMessageChannelPort port = new DingTalkRobotMessageChannelPort(
                repositoryWithDingTalkAccount(),
                credentials(),
                gateway,
                markdownRenderer()
        );

        SendMessageResult result = port.send(dingTalkCommand(
                9301L, "ops-alerts", "标题", "<p>正文</p>", MessageContentFormat.HTML
        ), execution());

        assertThat(result.accepted()).isFalse();
        assertThat(result.errorCode()).isEqualTo("NOTIFICATION_CONTENT_FORMAT_UNSUPPORTED");
        assertThat(result.failureDisposition()).isEqualTo(SendFailureDisposition.PERMANENT);
        assertThat(gateway.requests).isEmpty();
    }

    @Test
    void returnsPermanentFailureWhenCredentialIsMissing() {
        DingTalkRobotMessageChannelPort port = new DingTalkRobotMessageChannelPort(
                repositoryWithDingTalkAccount(),
                null,
                new RecordingGateway(DingTalkRobotResponse.receipt(0)),
                markdownRenderer()
        );

        SendMessageResult result = port.send(dingTalkCommand(9301L, "ops-alerts", "标题", "正文"), execution());

        assertThat(result.accepted()).isFalse();
        assertThat(result.errorCode()).isEqualTo("DINGTALK_CREDENTIAL_UNAVAILABLE");
        assertThat(result.failureDisposition()).isEqualTo(SendFailureDisposition.PERMANENT);
    }

    @Test
    void mapsDingTalkErrorResponseToRetryableFailure() {
        DingTalkRobotMessageChannelPort port = new DingTalkRobotMessageChannelPort(
                repositoryWithDingTalkAccount(),
                credentials(),
                new RecordingGateway(DingTalkRobotResponse.receipt(310000)),
                markdownRenderer()
        );

        SendMessageResult result = port.send(dingTalkCommand(9301L, "ops-alerts", "标题", "正文"), execution());

        assertThat(result.accepted()).isFalse();
        assertThat(result.errorCode()).isEqualTo("DINGTALK_SEND_FAILED");
        assertThat(result.providerStatus()).isEqualTo("310000");
        assertThat(result.failureDisposition()).isEqualTo(SendFailureDisposition.RETRYABLE_WITHOUT_ACCEPTANCE);
    }

    private static InMemoryNotificationRepository repositoryWithDingTalkAccount() {
        InMemoryNotificationRepository repository = new InMemoryNotificationRepository();
        repository.saveChannelAccount(new MessageChannelAccount(
                9301L,
                1L,
                1L,
                MessageChannel.DINGTALK,
                "ops-alerts",
                "运营提醒群",
                "运营机器人",
                null,
                0,
                MessageChannelAccountStatus.ENABLED,
                "{\"robotName\":\"运营机器人\"}",
                null,
                "ciphertext-ops",
                "test-key",
                null,
                null,
                Instant.parse("2026-08-04T00:00:00Z"),
                Instant.parse("2026-08-04T00:00:00Z"),
                0L
        ));
        return repository;
    }

    private static MarkdownMessageBodyRenderer markdownRenderer() {
        return new CommonmarkMarkdownMessageBodyRenderer(new EmailHtmlSanitizer());
    }

    private static SendMessageCommand dingTalkCommand(
            Long accountId,
            String groupCode,
            String subject,
            String body
    ) {
        return dingTalkCommand(accountId, groupCode, subject, body, MessageContentFormat.MARKDOWN);
    }

    private static SendMessageCommand dingTalkCommand(
            Long accountId,
            String groupCode,
            String subject,
            String body,
            MessageContentFormat contentFormat
    ) {
        return new SendMessageCommand(
                1L,
                1L,
                9202L,
                MessageChannel.DINGTALK,
                contentFormat,
                "dingtalk-robot",
                accountId,
                RecipientType.DINGTALK_GROUP,
                groupCode,
                null,
                null,
                false,
                subject,
                body,
                null,
                null,
                Map.of(),
                "trace-1"
        );
    }

    @Test
    void requiresOwnedExecutionBeforeCallingTheCredentialAdapter() {
        var gateway = new RecordingGateway(DingTalkRobotResponse.receipt(0));
        var port = new DingTalkRobotMessageChannelPort(repositoryWithDingTalkAccount(), credentials(), gateway, markdownRenderer());
        assertThat(port.send(dingTalkCommand(9301L, "ops-alerts", "标题", "正文")).errorCode())
                .isEqualTo("DINGTALK_CREDENTIAL_UNAVAILABLE");
        assertThat(gateway.requests).isEmpty();
    }

    private static NotificationProviderExecution execution() {
        return new NotificationProviderExecution(mock(SecurityContext.class), 1L, null, Instant.MAX);
    }

    private static DingTalkRobotCredentialPort credentials() {
        var credentials = mock(DingTalkRobotCredentialPort.class);
        when(credentials.send(any(), any(), any(), any())).thenAnswer(invocation ->
                invocation.<DingTalkRobotCredentialPort.AuthorizedSend>getArgument(3)
                        .send(URI.create("https://oapi.dingtalk.com/robot/send"), "synthetic-token", null, Instant.MAX, () -> { }));
        return credentials;
    }

    private static final class RecordingGateway implements DingTalkRobotGateway {

        private final DingTalkRobotResponse response;
        private final List<URI> urls = new ArrayList<>();
        private final List<DingTalkRobotRequest> requests = new ArrayList<>();

        private RecordingGateway(DingTalkRobotResponse response) {
            this.response = response;
        }

        @Override
        public DingTalkRobotResponse send(URI webhookUrl, DingTalkRobotRequest request, String token, byte[] signingKey,
                Instant deadline, Runnable beforeSend) {
            beforeSend.run();
            urls.add(webhookUrl);
            requests.add(request);
            return response;
        }
    }
}
