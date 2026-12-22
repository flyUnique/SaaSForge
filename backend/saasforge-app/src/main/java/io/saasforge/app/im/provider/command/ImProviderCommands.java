package io.saasforge.app.im.provider.command;

import io.saasforge.app.im.security.ImApplicationPolicy;
import io.saasforge.app.im.web.ImUiQueries;
import io.saasforge.im.application.ImConversationService;
import io.saasforge.im.application.ImMessageService;
import io.saasforge.im.application.ImMessageService.ChannelCommandResult;
import io.saasforge.im.core.ImActor;
import io.saasforge.im.core.ImAgentState;
import io.saasforge.im.core.ImBindingStatus;
import io.saasforge.im.core.ImChannel;
import io.saasforge.im.core.ImChannelStatus;
import io.saasforge.im.core.ImChannelType;
import io.saasforge.im.core.ImContent;
import io.saasforge.im.core.ImConversation;
import io.saasforge.im.core.ImDispatch;
import io.saasforge.im.core.ImDispatchState;
import io.saasforge.im.core.ImException;
import io.saasforge.im.core.ImExecutionIdentity;
import io.saasforge.im.core.ImExternalBinding;
import io.saasforge.im.core.ImMessageKind;
import io.saasforge.im.core.ImMode;
import io.saasforge.im.core.ImRules;
import io.saasforge.im.core.ImScope;
import io.saasforge.im.port.ImAgentPort;
import io.saasforge.im.port.ImConfigurationRepository;
import io.saasforge.im.port.ImConversationRepository;
import io.saasforge.im.port.ImDispatchRepository;
import io.saasforge.im.port.ImIdentityPort;
import io.saasforge.im.port.ImMessageRepository;
import io.saasforge.im.port.ImVerifiedChannelProof;
import io.saasforge.security.SecurityContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionOperations;

import java.time.Clock;
import java.util.Objects;
import java.util.function.BiPredicate;
import java.util.function.Consumer;

/** Commands and normal inputs share the scoped provider route, binding and durable inbox. */
public final class ImProviderCommands {
    private static final String STALE = "IM_PROVIDER_ROUTE_STALE";

    private final ImProviderRouteStore routes;
    private final TransactionOperations transactions;
    private final ImConfigurationRepository configurations;
    private final ImConversationRepository conversations;
    private final ImDispatchRepository dispatches;
    private final ImMessageRepository messages;
    private final ImIdentityPort identities;
    private final ImApplicationPolicy policy;
    private final ImUiQueries queries;
    private final ImConversationService conversationService;
    private final ImMessageService messageService;
    private final ImAgentPort agent;
    private final Clock clock;
    private final BiPredicate<ImChannel, String> pendingMedia;

    public ImProviderCommands(JdbcTemplate jdbc, TransactionOperations transactions,
            ImConfigurationRepository configurations, ImConversationRepository conversations, ImDispatchRepository dispatches,
            ImMessageRepository messages, ImIdentityPort identities, ImApplicationPolicy policy, ImUiQueries queries,
            ImConversationService conversationService, ImMessageService messageService, ImAgentPort agent, Clock clock) {
        this(jdbc, transactions, configurations, conversations, dispatches, messages, identities, policy, queries,
                conversationService, messageService, agent, clock, (channel, route) -> false);
    }

    public ImProviderCommands(JdbcTemplate jdbc, TransactionOperations transactions,
            ImConfigurationRepository configurations, ImConversationRepository conversations, ImDispatchRepository dispatches,
            ImMessageRepository messages, ImIdentityPort identities, ImApplicationPolicy policy, ImUiQueries queries,
            ImConversationService conversationService, ImMessageService messageService, ImAgentPort agent, Clock clock,
            BiPredicate<ImChannel, String> pendingMedia) {
        this.routes = new ImProviderRouteStore(jdbc);
        this.transactions = transactions;
        this.configurations = configurations;
        this.conversations = conversations;
        this.dispatches = dispatches;
        this.messages = messages;
        this.identities = identities;
        this.policy = policy;
        this.queries = queries;
        this.conversationService = conversationService;
        this.messageService = messageService;
        this.agent = agent;
        this.clock = clock;
        this.pendingMedia = Objects.requireNonNull(pendingMedia);
    }

    public record RegularRoute(String conversationKey, ImVerifiedChannelProof proof) { }

    public static boolean isCommand(String text) {
        return text != null && switch (text.strip()) {
            case "/new", "/stop" -> true;
            default -> false;
        };
    }

    public RegularRoute resolveRegular(ImChannel channel, String routeKey, String messageKey, ImVerifiedChannelProof origin) {
        var route = route(channel, routeKey, messageKey);
        Target selected = target(route);
        return new RegularRoute(selected.conversationKey(), (context, lockedChannel) -> {
            origin.requireCurrent(context, lockedChannel);
            // Core ingress holds the exact channel lock when invoking this check. New inputs cannot commit
            // in a retired generation, while accepted message IDs remain pinned to their original conversation.
            Target current = target(route);
            ImRules.require(selected.conversationKey().equals(current.conversationKey())
                    && (current.replay() || (!selected.replay() && selected.generation() == current.generation())), STALE);
        });
    }

    public void accept(ImChannel channel, String subject, String routeKey, String messageKey, ImContent content,
            ImVerifiedChannelProof origin, Consumer<ImMessageService.Acceptance> onAccepted) {
        Route route = route(channel, routeKey, messageKey);
        ImRules.text(subject, 256);
        ImRules.require(content.parts().size() == 1 && content.parts().getFirst().kind() == ImMessageKind.TEXT
                && isCommand(content.parts().getFirst().text()), "IM_PROVIDER_COMMAND_INVALID");
        String command = content.parts().getFirst().text().strip();
        var binding = configurations.externalBinding(route.scope(), route.channelId(), subject);
        ImRules.require(binding != null && binding.status() == ImBindingStatus.ACTIVE, "IM_EXTERNAL_BINDING_DENIED");
        var identity = new ImExecutionIdentity(binding.identityReference(), route.scope(), binding.principalId(), binding.sessionId());
        SecurityContext context = identities.validate(identity);
        identity.matches(ImActor.from(context));
        policy.requireSend(context);
        queries.requireRoute(context, channel.definitionId(), channel.alias());
        ImVerifiedChannelProof proof = bindingProof(route, binding, identity, origin);
        Target selected = target(route);

        transactions.executeWithoutResult(tx -> {
            // Follow normal ingress and delivery lock order. When the candidate changed before the
            // channel lock became available, the provider retries against the new durable inbox/route.
            ImConversation conversation = selected.conversationId() == null ? null
                    : conversations.lock(route.scope(), selected.conversationId());
            var lockedChannel = configurations.lockChannel(route.scope(), route.channelId());
            ImRules.require(channel.equals(lockedChannel), "IM_PROVIDER_CONNECTION_STALE");
            proof.requireCurrent(context, lockedChannel);
            Target current = target(route);
            ImRules.require(Objects.equals(selected.conversationId(), current.conversationId())
                    && selected.conversationKey().equals(current.conversationKey())
                    && (current.replay() || (!selected.replay() && selected.generation() == current.generation())), STALE);
            if (conversation == null) {
                ImRules.require(current.conversationId() == null && !current.replay(), STALE);
                conversation = conversationService.create(context, route.channelId(), current.conversationKey(), proof);
            }
            conversationService.get(context, conversation.id());
            ImRules.require(conversation.createdBy().equals(identity.principalId())
                    && conversation.channelId().equals(route.channelId())
                    && conversation.externalKey().equals(current.conversationKey()), "IM_EXTERNAL_BINDING_DENIED");

            ChannelCommandResult decision = null;
            if (!current.replay()) {
                decision = command.equals("/new") ? reset(lockedChannel, route, conversation)
                        : stop(context, route.scope(), conversation, binding);
            }
            var accepted = messageService.receiveChannelCommand(context, conversation.id(), messageKey, binding.id(),
                    command, decision, proof, onAccepted);
            if (decision != null && decision.code().equals("IM_NEW")) {
                conversationService.create(context, route.channelId(), generationKey(route, Math.incrementExact(current.generation())), proof);
                routes.advance(route.scope(), route.channelId(), route.key(), current.generation(), accepted.messageId(), clock.instant());
            }
        });
    }

    private ImVerifiedChannelProof bindingProof(Route route, ImExternalBinding binding, ImExecutionIdentity identity,
            ImVerifiedChannelProof origin) {
        return (context, lockedChannel) -> {
            identity.matches(ImActor.from(context));
            ImRules.require(binding.equals(configurations.lockBinding(route.scope(), binding.id())), "IM_EXTERNAL_BINDING_DENIED");
            origin.requireCurrent(context, lockedChannel);
            policy.requireSend(context);
            queries.requireRoute(context, lockedChannel.definitionId(), lockedChannel.alias());
        };
    }

    private ChannelCommandResult reset(ImChannel channel, Route route, ImConversation conversation) {
        if (conversation.activeDispatchId() != null || dispatches.nextQueued(route.scope(), conversation.id()) != null
                || pendingMedia.test(channel, route.key())) {
            return new ChannelCommandResult("IM_BUSY", "当前会话还有待处理的问题。处理完成后可发送 /new 开启新会话。");
        }
        if (conversation.mode() != ImMode.BOT) {
            return new ChannelCommandResult("IM_PAUSED", "当前会话的机器人处理已暂停。恢复后可发送 /new 开启新会话。");
        }
        if (!routes.hasUserInput(route.scope(), conversation.id())) {
            return new ChannelCommandResult("IM_NEW_EMPTY", "下一条消息将开启新会话。");
        }
        return new ChannelCommandResult("IM_NEW", "已开启新会话。请发送下一条消息。");
    }

    private ChannelCommandResult stop(SecurityContext context, ImScope scope, ImConversation conversation,
            ImExternalBinding binding) {
        policy.require(context, "im:message:cancel");
        ImDispatch target = conversation.activeDispatchId() == null ? dispatches.nextQueued(scope, conversation.id())
                : dispatches.findDispatch(scope, conversation.activeDispatchId());
        if (target == null || !target.conversationId().equals(conversation.id())
                || !binding.id().equals(target.externalBindingId()) || !binding.principalId().equals(target.requestedBy())
                || !binding.sessionId().equals(target.sessionId())) {
            return noWork();
        }

        if (target.state() == ImDispatchState.CANCELLED) {
            return stopResult(target, "IM_STOP_CANCELLED", "当前请求已取消。");
        }
        if (target.state() == ImDispatchState.COMPLETE || target.state() == ImDispatchState.FAILED) {
            return noWork();
        }
        ImAgentState status = target.runId() == null ? null : observeRun(scope, target.runId());
        if (status == ImAgentState.CANCELLED) {
            return stopResult(target, "IM_STOP_CANCELLED", "当前请求已取消。");
        }
        if (status != null && status.terminal()) { return noWork(); }
        if (!target.cancelRequested()) {
            conversationService.cancelInput(context, conversation.id(), target.id());
        }
        if (target.state() == ImDispatchState.QUEUED) {
            return stopResult(target, "IM_STOP_CANCELLED", "当前排队请求已取消。");
        }
        if ((target.runId() != null && status == null) || "IM_AGENT_IO_UNKNOWN".equals(target.failureCode())) {
            return stopResult(target, "IM_STOP_UNKNOWN", "已记录取消请求。当前运行结果待核对。");
        }
        return stopResult(target, "IM_STOP_REQUESTED", "已受理取消请求，正在等待运行确认。");
    }

    private ImAgentState observeRun(ImScope scope, Long runId) {
        try {
            var run = agent.status(scope, runId);
            ImRules.require(run.runId().equals(runId), "IM_RUN_MISMATCH");
            return run.state();
        } catch (ImException error) {
            if (!"IM_AGENT_RUN_NOT_FOUND".equals(error.code())) { throw error; }
            return null;
        }
    }

    private static ChannelCommandResult noWork() {
        return new ChannelCommandResult("IM_STOP_NONE", "当前话题中没有可取消的请求。");
    }

    private static ChannelCommandResult stopResult(ImDispatch target, String code, String text) {
        String key = code + ":" + target.id();
        if (target.runId() != null) { key += ":" + target.runId(); }
        return new ChannelCommandResult(key, text);
    }

    private Target target(Route route) {
        long generation = routes.generation(route.scope(), route.channelId(), route.key());
        var inbox = messages.inbox(route.scope(), route.channelId(), route.messageKey());
        if (inbox == null) {
            String key = generationKey(route, generation);
            return new Target(queries.externalConversation(route.scope(), route.channelId(), key), key, generation, false);
        }
        var message = messages.findMessage(route.scope(), inbox.messageId());
        var conversation = message == null ? null : conversations.findConversation(route.scope(), message.conversationId());
        ImRules.require(conversation != null && conversation.channelId().equals(route.channelId())
                && (conversation.externalKey().equals(route.key()) || conversation.externalKey().startsWith(route.key() + ":")),
                "IM_MESSAGE_KEY_CONFLICT");
        return new Target(conversation.id(), conversation.externalKey(), generation, true);
    }

    private static Route route(ImChannel channel, String routeKey, String messageKey) {
        ImRules.require(channel.type() == ImChannelType.PROVIDER && channel.status() == ImChannelStatus.ACTIVE,
                "IM_PROVIDER_CHANNEL_DENIED");
        ImRules.require(ImRules.text(routeKey, 73).matches("provider:[0-9a-f]{64}"), "IM_PROVIDER_ROUTE_INVALID");
        return new Route(new ImScope(channel.tenantId(), channel.sourceAppId()), channel.id(), routeKey, ImRules.text(messageKey, 256));
    }

    private static String generationKey(Route route, long generation) {
        return generation == 0 ? route.key() : route.key() + ":" + generation;
    }

    private record Route(ImScope scope, Long channelId, String key, String messageKey) { }
    private record Target(Long conversationId, String conversationKey, long generation, boolean replay) { }
}
