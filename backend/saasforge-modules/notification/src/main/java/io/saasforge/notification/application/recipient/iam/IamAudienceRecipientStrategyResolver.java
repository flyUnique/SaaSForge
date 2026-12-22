package io.saasforge.notification.application.recipient.iam;

import io.saasforge.error.ErrorType;
import io.saasforge.notification.application.NotificationException;
import io.saasforge.notification.application.recipient.MessageRecipientStrategyDefinition;
import io.saasforge.notification.application.recipient.RecipientStrategyBinding;
import io.saasforge.notification.application.recipient.RecipientStrategyExample;
import io.saasforge.notification.application.recipient.RecipientStrategyResolution;
import io.saasforge.notification.application.recipient.RecipientStrategyResolutionStatus;
import io.saasforge.notification.application.recipient.RecipientStrategyResolutionSummary;
import io.saasforge.notification.application.recipient.ResolveMessageRecipientsCommand;
import io.saasforge.notification.application.recipient.ResolvedMessageRecipient;
import io.saasforge.notification.domain.MessageChannel;
import io.saasforge.notification.domain.RecipientType;
import io.saasforge.notification.port.MessageRecipientStrategyResolverPort;
import io.saasforge.notification.port.NotificationAudienceResolveCommand;
import io.saasforge.notification.port.NotificationAudienceResolvedUser;
import io.saasforge.notification.port.NotificationAudienceResolverPort;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public final class IamAudienceRecipientStrategyResolver implements MessageRecipientStrategyResolverPort {

    public static final String STRATEGY_TYPE = "IAM_AUDIENCE";

    private static final MessageRecipientStrategyDefinition DEFINITION = new MessageRecipientStrategyDefinition(
            STRATEGY_TYPE,
            "内部人群",
            "按内部用户、角色、组织或全部启用用户解析站内信收件人",
            "iam",
            List.of(MessageChannel.INBOX),
            List.of(MessageChannel.INBOX),
            configSchema(),
            false,
            Map.of(
                    "audienceMode", IamAudienceMode.SELECTED.name(),
                    "userIds", List.of(),
                    "roleIds", List.of(),
                    "orgIds", List.of(),
                    "includeChildOrgs", true,
                    "onlyActiveUsers", true
            ),
            Map.of("editor", "IAM_AUDIENCE"),
            List.of(),
            List.of(new RecipientStrategyExample(
                    "通知财务角色",
                    "选择一个或多个内部角色，发送时解析为启用内部用户站内信",
                    Map.of(
                            "audienceMode", IamAudienceMode.SELECTED.name(),
                            "roleIds", List.of("5001"),
                            "includeChildOrgs", true,
                            "onlyActiveUsers", true
                    )
            )),
            List.of("全部启用用户会向当前租户所有启用内部用户发送站内信")
    );

    private final NotificationAudienceResolverPort audienceResolverPort;
    private final IamAudienceConfigParser parser;

    public IamAudienceRecipientStrategyResolver(NotificationAudienceResolverPort audienceResolverPort) {
        this(audienceResolverPort, new IamAudienceConfigParser());
    }

    IamAudienceRecipientStrategyResolver(
            NotificationAudienceResolverPort audienceResolverPort,
            IamAudienceConfigParser parser
    ) {
        this.audienceResolverPort = Objects.requireNonNull(
                audienceResolverPort, "audienceResolverPort must not be null");
        this.parser = Objects.requireNonNull(parser, "parser must not be null");
    }

    @Override
    public MessageRecipientStrategyDefinition definition() {
        return DEFINITION;
    }

    @Override
    public void validateConfigPayload(RecipientStrategyBinding binding) {
        if (binding != null && !binding.channels().isEmpty()
                && binding.channels().stream().anyMatch(channel -> channel != MessageChannel.INBOX)) {
            throw invalid("iam audience strategy only supports INBOX");
        }
        parser.parse(binding == null ? Map.of() : binding.configPayload());
    }

    @Override
    public RecipientStrategyResolution resolve(ResolveMessageRecipientsCommand command) {
        Objects.requireNonNull(command, "command must not be null");
        if (!command.requestedChannels().contains(MessageChannel.INBOX)) {
            return resolution(List.of(), command.requestedChannels(), RecipientStrategyResolutionStatus.EMPTY, null);
        }
        IamAudienceConfig config = parser.parse(command.configPayload());
        try {
            List<NotificationAudienceResolvedUser> users = audienceResolverPort.resolve(toAudienceCommand(
                    command,
                    config
            ));
            List<ResolvedMessageRecipient> recipients = recipients(users);
            return resolution(
                    recipients,
                    command.requestedChannels(),
                    recipients.isEmpty()
                            ? RecipientStrategyResolutionStatus.EMPTY
                            : RecipientStrategyResolutionStatus.RESOLVED,
                    null
            );
        } catch (RuntimeException exception) {
            return resolution(
                    List.of(),
                    command.requestedChannels(),
                    RecipientStrategyResolutionStatus.FAILED,
                    "IAM_AUDIENCE_RESOLUTION_FAILED"
            );
        }
    }

    private static NotificationAudienceResolveCommand toAudienceCommand(
            ResolveMessageRecipientsCommand command,
            IamAudienceConfig config
    ) {
        return new NotificationAudienceResolveCommand(
                command.context(),
                config.audienceMode().name(),
                config.userIds(),
                config.roleIds(),
                config.orgIds(),
                config.includeChildOrgs(),
                config.onlyActiveUsers()
        );
    }

    private static List<ResolvedMessageRecipient> recipients(List<NotificationAudienceResolvedUser> users) {
        LinkedHashMap<Long, ResolvedMessageRecipient> recipients = new LinkedHashMap<>();
        for (NotificationAudienceResolvedUser user : users == null ? List.<NotificationAudienceResolvedUser>of() : users) {
            recipients.putIfAbsent(user.userId(), new ResolvedMessageRecipient(
                    RecipientType.SYS_USER,
                    String.valueOf(user.userId()),
                    null,
                    null,
                    List.of(MessageChannel.INBOX),
                    STRATEGY_TYPE,
                    false
            ));
        }
        return List.copyOf(recipients.values());
    }

    private static RecipientStrategyResolution resolution(
            List<ResolvedMessageRecipient> recipients,
            List<MessageChannel> requestedChannels,
            RecipientStrategyResolutionStatus status,
            String errorCode
    ) {
        return new RecipientStrategyResolution(
                recipients,
                new RecipientStrategyResolutionSummary(
                        STRATEGY_TYPE,
                        requestedChannels,
                        recipients.size(),
                        status,
                        errorCode,
                        errorCode == null ? null : "unexpected recipient resolution failure"
                )
        );
    }

    private static Map<String, Object> configSchema() {
        return Map.of(
                "type", "object",
                "required", List.of("audienceMode", "onlyActiveUsers"),
                "additionalProperties", false,
                "properties", Map.of(
                        "audienceMode", Map.of(
                                "type", "string",
                                "enum", List.of(
                                        IamAudienceMode.SELECTED.name(),
                                        IamAudienceMode.ALL_ACTIVE_USERS.name()
                                )
                        ),
                        "userIds", idArraySchema(),
                        "roleIds", idArraySchema(),
                        "orgIds", idArraySchema(),
                        "includeChildOrgs", Map.of("type", "boolean"),
                        "onlyActiveUsers", Map.of("type", "boolean")
                )
        );
    }

    private static Map<String, Object> idArraySchema() {
        return Map.of(
                "type", "array",
                "items", Map.of("type", "string", "pattern", "^[1-9][0-9]*$")
        );
    }

    private static NotificationException invalid(String message) {
        return new NotificationException(ErrorType.BAD_REQUEST, "NOTIFICATION_IAM_AUDIENCE_INVALID", message);
    }
}
