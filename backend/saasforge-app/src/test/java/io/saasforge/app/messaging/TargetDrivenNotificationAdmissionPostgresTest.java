package io.saasforge.app.messaging;

import io.saasforge.asynctask.port.AsyncJobTrigger;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.messaging.core.config.MessagingBinding;
import io.saasforge.messaging.core.config.service.MessagingBindingService;
import io.saasforge.messaging.port.config.MessagingBindingRepository;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.notification.application.CreateMessageTemplateCommand;
import io.saasforge.notification.application.NotificationApplicationService;
import io.saasforge.notification.application.PublishMessageTemplateCommand;
import io.saasforge.notification.application.SendManualNotificationCommand;
import io.saasforge.notification.application.TemplateBinding;
import io.saasforge.notification.application.recipient.RecipientStrategyBinding;
import io.saasforge.notification.domain.MessageChannel;
import io.saasforge.notification.domain.MessageType;
import io.saasforge.notification.port.NotificationDeliveryRouting;
import io.saasforge.security.SecurityContext;
import io.saasforge.testsupport.PlatformSchemaFixture;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import javax.sql.DataSource;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;

/** Actual application, PostgreSQL, target pins and Outbox; no external notification supplier. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE, properties = {
        "saasforge.messaging.enabled=true", "saasforge.messaging.outbox.enabled=false",
        "saasforge.messaging.consumer.enabled=false", "saasforge.notification.delivery.trigger-mode=MQ",
        "saasforge.scheduled-task.bootstrap-enabled=false", "saasforge.scheduled-task.registry-reconciler.enabled=false"
})
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@Testcontainers
class TargetDrivenNotificationAdmissionPostgresTest {
    @Container
    static final PostgreSQLContainer DATABASE = new PostgreSQLContainer("postgres:18-alpine");
    @DynamicPropertySource
    static void database(DynamicPropertyRegistry properties) {
        properties.add("spring.datasource.url", DATABASE::getJdbcUrl);
        properties.add("spring.datasource.username", DATABASE::getUsername);
        properties.add("spring.datasource.password", DATABASE::getPassword);
    }
    @Autowired ApplicationContext context;
    @Autowired JdbcTemplate jdbc;
    @Autowired DataSource source;
    @Autowired NotificationApplicationService notifications;
    @Autowired MessagingBindingService bindings;
    @Autowired MessagingBindingRepository store;
    @MockitoSpyBean(name = "notificationDeliveryRouting") NotificationDeliveryRouting routing;
    @MockitoSpyBean(name = "asyncJobTrigger") AsyncJobTrigger trigger;
    String template;

    @BeforeEach
    void initialize() throws Exception {
        for (long app : List.of(11L, 22L)) PlatformSchemaFixture.seedScope(source, app, 1L);
        PersistentMessagingAcceptanceFixture.registerActor(jdbc);
        for (long app : List.of(11L, 22L)) store.findDefault(MetadataOwner.app(app), "async-job")
                .ifPresent(value -> bindings.clearDefault(actor(app), value.owner(), value.id(), value.versionNo()));
        template = "routing-" + UUID.randomUUID();
        for (long app : List.of(11L, 22L)) {
            var draft = notifications.createTemplate(new CreateMessageTemplateCommand(actor(app), MetadataScope.TENANT,
                    template, "Routing regression", MessageChannel.INBOX, MessageType.TRANSACTIONAL,
                    "en", 1, "Subject", "Body", null, "{}", "{}"));
            notifications.publishTemplate(new PublishMessageTemplateCommand(actor(app), MetadataScope.TENANT, draft.id()));
        }
    }

    @Test
    void automaticAndNamedAdmissionsAreScopedAndReplayIgnoresRevokedTargets() {
        var thread = notifications.sendManual(command(11, null, "thread", 1));
        assertThat(modes(thread.request().id())).containsExactly("THREAD");
        var first = selected(11);
        var mq = notifications.sendManual(command(11, null, "default", 1));
        assertThat(modes(mq.request().id())).containsExactly("MQ");
        assertThat(modes(notifications.sendManual(command(22, null, "other-app", 1)).request().id())).containsExactly("THREAD");
        bindings.clearDefault(actor(11), first.owner(), first.id(), first.versionNo());
        var namedCommand = command(11, first.code(), "named", 1);
        var named = notifications.sendManual(namedCommand);
        var current = store.find(first.owner(), first.id()).orElseThrow();
        bindings.disable(actor(11), current.owner(), current.id(), current.versionNo());
        assertThat(notifications.sendManual(namedCommand).request().id()).isEqualTo(named.request().id());
        assertThat(notifications.sendManual(command(11, null, "default", 1)).request().id()).isEqualTo(mq.request().id());
        assertThat(modes(mq.request().id())).containsExactly("MQ");
        assertThat(jdbc.queryForObject("select count(*) from messaging_async_job_target where source_app_id=11 and job_id in (select job_id from async_job where biz_id in (select id::text from message_delivery where request_id=?))", Long.class, named.request().id())).isOne();
        assertThat(modes(notifications.sendManual(command(11, null, "after-clear", 1)).request().id())).containsExactly("THREAD");
    }

    @Test
    void httpCallbacksUseScopedTargetsAndReplayRetainsTheOriginalBoundJob() {
        holdThreadHttpExecution();
        var firstCommand = httpCommand(11, null, "http-thread");
        var thread = notifications.sendManual(firstCommand);
        assertThat(modes(thread.request().id())).containsExactly("THREAD");
        var target = selected(11);
        var mqCommand = httpCommand(11, null, "http-default");
        var mq = notifications.sendManual(mqCommand);
        assertThat(modes(mq.request().id())).containsExactly("MQ");
        assertHttpJob(mq);
        assertThat(modes(notifications.sendManual(httpCommand(22, null, "http-other-app")).request().id()))
                .containsExactly("THREAD");
        bindings.disable(actor(11), target.owner(), target.id(), target.versionNo());
        var before = counts();
        assertThatThrownBy(() -> notifications.sendManual(mqCommand.withIdempotencyKey("new-" + UUID.randomUUID())))
                .hasMessageContaining("默认 MQ 目标");
        assertThat(counts()).isEqualTo(before);
        var replay = notifications.sendManual(mqCommand);
        assertThat(replay.request().id()).isEqualTo(mq.request().id());
        assertThat(replay.deliveries().getFirst().id()).isEqualTo(mq.deliveries().getFirst().id());
        assertHttpJob(replay);
        assertThat(counts()).isEqualTo(before);
        var disabled = store.find(target.owner(), target.id()).orElseThrow();
        bindings.clearDefault(actor(11), disabled.owner(), disabled.id(), disabled.versionNo());
        assertThat(modes(notifications.sendManual(firstCommand.withIdempotencyKey("after-clear-"+UUID.randomUUID())).request().id()))
                .containsExactly("THREAD");
    }

    @Test
    void aPublishedHttpRuleAuthorizesItsInitialMqPinFromTheUnboundLedgerInTheSameTransaction() {
        holdThreadHttpExecution();
        var target = active(11);
        var command = httpCommand(11, target.code(), "http-system-rule");
        var maintainer = actor(11);
        var rule = notifications.createEventRule(new io.saasforge.notification.application.CreateMessageEventRuleCommand(
                maintainer, MetadataScope.TENANT, "http-rule-"+UUID.randomUUID(), "HTTP rule",
                io.saasforge.notification.domain.MessageTriggerKey.event("payment.succeeded",1),
                null, null, command.templateBindings(), command.recipientStrategies(), List.of(),100,0,target.code()));
        var head = notifications.eventRulePublication(maintainer,rule);
        notifications.publishEventRule(maintainer,rule.id(),rule.tenantId(),head.draftRevisionId(),head.draftRevisionId().toString());
        var system = SecurityContext.systemExecution(maintainer.tenantContext(),
                context.getBean(io.saasforge.security.AppContextResolver.class).requireAppContext(11L),
                "http-event-trace","event:http-rule-fixture");
        var result = notifications.createFromTrigger(new io.saasforge.notification.application.CreateNotificationFromTriggerCommand(
                system,"http-event-"+UUID.randomUUID(),rule.triggerKey(),"payment",template,Map.of())).requestResult();
        assertThat(modes(result.request().id())).containsExactly("MQ");
        assertThat(result.request().mqBindingCode()).isEqualTo(target.code());
        assertThat(result.request().ruleRevisionId()).isNotNull();
        assertHttpJob(result);
        assertThat(jdbc.queryForObject("select count(*) from messaging_async_job_target where job_id=(select active_job_id from notification_http_delivery where delivery_id=?)",Long.class,result.deliveries().getFirst().id())).isOne();
    }

    private void holdThreadHttpExecution() {
        doAnswer(invocation -> {
            io.saasforge.asynctask.core.AsyncJob job = invocation.getArgument(0);
            return job.triggerMode()==AsyncJobTriggerMode.THREAD ? null : invocation.callRealMethod();
        }).when(trigger).trigger(any());
    }

    private SendManualNotificationCommand httpCommand(long app, String target, String key) {
        var user = httpMaintainer(app);
        String code = "http-"+UUID.randomUUID();
        var profile = context.getBean(io.saasforge.httpclient.core.service.HttpEndpointProfileService.class).create(user,
                new io.saasforge.httpclient.core.service.CreateHttpEndpointProfileCommand(app,1L,code,"HTTP routing",
                        java.net.URI.create("https://callback.invalid"),List.of("/*"),java.util.Set.of("POST"),
                        java.util.Set.of("Content-Type","Idempotency-Key","X-Request-Id"),false,
                        io.saasforge.httpclient.core.model.HttpAuthType.NONE,null,java.time.Duration.ofSeconds(10),user.actor().actorId()));
        var account = context.getBean(io.saasforge.notification.application.MessageChannelAccountManagementService.class)
                .create(new io.saasforge.notification.application.CreateMessageChannelAccountCommand(
                user,MessageChannel.HTTP_CALLBACK,"http-callback","HTTP target",null,null,0,"{}",null,null,null,null,profile.id(),"/callback"));
        var draft = notifications.createTemplate(new CreateMessageTemplateCommand(user,MetadataScope.TENANT,code,"HTTP routing",
                MessageChannel.HTTP_CALLBACK,MessageType.TRANSACTIONAL,"en",1,"HTTP","Body",null,"{}","{}"));
        notifications.publishTemplate(new PublishMessageTemplateCommand(user,MetadataScope.TENANT,draft.id()));
        return new SendManualNotificationCommand(user,MessageType.TRANSACTIONAL,"http-routing",template,Map.of(),
                List.of(new TemplateBinding(MessageChannel.HTTP_CALLBACK,code,true)),
                List.of(new RecipientStrategyBinding("FIXED_RECIPIENTS",List.of(MessageChannel.HTTP_CALLBACK),true,
                        Map.of("recipients",List.of(Map.of("recipientType","HTTP_CALLBACK_TARGET","recipientId",account.id().toString(),"channels",List.of("HTTP_CALLBACK")))))),
                template+":"+key,0).withMqBindingCode(target);
    }

    private SecurityContext httpMaintainer(long app) {
        long user = PersistentMessagingAcceptanceFixture.ACTOR;
        jdbc.update("insert into sys_user_tenant(id,user_id,tenant_id,status,created_at,updated_at) values (?, ?,1,'ACTIVE',now(),now()) on conflict do nothing",
                com.baomidou.mybatisplus.core.toolkit.IdWorker.getId(), user);
        jdbc.update("insert into sys_tenant_app(id,tenant_id,app_id,status,enabled_at,created_at,updated_at) values (?,1,?,'ACTIVE',now(),now(),now()) on conflict do nothing",
                com.baomidou.mybatisplus.core.toolkit.IdWorker.getId(), app);
        jdbc.update("insert into sys_role(id,tenant_id,role_code,role_name,user_type,status,created_at,updated_at) values (?,1,'SUPER_ADMIN','HTTP routing fixture','INTERNAL','ACTIVE',now(),now()) on conflict do nothing",
                com.baomidou.mybatisplus.core.toolkit.IdWorker.getId());
        Long role = jdbc.queryForObject("select id from sys_role where tenant_id=1 and role_code='SUPER_ADMIN'", Long.class);
        jdbc.update("insert into sys_user_role(id,tenant_id,user_id,role_id,created_at) values (?,1,?,?,now()) on conflict do nothing",
                com.baomidou.mybatisplus.core.toolkit.IdWorker.getId(), user, role);
        String client = "http-routing-fixture-" + app;
        jdbc.update("insert into sys_app_client(id,app_id,client_code,client_name,client_type,status) values (?,?,?,'HTTP routing fixture','ADMIN_WEB','ACTIVE') on conflict do nothing",
                com.baomidou.mybatisplus.core.toolkit.IdWorker.getId(), app, client);
        var registeredApp = context.getBean(io.saasforge.security.AppContextResolver.class).requireAppContext(app);
        var current = context.getBean(io.saasforge.iam.application.IamAuthenticationService.class)
                .createSecurityContext(user, 1L, registeredApp);
        var session = context.getBean(io.saasforge.authsession.application.RefreshSessionService.class)
                .create(new io.saasforge.authsession.application.CreateRefreshSessionCommand(current,
                        io.saasforge.authsession.domain.RefreshClientType.ADMIN_WEB, client,
                        io.saasforge.authsession.domain.SessionAuthenticationOrigin.nativeAuthentication()));
        return current.withSessionId(session.sessionId());
    }

    private void assertHttpJob(io.saasforge.notification.application.MessageRequestResult result) {
        Long delivery = result.deliveries().getFirst().id();
        var row = jdbc.queryForMap("select h.generation,h.active_job_id,j.trigger_mode,j.max_attempts,j.retry_on_timeout,j.idempotency_key,j.payload::text as payload from notification_http_delivery h join async_job j on j.job_id=h.active_job_id where h.delivery_id=?",delivery);
        assertThat(row).containsEntry("generation",1).containsEntry("max_attempts",3).containsEntry("retry_on_timeout",false)
                .containsEntry("idempotency_key","notification:delivery:"+delivery+":http:1");
        assertThat(row.get("payload").toString()).contains("deliveryId",delivery.toString());
        assertThat(jdbc.queryForObject("select count(*) from async_job where job_type='notification.send-delivery' and biz_id=?",Long.class,delivery.toString())).isOne();
    }

    @Test
    void configuredButDisabledDefaultFailsWithoutWritingAnyNotificationRows() {
        var selected = selected(11);
        bindings.disable(actor(11), selected.owner(), selected.id(), selected.versionNo());
        var counts = counts();
        assertThatThrownBy(() -> notifications.sendManual(command(11, null, "disabled", 1)))
                .hasMessageContaining("默认 MQ 目标");
        assertThat(counts()).isEqualTo(counts);
    }

    @Test
    void unavailableMqCapabilityAndMidAdmissionFailureRollBackRequestsPinsJobsAndOutbox() {
        selected(11);
        var before = counts();
        doReturn(false).when(trigger).supports(AsyncJobTriggerMode.MQ);
        assertThatThrownBy(() -> notifications.sendManual(command(11, null, "unsupported", 1)))
                .hasMessageContaining("ASYNC_JOB_TRIGGER_MODE_UNAVAILABLE");
        assertThat(counts()).isEqualTo(before);
        doAnswer(invocation -> invocation.callRealMethod()).when(trigger).supports(AsyncJobTriggerMode.MQ);
        var calls = new AtomicInteger();
        doAnswer(invocation -> {
            if (calls.incrementAndGet() == 3) throw new IllegalStateException("controlled second delivery failure");
            return invocation.callRealMethod();
        }).when(routing).resolve(any(), isNull());
        assertThatThrownBy(() -> notifications.sendManual(command(11, null, "atomic", 2)))
                .hasMessageContaining("controlled second delivery failure");
        assertThat(counts()).isEqualTo(before);
    }

    @Test void clearingDefaultWaitsForAllDeliveriesToFinishAdmission() throws Exception { race("clear"); }
    @Test void settingDefaultWaitsForThreadAdmissionAndDoesNotMixDeliveryModes() throws Exception { race("set"); }
    @Test void disablingDefaultWaitsForMqAdmissionAndThenBlocksNewRequests() throws Exception { race("disable"); }

    private void race(String action) throws Exception {
        var target = active(11);
        if (!action.equals("set")) target = bindings.setDefault(actor(11), target.owner(), target.id(), target.versionNo());
        final var selected = target;
        var decided = new CountDownLatch(1);
        var finish = new CountDownLatch(1);
        var calls = new AtomicInteger();
        doAnswer(invocation -> {
            var result = invocation.callRealMethod();
            if (calls.incrementAndGet() == 2) {
                decided.countDown();
                if (!finish.await(15, TimeUnit.SECONDS)) throw new IllegalStateException("admission barrier timeout");
            }
            return result;
        }).when(routing).resolve(any(), isNull());
        try (var workers = Executors.newFixedThreadPool(2)) {
            var admission = workers.submit(() -> notifications.sendManual(command(11, null, "race-" + action, 2)));
            assertThat(decided.await(15, TimeUnit.SECONDS)).isTrue();
            var mutation = workers.submit(() -> switch (action) {
                case "clear" -> bindings.clearDefault(actor(11), selected.owner(), selected.id(), selected.versionNo());
                case "set" -> bindings.setDefault(actor(11), selected.owner(), selected.id(), selected.versionNo());
                case "disable" -> bindings.disable(actor(11), selected.owner(), selected.id(), selected.versionNo());
                default -> throw new IllegalArgumentException(action);
            });
            try {
                assertThatThrownBy(() -> mutation.get(300, TimeUnit.MILLISECONDS)).isInstanceOf(TimeoutException.class);
            } finally { finish.countDown(); }
            var result = admission.get(15, TimeUnit.SECONDS);
            mutation.get(15, TimeUnit.SECONDS);
            assertThat(modes(result.request().id())).containsExactly(action.equals("set") ? new String[]{"THREAD", "THREAD"} : new String[]{"MQ", "MQ"});
            if (action.equals("disable")) assertThatThrownBy(() -> notifications.sendManual(command(11, null, "after-disable", 1))).hasMessageContaining("默认 MQ 目标");
            else assertThat(modes(notifications.sendManual(command(11, null, "after-" + action, 1)).request().id())).containsExactly(action.equals("set") ? "MQ" : "THREAD");
        } finally { finish.countDown(); }
    }

    private MessagingBinding active(long app) { return TargetDrivenDefaultPostgresTest.active(context, MetadataOwner.app(app), "mq-" + UUID.randomUUID()); }
    private MessagingBinding selected(long app) {
        var target = active(app);
        return bindings.setDefault(actor(app), target.owner(), target.id(), target.versionNo());
    }
    private SecurityContext actor(long app) { return PersistentMessagingAcceptanceFixture.authority(jdbc, app); }
    private SendManualNotificationCommand command(long app, String target, String key, int recipients) {
        var people = java.util.stream.IntStream.range(0, recipients)
                .mapToObj(index -> Map.of("recipientType", "SYS_USER", "recipientId", Long.toString(PersistentMessagingAcceptanceFixture.ACTOR + index), "channels", List.of("INBOX"))).toList();
        return new SendManualNotificationCommand(actor(app), MessageType.TRANSACTIONAL, "routing-test", template,
                Map.of(), List.of(new TemplateBinding(MessageChannel.INBOX, template, true)),
                List.of(new RecipientStrategyBinding("FIXED_RECIPIENTS", List.of(MessageChannel.INBOX), true, Map.of("recipients", people))), template + ":" + key, 0).withMqBindingCode(target);
    }
    private List<String> modes(Long request) {
        return jdbc.queryForList("select j.trigger_mode from async_job j join message_delivery d on d.id::text=j.biz_id where j.job_type='notification.send-delivery' and d.request_id=? order by j.job_id", String.class, request);
    }
    private List<Long> counts() {
        return List.of("message_request", "message_delivery", "async_job", "messaging_async_job_target", "messaging_outbox_message", "notification_http_delivery", "notification_http_attempt").stream()
                .map(table -> jdbc.queryForObject("select count(*) from " + table, Long.class)).toList();
    }
}
