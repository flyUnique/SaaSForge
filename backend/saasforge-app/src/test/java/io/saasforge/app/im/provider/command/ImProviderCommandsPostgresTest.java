package io.saasforge.app.im.provider.command;

import io.saasforge.app.im.security.ImApplicationPolicy;
import io.saasforge.app.im.web.ImUiQueries;
import io.saasforge.im.adapter.json.JsonImContentCodec;
import io.saasforge.im.adapter.persistence.ImConfigurationMapper;
import io.saasforge.im.adapter.persistence.ImConversationMapper;
import io.saasforge.im.adapter.persistence.ImDeliveryMapper;
import io.saasforge.im.adapter.persistence.ImDispatchMapper;
import io.saasforge.im.adapter.persistence.ImMessageMapper;
import io.saasforge.im.application.ImAccess;
import io.saasforge.im.application.ImConversationService;
import io.saasforge.im.application.ImDeliveryService;
import io.saasforge.im.application.ImMessageService;
import io.saasforge.im.core.ImAgentState;
import io.saasforge.im.core.ImBindingStatus;
import io.saasforge.im.core.ImChannel;
import io.saasforge.im.core.ImChannelStatus;
import io.saasforge.im.core.ImChannelType;
import io.saasforge.im.core.ImContent;
import io.saasforge.im.core.ImException;
import io.saasforge.im.core.ImExecutionIdentity;
import io.saasforge.im.core.ImExternalBinding;
import io.saasforge.im.core.ImMessageRole;
import io.saasforge.im.core.ImScope;
import io.saasforge.im.core.ImVisibility;
import io.saasforge.im.port.ImAgentPort;
import io.saasforge.im.port.ImAttachmentPort;
import io.saasforge.im.port.ImDeliveryPort;
import io.saasforge.im.port.ImIdentityPort;
import io.saasforge.im.port.ImVerifiedChannelProof;
import io.saasforge.im.port.ImWorkSchedulingPort;
import io.saasforge.security.AppContext;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityDataScope;
import io.saasforge.security.TenantContext;
import org.apache.ibatis.session.Configuration;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionFactoryBean;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.json.JsonMapper;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@Testcontainers
class ImProviderCommandsPostgresTest {
    @Container static final PostgreSQLContainer DATABASE = new PostgreSQLContainer("postgres:16-alpine");
    private static final ImScope MAIN = new ImScope(11L, 21L);
    private static final ImScope OTHER_APP = new ImScope(11L, 22L);
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-11-29T02:00:00Z"), ZoneOffset.UTC);
    private static final String ROUTE = "provider:" + "1".repeat(64);
    private static final String OTHER_TOPIC = "provider:" + "2".repeat(64);
    private static final ImVerifiedChannelProof ORIGIN = (context, channel) -> { };
    private static final AtomicLong IDS = new AtomicLong(1000L);
    private static JdbcTemplate jdbc;
    private static SqlSessionTemplate sql;
    private static TransactionTemplate transactions;

    private final ImIdentityPort identities = mock(ImIdentityPort.class);
    private final ImWorkSchedulingPort work = mock(ImWorkSchedulingPort.class);
    private final ImAgentPort agent = mock(ImAgentPort.class);
    private final ImDeliveryPort transport = mock(ImDeliveryPort.class);
    private final Set<String> stagedMediaRoutes = new HashSet<>();
    private ImProviderCommands commands;
    private ImConversationService conversations;
    private ImMessageService messages;
    private ImDeliveryService deliveryService;
    private ImConfigurationMapper configurations;
    private ImMessageMapper storedMessages;

    @BeforeAll
    static void schema() throws Exception {
        var source = new DriverManagerDataSource(DATABASE.getJdbcUrl(), DATABASE.getUsername(), DATABASE.getPassword());
        Flyway.configure().dataSource(source).locations("classpath:db/migration").load().migrate();
        jdbc = new JdbcTemplate(source);
        var configuration = new Configuration();
        configuration.setMapUnderscoreToCamelCase(true);
        configuration.addMapper(ImConfigurationMapper.class);
        configuration.addMapper(ImConversationMapper.class);
        configuration.addMapper(ImDeliveryMapper.class);
        configuration.addMapper(ImDispatchMapper.class);
        configuration.addMapper(ImMessageMapper.class);
        var factory = new SqlSessionFactoryBean();
        factory.setDataSource(source);
        factory.setConfiguration(configuration);
        sql = new SqlSessionTemplate(factory.getObject());
        transactions = new TransactionTemplate(new DataSourceTransactionManager(source));
    }

    @BeforeEach
    void services() {
        configurations = sql.getMapper(ImConfigurationMapper.class);
        var storedConversations = sql.getMapper(ImConversationMapper.class);
        var dispatches = sql.getMapper(ImDispatchMapper.class);
        var deliveries = sql.getMapper(ImDeliveryMapper.class);
        storedMessages = sql.getMapper(ImMessageMapper.class);
        var policy = new ImApplicationPolicy(Set.of(MAIN, OTHER_APP)::contains);
        var access = new ImAccess(storedConversations, policy);
        var queries = mock(ImUiQueries.class);
        when(queries.externalConversation(any(), anyLong(), anyString())).thenAnswer(call -> {
            ImScope scope = call.getArgument(0);
            return jdbc.queryForList("""
                    select id from im_conversation where tenant_id=? and source_app_id=? and channel_id=? and external_key=?
                    """, Long.class, scope.tenantId(), scope.sourceAppId(), call.getArgument(1), call.getArgument(2))
                    .stream().findFirst().orElse(null);
        });
        conversations = new ImConversationService(storedConversations, configurations, dispatches, storedMessages,
                deliveries, policy, identities, access, transactions, IDS::incrementAndGet, CLOCK);
        var attachments = mock(ImAttachmentPort.class);
        var codec = new JsonImContentCodec(new JsonMapper());
        messages = new ImMessageService(storedConversations, configurations, storedMessages, dispatches, deliveries,
                identities, attachments, codec, access, transactions,
                IDS::incrementAndGet, CLOCK, work);
        deliveryService = new ImDeliveryService(storedConversations, configurations, storedMessages, dispatches, deliveries,
                identities, attachments, codec, transport, access, null, transactions, CLOCK);
        commands = new ImProviderCommands(jdbc, transactions, configurations, storedConversations, dispatches,
                storedMessages, identities, policy, queries, conversations, messages, agent, CLOCK,
                (channel, route) -> stagedMediaRoutes.contains(route));
    }

    @Test
    void commandsAreWholeLineText() {
        assertThat(ImProviderCommands.isCommand("  /new\n")).isTrue();
        assertThat(ImProviderCommands.isCommand("/stop")).isTrue();
        assertThat(ImProviderCommands.isCommand("/stop please")).isFalse();
        assertThat(ImProviderCommands.isCommand("question\n/new")).isFalse();
        assertThat(ImProviderCommands.isCommand("/NEW")).isFalse();
    }

    @Test
    void resetPreservesHistoryAndReplaysOriginalMessageAndReceiptAcrossGenerations() {
        var fixture = fixture(MAIN);
        var sameKeyOtherApp = fixture(OTHER_APP);
        var previous = issueInput(fixture, ROUTE, "input");
        var untouched = issueInput(fixture, OTHER_TOPIC, "topic-input");
        var oldFence = commands.resolveRegular(fixture.channel(), ROUTE, "not-yet-accepted", ORIGIN);
        markComplete(fixture.scope(), previous.dispatchId());
        command(fixture, ROUTE, "reset", "/new");
        var receipt = storedMessages.inbox(MAIN, fixture.channel().id(), "reset");
        assertThat(storedMessages.findMessage(MAIN, receipt.messageId()).role()).isEqualTo(ImMessageRole.SYSTEM);
        assertThat(result(fixture, "reset")).isEqualTo("IM_NEW");
        assertThat(commands.resolveRegular(fixture.channel(), ROUTE, "following", ORIGIN).conversationKey()).isNotEqualTo(ROUTE);
        assertThat(commands.resolveRegular(fixture.channel(), ROUTE, "input", ORIGIN).conversationKey()).isEqualTo(ROUTE);
        assertThat(commands.resolveRegular(fixture.channel(), OTHER_TOPIC, "following", ORIGIN).conversationKey()).isEqualTo(OTHER_TOPIC);
        assertThat(commands.resolveRegular(sameKeyOtherApp.channel(), ROUTE, "following", ORIGIN).conversationKey()).isEqualTo(ROUTE);
        assertThat(new ImProviderRouteStore(jdbc).generation(OTHER_APP, fixture.channel().id(), ROUTE)).isZero();
        assertThatThrownBy(() -> oldFence.proof().requireCurrent(fixture.context(), fixture.channel()))
                .isInstanceOf(ImException.class).hasMessage("IM_PROVIDER_ROUTE_STALE");
        command(fixture, ROUTE, "reset", " /new\n");
        assertThat(storedMessages.inbox(MAIN, fixture.channel().id(), "reset")).isEqualTo(receipt);
        assertThatThrownBy(() -> command(fixture, ROUTE, "reset", "/stop"))
                .isInstanceOf(ImException.class).hasMessage("IM_MESSAGE_KEY_CONFLICT");
        assertThat(state(fixture.scope(), untouched.dispatchId())).isEqualTo("QUEUED");
        verify(work, times(1)).delivery(any(), anyLong());
        assertThat(issueInput(fixture, ROUTE, "input").replayed()).isTrue();
    }

    @Test
    void queuedAndActiveStopReceiptsNameAnExactDispatchAndResetWaitsWhileBusy() {
        var fixture = fixture(MAIN);
        var first = issueInput(fixture, ROUTE, "first");
        var second = issueInput(fixture, ROUTE, "second");
        var otherTopic = issueInput(fixture, OTHER_TOPIC, "topic");
        command(fixture, ROUTE, "busy", "/new");
        assertThat(result(fixture, "busy")).isEqualTo("IM_BUSY");
        command(fixture, ROUTE, "stop-first", "/stop");
        assertThat(result(fixture, "stop-first")).isEqualTo("IM_STOP_CANCELLED:" + first.dispatchId());
        assertThat(state(fixture.scope(), first.dispatchId())).isEqualTo("CANCELLED");
        assertThat(state(fixture.scope(), second.dispatchId())).isEqualTo("QUEUED");
        setActive(fixture.scope(), second.dispatchId(), 991L);
        when(agent.status(MAIN, 991L)).thenReturn(new ImAgentPort.Run(992L, 991L, ImAgentState.RUNNING, null, null));
        command(fixture, ROUTE, "stop-first", "/stop");
        assertThat(cancelRequested(MAIN, second.dispatchId())).isFalse();
        command(fixture, ROUTE, "stop-second", "/stop");
        assertThat(result(fixture, "stop-second")).isEqualTo("IM_STOP_REQUESTED:" + second.dispatchId() + ":991");
        assertThat(cancelRequested(MAIN, second.dispatchId())).isTrue();
        when(agent.status(MAIN, 991L)).thenReturn(new ImAgentPort.Run(992L, 991L, ImAgentState.CANCELLED, null, null));
        command(fixture, ROUTE, "stop-confirmed", "/stop");
        assertThat(result(fixture, "stop-confirmed")).isEqualTo("IM_STOP_CANCELLED:" + second.dispatchId() + ":991");
        assertThat(state(MAIN, otherTopic.dispatchId())).isEqualTo("QUEUED");
        verify(work, times(3)).dispatch(any(), anyLong());
        verify(work, times(4)).delivery(any(), anyLong());
    }

    @Test
    void aFreshRouteGetsReceiptsWithoutAdvancingOrStartingAgentWork() {
        var fixture = fixture(MAIN);
        command(fixture, ROUTE, "empty-new", "/new");
        command(fixture, ROUTE, "empty-stop", "/stop");
        command(fixture, ROUTE, "another-new", "/new");
        assertThat(result(fixture, "empty-new")).isEqualTo("IM_NEW_EMPTY");
        assertThat(result(fixture, "empty-stop")).isEqualTo("IM_STOP_NONE");
        assertThat(result(fixture, "another-new")).isEqualTo("IM_NEW_EMPTY");
        assertThat(new ImProviderRouteStore(jdbc).generation(MAIN, fixture.channel().id(), ROUTE)).isZero();
        verify(work, times(0)).dispatch(any(), anyLong());
        verify(work, times(3)).delivery(any(), anyLong());
    }

    @Test
    void onlyPendingMediaInTheOriginalSenderTopicBlocksReset() {
        var fixture = fixture(MAIN);
        stagedMediaRoutes.add(ROUTE);
        command(fixture, ROUTE, "waiting-on-media", "/new");
        command(fixture, OTHER_TOPIC, "no-media", "/new");
        command(fixture, ROUTE, "no-cancel-target", "/stop");
        assertThat(result(fixture, "waiting-on-media")).isEqualTo("IM_BUSY");
        assertThat(result(fixture, "no-media")).isEqualTo("IM_NEW_EMPTY");
        assertThat(result(fixture, "no-cancel-target")).isEqualTo("IM_STOP_NONE");
    }

    @Test
    void systemReceiptUsesTheDurableDeliveryPathWhileAutomaticAnswersArePaused() {
        var fixture = fixture(MAIN);
        var inbound = issueInput(fixture, ROUTE, "previous");
        markComplete(MAIN, inbound.dispatchId());
        var previous = storedMessages.findMessage(MAIN, inbound.messageId());
        jdbc.update("update im_conversation set mode='WAIT_HUMAN' where tenant_id=? and source_app_id=? and id=?",
                MAIN.tenantId(), MAIN.sourceAppId(), previous.conversationId());
        command(fixture, ROUTE, "paused", "/new");
        assertThat(result(fixture, "paused")).isEqualTo("IM_PAUSED");
        var receipt = storedMessages.inbox(MAIN, fixture.channel().id(), "paused");
        Long deliveryId = jdbc.queryForObject("select id from im_delivery where tenant_id=? and source_app_id=? and message_id=?",
                Long.class, MAIN.tenantId(), MAIN.sourceAppId(), receipt.messageId());
        when(transport.deliver(any())).thenReturn(new ImDeliveryPort.Result(ImDeliveryPort.Outcome.ACCEPTED, "receipt", null));
        deliveryService.tick(MAIN, deliveryId);
        verify(transport).deliver(argThat(delivery -> delivery.channel().equals(fixture.channel())
                && delivery.messageId().equals(receipt.messageId()) && delivery.externalBindingId().equals(fixture.binding().id())
                && delivery.recipientSessionId().equals(fixture.binding().sessionId())));
        assertThat(jdbc.queryForObject("select state from im_delivery where id=?", String.class, deliveryId)).isEqualTo("ACCEPTED");
    }

    @Test
    void stopOnlyNamesTheCurrentBindingAndRecordsUncertainRunStatus() {
        var fixture = fixture(MAIN);
        var input = issueInput(fixture, ROUTE, "active");
        setActive(MAIN, input.dispatchId(), 997L);
        changeDispatchBinding(MAIN, input.dispatchId(), 399L);
        command(fixture, ROUTE, "swapped-binding-stop", "/stop");
        assertThat(result(fixture, "swapped-binding-stop")).isEqualTo("IM_STOP_NONE");
        assertThat(cancelRequested(MAIN, input.dispatchId())).isFalse();

        changeDispatchBinding(MAIN, input.dispatchId(), fixture.binding().id());
        when(agent.status(MAIN, 997L)).thenThrow(new ImException("IM_AGENT_RUN_NOT_FOUND"));
        command(fixture, ROUTE, "unknown-status", "/stop");
        assertThat(result(fixture, "unknown-status")).isEqualTo("IM_STOP_UNKNOWN:" + input.dispatchId() + ":997");
        assertThat(cancelRequested(MAIN, input.dispatchId())).isTrue();
    }

    @Test
    void concurrentDuplicateResetAdvancesExactlyOneGenerationAndQueuesOneDelivery() throws Exception {
        var fixture = fixture(MAIN);
        var input = issueInput(fixture, ROUTE, "input");
        markComplete(MAIN, input.dispatchId());
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var first = executor.submit(() -> command(fixture, ROUTE, "same-reset", "/new"));
            var second = executor.submit(() -> command(fixture, ROUTE, "same-reset", "/new"));
            first.get(15, TimeUnit.SECONDS);
            second.get(15, TimeUnit.SECONDS);
        }
        assertThat(new ImProviderRouteStore(jdbc).generation(MAIN, fixture.channel().id(), ROUTE)).isEqualTo(1L);
        assertThat(result(fixture, "same-reset")).isEqualTo("IM_NEW");
        verify(work, times(1)).delivery(any(), anyLong());
    }

    @Test
    void receiptAddressFailureRollsBackTheResetAndDelivery() {
        var fixture = fixture(MAIN);
        var input = issueInput(fixture, ROUTE, "input");
        markComplete(MAIN, input.dispatchId());
        assertThatThrownBy(() -> commands.accept(fixture.channel(), "sender", ROUTE, "retry", ImContent.text("/new"),
                ORIGIN, accepted -> { throw new IllegalStateException("address storage failed"); }))
                .isInstanceOf(IllegalStateException.class);
        assertThat(storedMessages.inbox(MAIN, fixture.channel().id(), "retry")).isNull();
        assertThat(commands.resolveRegular(fixture.channel(), ROUTE, "later", ORIGIN).conversationKey()).isEqualTo(ROUTE);
        command(fixture, ROUTE, "retry", "/new");
        assertThat(result(fixture, "retry")).isEqualTo("IM_NEW");
    }

    private Fixture fixture(ImScope scope) {
        Long channelId = IDS.incrementAndGet();
        long user = IDS.incrementAndGet();
        long session = IDS.incrementAndGet();
        var now = CLOCK.instant();
        var channel = new ImChannel(channelId, scope.tenantId(), scope.sourceAppId(), "public-" + channelId,
                ImChannelType.PROVIDER, ImChannelStatus.ACTIVE, 41L, "main", null, false, user, user, now, now, 0);
        configurations.insertChannel(channel);
        var context = new SecurityContext(new TenantContext(scope.tenantId(), "tenant", "BUSINESS", "Tenant", 0L),
                new AppContext(scope.sourceAppId(), "app", "App", 0L), Set.of(scope.tenantId()),
                new SecurityActor(PrincipalType.SYS_USER, user, "User", "INTERNAL"), Set.of(),
                Set.of("im:message:send", "agent:thread:run", "im:message:cancel", "im:conversation:read"),
                List.of(new SecurityDataScope("im", DataScopeType.ALL, null)), null, Set.of(), Set.of(),
                "im-test", AuthenticationMethod.BEARER, session);
        var identity = new ImExecutionIdentity("identity-" + user, scope, user, session);
        var binding = new ImExternalBinding(IDS.incrementAndGet(), scope.tenantId(), scope.sourceAppId(), channelId,
                "sender", user, ImBindingStatus.ACTIVE, identity.reference(), session, user, now, user, now, null, null);
        configurations.insertExternalBinding(binding, "%064x".formatted(user));
        when(identities.capture(context)).thenReturn(identity);
        when(identities.validate(identity)).thenReturn(context);
        return new Fixture(scope, channel, binding, context);
    }

    private ImMessageService.Acceptance issueInput(Fixture fixture, String route, String messageKey) {
        var resolved = commands.resolveRegular(fixture.channel(), route, messageKey, ORIGIN);
        var existing = jdbc.queryForList("""
                select id from im_conversation where tenant_id=? and source_app_id=? and channel_id=? and external_key=?
                """, Long.class, fixture.scope().tenantId(), fixture.scope().sourceAppId(), fixture.channel().id(), resolved.conversationKey());
        Long conversation = existing.isEmpty() ? conversations.create(fixture.context(), fixture.channel().id(),
                resolved.conversationKey(), resolved.proof()).id() : existing.getFirst();
        return messages.receive(fixture.context(), new ImMessageService.Receive(conversation, messageKey,
                ImContent.text("Question"), ImVisibility.RECIPIENT, null, fixture.binding().id()), resolved.proof());
    }

    private void command(Fixture fixture, String route, String key, String raw) {
        commands.accept(fixture.channel(), "sender", route, key, ImContent.text(raw), ORIGIN, accepted -> { });
    }

    private String result(Fixture fixture, String key) {
        var inbox = storedMessages.inbox(fixture.scope(), fixture.channel().id(), key);
        return storedMessages.findMessage(fixture.scope(), inbox.messageId()).resultKey();
    }

    private static void markComplete(ImScope scope, Long dispatchId) {
        jdbc.update("update im_dispatch set state='COMPLETE' where tenant_id=? and source_app_id=? and id=?",
                scope.tenantId(), scope.sourceAppId(), dispatchId);
    }

    private static void changeDispatchBinding(ImScope scope, Long dispatchId, Long bindingId) {
        jdbc.update("update im_dispatch set external_binding_id=? where tenant_id=? and source_app_id=? and id=?",
                bindingId, scope.tenantId(), scope.sourceAppId(), dispatchId);
    }

    private static void setActive(ImScope scope, Long dispatchId, Long runId) {
        jdbc.update("update im_dispatch set state='ACTIVE',run_id=? where tenant_id=? and source_app_id=? and id=?",
                runId, scope.tenantId(), scope.sourceAppId(), dispatchId);
        jdbc.update("""
                update im_conversation c set active_dispatch_id=d.id from im_dispatch d
                where d.tenant_id=? and d.source_app_id=? and d.id=? and c.tenant_id=d.tenant_id
                    and c.source_app_id=d.source_app_id and c.id=d.conversation_id
                """, scope.tenantId(), scope.sourceAppId(), dispatchId);
    }

    private static String state(ImScope scope, Long dispatchId) {
        return jdbc.queryForObject("select state from im_dispatch where tenant_id=? and source_app_id=? and id=?",
                String.class, scope.tenantId(), scope.sourceAppId(), dispatchId);
    }

    private static boolean cancelRequested(ImScope scope, Long dispatchId) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                select cancel_requested from im_dispatch where tenant_id=? and source_app_id=? and id=?
                """, Boolean.class, scope.tenantId(), scope.sourceAppId(), dispatchId));
    }

    private record Fixture(ImScope scope, ImChannel channel, ImExternalBinding binding, SecurityContext context) { }
}
