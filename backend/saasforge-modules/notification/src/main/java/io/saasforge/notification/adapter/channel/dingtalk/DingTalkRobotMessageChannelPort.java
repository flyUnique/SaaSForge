package io.saasforge.notification.adapter.channel.dingtalk;

import io.saasforge.notification.application.MarkdownMessageBodyRenderer;
import io.saasforge.notification.application.DingTalkRobotMentionPolicy;
import io.saasforge.notification.domain.MessageChannel;
import io.saasforge.notification.domain.MessageChannelAccount;
import io.saasforge.notification.domain.MessageContentFormat;
import io.saasforge.notification.domain.RecipientType;
import io.saasforge.notification.port.DingTalkRobotCredentialPort;
import io.saasforge.notification.port.MessageChannelPort;
import io.saasforge.notification.port.NotificationRepository;
import io.saasforge.notification.port.NotificationProviderExecution;
import io.saasforge.notification.port.SendFailureDisposition;
import io.saasforge.notification.port.SendMessageCommand;
import io.saasforge.notification.port.SendMessageResult;
import io.saasforge.notification.port.dingtalk.DingTalkRobotResponse;

import java.util.Objects;

public class DingTalkRobotMessageChannelPort implements MessageChannelPort {

    private static final String PROVIDER_CODE = "dingtalk-robot";

    private final NotificationRepository repository;
    private final DingTalkRobotCredentialPort credentials;
    private final DingTalkRobotGateway gateway;
    private final MarkdownMessageBodyRenderer markdownRenderer;

    public DingTalkRobotMessageChannelPort(
            NotificationRepository repository,
            DingTalkRobotCredentialPort credentials,
            DingTalkRobotGateway gateway,
            MarkdownMessageBodyRenderer markdownRenderer
    ) {
        this.repository = Objects.requireNonNull(repository, "repository must not be null");
        this.credentials = credentials;
        this.gateway = Objects.requireNonNull(gateway, "gateway must not be null");
        this.markdownRenderer = Objects.requireNonNull(markdownRenderer, "markdownRenderer must not be null");
    }

    @Override
    public MessageChannel channel() {
        return MessageChannel.DINGTALK;
    }

    @Override
    public String providerCode() {
        return PROVIDER_CODE;
    }

    @Override
    public boolean requiresProviderExecution() {
        return true;
    }

    @Override
    public SendMessageResult send(SendMessageCommand command) {
        return send(command, null);
    }

    @Override
    public SendMessageResult send(SendMessageCommand command, NotificationProviderExecution execution) {
        Objects.requireNonNull(command, "command must not be null");
        if (command.channel() != MessageChannel.DINGTALK) {
            return permanent("DINGTALK_CHANNEL_MISMATCH", "DingTalk robot received a non-DingTalk delivery");
        }
        if (command.contentFormat() == MessageContentFormat.HTML) {
            return permanent(
                    "NOTIFICATION_CONTENT_FORMAT_UNSUPPORTED",
                    "DingTalk robot does not support HTML content"
            );
        }
        if (command.recipientType() != RecipientType.DINGTALK_GROUP) {
            return permanent("DINGTALK_RECIPIENT_TYPE_INVALID", "DingTalk robot requires a group recipient");
        }
        MessageChannelAccount account = account(command);
        if (account == null) {
            return permanent("DINGTALK_GROUP_ACCOUNT_NOT_FOUND", "DingTalk group account is not configured or disabled");
        }
        if (execution == null || credentials == null) {
            return permanent("DINGTALK_CREDENTIAL_UNAVAILABLE", "DingTalk robot execution is not authorized");
        }

        String body = firstNonBlank(command.body(), command.subject(), "SaaSForge notification");
        String safeMarkdownBody = command.contentFormat() == MessageContentFormat.MARKDOWN
                ? markdownRenderer.toSafeMarkdown(body)
                : null;
        boolean atAll = DingTalkRobotMentionPolicy.from(account.configPayload()).atAll();
        DingTalkRobotRequest request = command.contentFormat() == MessageContentFormat.MARKDOWN
                ? DingTalkRobotRequest.markdown(
                        firstNonBlank(command.subject(), "SaaSForge notification"),
                        hasText(safeMarkdownBody) ? safeMarkdownBody : "SaaSForge notification",
                        atAll
                )
                : DingTalkRobotRequest.text(body, atAll);
        DingTalkRobotResponse response = credentials.send(account, command, execution,
                (endpoint, token, signingKey, deadline, beforeSend) ->
                        gateway.send(endpoint, request, token, signingKey, deadline, beforeSend));
        if (response.accepted()) {
            return new SendMessageResult(true, null, "0", null, null, account.providerCode());
        }
        return new SendMessageResult(false, null, response.errcode() == null ? "REQUEST_FAILED" : response.errcode().toString(),
                response.resultCode(), "DingTalk robot delivery failed", account.providerCode(),
                response.retryWithoutAcceptance() ? SendFailureDisposition.RETRYABLE_WITHOUT_ACCEPTANCE : response.disposition());
    }

    private MessageChannelAccount account(SendMessageCommand command) {
        if (command.accountId() == null) {
            return null;
        }
        return repository.findEnabledChannelAccountById(
                        command.sourceAppId(),
                        command.tenantId(),
                        MessageChannel.DINGTALK,
                        command.accountId()
                )
                .orElse(null);
    }

    private static SendMessageResult permanent(String errorCode, String errorMessage) {
        return new SendMessageResult(
                false,
                null,
                "REJECTED",
                errorCode,
                errorMessage,
                null,
                SendFailureDisposition.PERMANENT
        );
    }

    private static String firstNonBlank(String... values) {
        if (values == null) {
            return null;
        }
        for (String value : values) {
            if (hasText(value)) {
                return value.trim();
            }
        }
        return null;
    }

    private static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }
}
