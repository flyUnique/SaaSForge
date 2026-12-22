package io.saasforge.app.messaging;

import io.saasforge.app.SaaSForgeApplication;
import io.saasforge.asynctask.core.AsyncJobScheduler;
import io.saasforge.common.id.MybatisPlusIdGenerator;
import io.saasforge.messaging.asynctask.AsyncJobMessageHandler;
import io.saasforge.messaging.autoconfigure.MessagingProperties;
import io.saasforge.messaging.core.MessageBrokerType;
import io.saasforge.messaging.core.MessageChannel;
import io.saasforge.messaging.core.MessageDestination;
import io.saasforge.messaging.core.MessageEnvelope;
import io.saasforge.messaging.core.MessagePublishMode;
import io.saasforge.messaging.core.MessageMetrics;
import io.saasforge.messaging.core.MicrometerMessageMetrics;
import io.saasforge.messaging.port.BrokerMessageSender;
import io.saasforge.messaging.port.MessageHandler;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.notification.application.CreateMessageTemplateCommand;
import io.saasforge.notification.application.NotificationApplicationService;
import io.saasforge.notification.application.PublishMessageTemplateCommand;
import io.saasforge.notification.application.SendManualNotificationCommand;
import io.saasforge.notification.application.TemplateBinding;
import io.saasforge.notification.application.recipient.RecipientStrategyBinding;
import io.saasforge.notification.adapter.messaging.LocalMessageChannelPort;
import io.saasforge.notification.domain.MessageType;
import io.saasforge.notification.port.MessageChannelPort;
import io.saasforge.notification.port.SendMessageCommand;
import io.saasforge.notification.port.SendMessageResult;
import io.saasforge.security.AppContextResolver;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityDataScope;
import io.saasforge.security.TenantContext;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.aopalliance.intercept.MethodInterceptor;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.locks.LockSupport;

/** Boots the actual application; only the local notification peer and fault barriers belong to the test. */
public final class NotificationBrokerAcceptanceProcess {
    static final String TEMPLATE = "notification-acceptance";
    static final long ACTOR = 90001L;
    private static final String RULE_EVENT = "notification-acceptance.ready";
    private static final String RULE_ACTION = "notification-acceptance.send";
    private NotificationBrokerAcceptanceProcess() { }

    public static void main(String[] args) throws Exception {
        AcceptanceCommandLoop.run(args, NotificationBrokerAcceptanceProcess::command,
                SaaSForgeApplication.class, NotificationFixtureConfiguration.class);
    }

    private static Object command(ConfigurableApplicationContext context, String[] command) throws Exception {
        JdbcTemplate jdbc = context.getBean(JdbcTemplate.class);
        if ("configure".equals(command[1])) {
            return PersistentMessagingAcceptanceFixture.configure(context,command[2],command[3],command[4],"async-job","async-job",command.length<=5,command.length>5?command[5]:command[4]);
        }
        if ("clear-defaults".equals(command[1])) {
            var store = context.getBean(io.saasforge.messaging.port.config.MessagingBindingRepository.class);
            var bindings = context.getBean(io.saasforge.messaging.core.config.service.MessagingBindingService.class);
            for (long app : List.of(11L, 22L)) store.findDefault(io.saasforge.metadata.MetadataOwner.app(app), "async-job")
                    .ifPresent(value -> bindings.clearDefault(PersistentMessagingAcceptanceFixture.authority(jdbc, app), value.owner(), value.id(), value.versionNo()));
            return Map.of("cleared", true);
        }
        if ("binding".equals(command[1])) {
            var owner = io.saasforge.metadata.MetadataOwner.app(11L);
            var store = context.getBean(io.saasforge.messaging.port.config.MessagingBindingRepository.class);
            var root = store.findByCode(owner, command[3]).orElseThrow();
            var actor = PersistentMessagingAcceptanceFixture.authority(jdbc, 11L);
            var service = context.getBean(io.saasforge.messaging.core.config.service.MessagingBindingService.class);
            var saved = switch (command[2]) {
                case "clear" -> service.clearDefault(actor, owner, root.id(), root.versionNo());
                case "disable" -> service.disable(actor, owner, root.id(), root.versionNo());
                case "activate" -> service.activate(actor, owner, root.id(), root.versionNo(), root.activeRevisionId());
                default -> throw new IllegalArgumentException("unknown binding fixture action");
            };
            return Map.of("id", saved.id().toString(), "defaultTarget", saved.defaultTarget(), "status", saved.status().name());
        }
        if (List.of("default","observations").contains(command[1])) return PersistentMessagingAcceptanceFixture.managementCommand(context,command);
        if ("rule".equals(command[1])) {
            return configureRule(context, command);
        }
        if (List.of("event", "action").contains(command[1])) {
            return triggerRule(context, command);
        }
        if ("event-replay".equals(command[1])) {
            var envelope = context.getBean(ObjectMapper.class).readValue(command[2], io.saasforge.event.model.EventEnvelope.class);
            context.getBean(io.saasforge.notification.adapter.messaging.NotificationEventListener.class).onEvent(envelope);
            return Map.of("replayed", envelope.eventId());
        }
        if ("scan".equals(command[1])) {
            return context.getBean(AsyncJobScheduler.class).runDueJobsWithSummary(100);
        }
        if ("metrics".equals(command[1])) {
            long skipped = context.getBean("notificationAcceptanceRegistry", MeterRegistry.class).find("saasforge.messaging.consumer.duration")
                    .tag("outcome", "skipped").timers().stream().mapToLong(io.micrometer.core.instrument.Timer::count).sum();
            return Map.of("skipped", skipped);
        }
        if ("replay".equals(command[1])) {
            var envelope = context.getBean(ObjectMapper.class).readValue(command[2], MessageEnvelope.class);
            BrokerAcceptanceReplay.send(context,envelope);
            return Map.of("replayed", envelope.messageId());
        }
        if (!"create".equals(command[1])) {
            throw new IllegalArgumentException("unknown notification acceptance command");
        }
        long tenant = Long.parseLong(command[2]);
        long app = Long.parseLong(command[3]);
        requireScope(tenant, app);
        SecurityContext security = command.length > 9
                ? new SecurityContext(tenant(tenant), context.getBean(AppContextResolver.class).requireAppContext(app),
                        new SecurityActor(PrincipalType.SYS_USER, ACTOR, "Registered acceptance operator", "INTERNAL"),
                        Set.of(), Set.of("notification:message:manage", "messaging:binding:use"),
                        List.of(new SecurityDataScope("notification:message", DataScopeType.ALL, null)), "trace-" + command[4])
                : SecurityContext.systemExecution(tenant(tenant), context.getBean(AppContextResolver.class).requireAppContext(app),
                        "trace-" + command[4], "acceptance:notification:" + command[4]);
        var transaction = new TransactionTemplate(context.getBean(PlatformTransactionManager.class));
        return transaction.execute(status -> {
            jdbc.update("""
                    insert into notification_acceptance_control(tenant_id,source_app_id,request_key,
                        failures_remaining,block_provider,block_after_job)
                    values (?,?,?,?,?,?) on conflict (tenant_id,source_app_id,request_key) do nothing
                    """, tenant, app, command[4], Integer.parseInt(command[6]),
                    Boolean.parseBoolean(command[7]), Boolean.parseBoolean(command[8]));
            var result = context.getBean(NotificationApplicationService.class).sendManual(new SendManualNotificationCommand(
                    security, MessageType.TRANSACTIONAL, "acceptance", command[4], Map.of("value", "durable notice"),
                    List.of(new TemplateBinding(io.saasforge.notification.domain.MessageChannel.INBOX, TEMPLATE, true)),
                    List.of(new RecipientStrategyBinding("FIXED_RECIPIENTS",
                            List.of(io.saasforge.notification.domain.MessageChannel.INBOX), true,
                            Map.of("recipients", List.of(Map.of("recipientType", "SYS_USER", "recipientId", Long.toString(ACTOR),
                                    "channels", List.of("INBOX")))))), command[4], 0)
                    .withMqBindingCode(command.length > 9 ? command[9] : null));
            long delivery = result.deliveries().getFirst().id();
            long job = jdbc.queryForObject("""
                    select job_id from async_job where tenant_id=? and source_app_id=?
                    and job_type='notification.send-delivery' and biz_id=?
                    """, Long.class, tenant, app, Long.toString(delivery));
            long admitted = jdbc.queryForObject("""
                    select count(*) from messaging_outbox_message where tenant_id=? and source_app_id=?
                    and payload->>'jobId'=?
                    """, Long.class, tenant, app, Long.toString(job));
            if (Boolean.parseBoolean(command[5])) {
                status.setRollbackOnly();
            }
            return Map.of("requestId", result.request().id().toString(), "deliveryId", Long.toString(delivery),
                    "jobId", Long.toString(job), "admittedBeforeCommit", admitted);
        });
    }

    private static SecurityContext ruleActor(ConfigurableApplicationContext context) {
        return new SecurityContext(tenant(1L), context.getBean(AppContextResolver.class).requireAppContext(11L),
                new SecurityActor(PrincipalType.SYS_USER, ACTOR, "Registered acceptance operator", "INTERNAL"),
                Set.of(), Set.of("notification:message:read", "notification:message:manage", "messaging:binding:use"),
                List.of(new SecurityDataScope("notification:message", DataScopeType.ALL, null)), "trace-rule-fixture");
    }

    private static Object configureRule(ConfigurableApplicationContext context, String[] command) {
        var notifications = context.getBean(NotificationApplicationService.class);
        var repository = context.getBean(io.saasforge.notification.port.NotificationRepository.class);
        var actor = ruleActor(context);
        var trigger = "ACTION".equals(command[5])
                ? io.saasforge.notification.domain.MessageTriggerKey.action(RULE_ACTION, io.saasforge.event.action.ActionOutcome.SUCCEEDED, 1)
                : io.saasforge.notification.domain.MessageTriggerKey.event(RULE_EVENT, 1);
        var templates = List.of(new TemplateBinding(io.saasforge.notification.domain.MessageChannel.INBOX, TEMPLATE, true));
        var recipients = List.of(new RecipientStrategyBinding("FIXED_RECIPIENTS",
                List.of(io.saasforge.notification.domain.MessageChannel.INBOX), true,
                Map.of("recipients", List.of(Map.of("recipientType", "SYS_USER", "recipientId", Long.toString(ACTOR), "channels", List.of("INBOX"))))));
        var existing = repository.findExactEventRuleByCode(11L, 1L, command[2]);
        io.saasforge.notification.domain.MessageEventRule rule;
        if (existing.isEmpty()) {
            rule = notifications.createEventRule(new io.saasforge.notification.application.CreateMessageEventRuleCommand(
                    actor, MetadataScope.TENANT, command[2], "Native Broker rule", trigger, "acceptance", command[2],
                    templates, recipients, List.of(), 100, 0, command[3]));
        } else {
            var current = existing.orElseThrow();
            rule = notifications.updateEventRule(new io.saasforge.notification.application.UpdateMessageEventRuleCommand(
                    actor, MetadataScope.TENANT, current.id(), "Native Broker rule", trigger, "acceptance", command[2],
                    templates, recipients, List.of(), 100, 0, notifications.eventRulePublication(actor, current).versionNo(), command[3]));
        }
        var head = notifications.eventRulePublication(actor, rule);
        if (Boolean.parseBoolean(command[4])) {
            notifications.publishEventRule(actor, rule.id(), 1L, head.draftRevisionId(), head.draftRevisionId().toString());
        }
        return Map.of("ruleId", rule.id().toString(), "revisionId", head.draftRevisionId().toString(), "target", command[3]);
    }

    private static Object triggerRule(ConfigurableApplicationContext context, String[] command) {
        var actor = ruleActor(context);
        var eventContext = io.saasforge.event.model.StandardEventContext.from(actor).toEventContext();
        var tx = new TransactionTemplate(context.getBean(PlatformTransactionManager.class));
        boolean action = "action".equals(command[1]);
        Object envelope = tx.execute(status -> action
                ? context.getBean(io.saasforge.event.action.ActionTriggerPublisher.class).publishSucceeded(
                        RULE_ACTION, 1, "acceptance", command[2], Map.of("value", "durable notice"), eventContext)
                : context.getBean(io.saasforge.event.publisher.EventPublisher.class).publish(new RuleEvent(command[2],
                        Map.of("value", "durable notice", "notificationIdempotencyKey", command[3],
                                "mqBindingCode", "untrusted-payload-target", "sourceAppId", "22")), eventContext));
        var jdbc = context.getBean(JdbcTemplate.class);
        var request = jdbc.queryForMap("select id,idempotency_key from message_request where tenant_id=1 and source_app_id=11 and biz_id=? order by id desc limit 1", command[2]);
        long delivery = jdbc.queryForObject("select id from message_delivery where request_id=?", Long.class, request.get("id"));
        long job = jdbc.queryForObject("select job_id from async_job where tenant_id=1 and source_app_id=11 and job_type='notification.send-delivery' and biz_id=?", Long.class, Long.toString(delivery));
        jdbc.update("insert into notification_acceptance_control values (1,11,?,?,false,false) on conflict do nothing", request.get("idempotency_key"), Integer.parseInt(command[4]));
        return Map.of("requestId", request.get("id").toString(), "deliveryId", Long.toString(delivery),
                "jobId", Long.toString(job), "key", request.get("idempotency_key"), "event", envelope);
    }

    private record RuleEvent(String aggregateId, Map<String, Object> payload) implements io.saasforge.event.model.DomainEvent {
        @Override public String eventType() { return RULE_EVENT; }
        @Override public String aggregateType() { return "acceptance"; }
    }

    private static void requireScope(long tenant, long app) {
        if (!List.of(1L, 2L).contains(tenant) || !List.of(11L, 22L).contains(app)) {
            throw new IllegalArgumentException("unregistered notification acceptance scope");
        }
    }

    private static TenantContext tenant(long tenant) {
        return new TenantContext(tenant, "tenant-" + tenant, tenant==1?"ADMIN":"ORGANIZATION", "Fixture tenant " + tenant, 0L);
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class NotificationFixtureConfiguration {
        private static Map<String, io.saasforge.event.catalog.EventFieldDefinition> ruleFields() {
            return Map.of("value", new io.saasforge.event.catalog.EventFieldDefinition("value",
                    io.saasforge.event.catalog.EventFieldType.STRING, true, false, true, false, "Notice content"),
                    "bizType", new io.saasforge.event.catalog.EventFieldDefinition("bizType",
                            io.saasforge.event.catalog.EventFieldType.STRING, false, true, false, false, "Business type"),
                    "bizId", new io.saasforge.event.catalog.EventFieldDefinition("bizId",
                            io.saasforge.event.catalog.EventFieldType.STRING, false, true, false, false, "Business reference"));
        }

        @Bean
        io.saasforge.event.catalog.EventDefinitionProvider notificationFixtureEvents() {
            return new io.saasforge.event.catalog.EventDefinitionProvider() {
                @Override public String sourceModule() { return "notification-acceptance"; }
                @Override public String providerId() { return "notification-acceptance-events"; }
                @Override public java.util.Collection<io.saasforge.event.catalog.EventDefinition> definitions() {
                    return List.of(new io.saasforge.event.catalog.EventDefinition(RULE_EVENT, "Acceptance ready",
                            "Owned native fixture event", sourceModule(), "acceptance", 1, true, ruleFields()));
                }
            };
        }

        @Bean
        io.saasforge.event.action.ActionDefinitionProvider notificationFixtureActions() {
            return new io.saasforge.event.action.ActionDefinitionProvider() {
                @Override public String sourceModule() { return "notification-acceptance"; }
                @Override public String providerId() { return "notification-acceptance-actions"; }
                @Override public java.util.Collection<io.saasforge.event.action.ActionDefinition> definitions() {
                    return List.of(new io.saasforge.event.action.ActionDefinition(RULE_ACTION, "Acceptance send",
                            "Owned native fixture action", sourceModule(), io.saasforge.event.action.ActionOutcome.SUCCEEDED,
                            1, true, ruleFields()));
                }
            };
        }

        @Bean("notificationAcceptanceRegistry")
        SimpleMeterRegistry notificationAcceptanceRegistry() {
            return new SimpleMeterRegistry();
        }

        @Bean
        MessageMetrics notificationAcceptanceMetrics(@Qualifier("notificationAcceptanceRegistry") MeterRegistry registry) {
            return new MicrometerMessageMetrics(registry);
        }

        @Bean
        ApplicationRunner notificationFixtureTemplates(JdbcTemplate jdbc, NotificationApplicationService notifications,
                AppContextResolver apps) {
            return arguments -> {
                for (long app : List.of(11L, 22L)) {
                    for (long tenant : List.of(1L, 2L)) {
                        if (jdbc.queryForObject("select count(*) from message_template where app_id=? and tenant_id=?"
                                + " and template_code=?", Integer.class, app, tenant, TEMPLATE) > 0) {
                            continue;
                        }
                        var actor = new SecurityContext(tenant(tenant), apps.requireAppContext(app),
                                new SecurityActor(PrincipalType.SYS_USER, ACTOR, "Registered acceptance operator", "INTERNAL"),
                                Set.of(), Set.of("notification:message:manage"),
                                List.of(new SecurityDataScope("notification:message", DataScopeType.ALL, null)), "trace-fixture");
                        var template = notifications.createTemplate(new CreateMessageTemplateCommand(actor, MetadataScope.TENANT,
                                TEMPLATE, "Acceptance notice", io.saasforge.notification.domain.MessageChannel.INBOX,
                                MessageType.TRANSACTIONAL, "en", 1, "Acceptance", "Hello {{value}}", null,
                                "{\"value\":{\"type\":\"STRING\",\"required\":true}}", "{}"));
                        notifications.publishTemplate(new PublishMessageTemplateCommand(actor, MetadataScope.TENANT, template.id()));
                    }
                }
            };
        }

        @Bean("localInboxMessageChannelPort")
        MessageChannelPort notificationFixturePeer(JdbcTemplate jdbc) {
            return new LocalMessageChannelPort(io.saasforge.notification.domain.MessageChannel.INBOX) {
                @Override
                public SendMessageResult send(SendMessageCommand command) {
                    long attempt = MybatisPlusIdGenerator.nextId();
                    jdbc.update("""
                            insert into notification_acceptance_attempt(id,tenant_id,source_app_id,delivery_id,execution_ref,thread_name,outcome)
                            values (?,?,?,?,?,?,'STARTED')
                            """, attempt, command.tenantId(), command.sourceAppId(), command.deliveryId(),
                            "acceptance-process:" + ProcessHandle.current().pid(), Thread.currentThread().getName());
                    var control = jdbc.queryForMap("""
                            select control.* from notification_acceptance_control control
                            join message_request request on request.tenant_id=control.tenant_id
                                and request.source_app_id=control.source_app_id and request.idempotency_key=control.request_key
                            join message_delivery delivery on delivery.request_id=request.id and delivery.tenant_id=request.tenant_id
                            where delivery.id=? and control.tenant_id=? and control.source_app_id=?
                            """, command.deliveryId(), command.tenantId(), command.sourceAppId());
                    if (Boolean.TRUE.equals(control.get("block_provider"))) {
                        blockUntilKilled();
                    }
                    int failed = jdbc.update("""
                            update notification_acceptance_control set failures_remaining=failures_remaining-1
                            where tenant_id=? and source_app_id=? and request_key=? and failures_remaining>0
                            """, command.tenantId(), command.sourceAppId(), control.get("request_key"));
                    jdbc.update("update notification_acceptance_attempt set outcome=? where id=?",
                            failed > 0 ? "RETRYABLE_FAILURE" : "ACCEPTED", attempt);
                    return failed > 0
                            ? new SendMessageResult(false, null, "FAILED", "CONTROLLED_CHANNEL_FAILURE", "retry this delivery")
                            : super.send(command);
                }
            };
        }

        @Bean
        static BeanPostProcessor notificationCompletionCrashBarrier(ObjectProvider<JdbcTemplate> jdbc,
                ObjectProvider<ObjectMapper> json, ObjectProvider<org.springframework.core.env.Environment> environment) {
            return new BeanPostProcessor() {
                @Override
                public Object postProcessAfterInitialization(Object bean, String name) {
                    if (bean instanceof io.saasforge.notification.port.NotificationDeliveryJobStatePort) {
                        ProxyFactory recovery = new ProxyFactory(bean);
                        recovery.setInterfaces(io.saasforge.notification.port.NotificationDeliveryJobStatePort.class);
                        recovery.setProxyTargetClass(false);
                        recovery.addAdvice((MethodInterceptor) invocation -> {
                            Object result = invocation.proceed();
                            if (environment.getObject().getProperty("notification.acceptance.block-terminal-recovery", Boolean.class, false)
                                    && result instanceof java.util.Optional<?> stopped && stopped.isPresent()) {
                                blockUntilKilled();
                            }
                            return result;
                        });
                        return recovery.getProxy();
                    }
                    if (!(bean instanceof AsyncJobMessageHandler)) {
                        return bean;
                    }
                    ProxyFactory proxy = new ProxyFactory(bean);
                    proxy.setInterfaces(MessageHandler.class);
                    proxy.setProxyTargetClass(false);
                    proxy.addAdvice((MethodInterceptor) invocation -> {
                        Object result = invocation.proceed();
                        if ("handle".equals(invocation.getMethod().getName())) {
                            MessageEnvelope envelope = (MessageEnvelope) invocation.getArguments()[0];
                            long job = Long.parseLong(json.getObject().readTree(envelope.payload()).path("jobId").asText());
                            int blocked = jdbc.getObject().queryForObject("""
                                    select count(*) from notification_acceptance_control control
                                    join message_request request on request.tenant_id=control.tenant_id
                                      and request.source_app_id=control.source_app_id and request.idempotency_key=control.request_key
                                    join message_delivery delivery on delivery.request_id=request.id
                                    join async_job job on job.biz_id=delivery.id::text and job.tenant_id=request.tenant_id
                                      and job.source_app_id=request.source_app_id and job.job_type='notification.send-delivery'
                                    where job.job_id=? and control.block_after_job=true
                                    """, Integer.class, job);
                            if (blocked > 0) {
                                blockUntilKilled();
                            }
                        }
                        return result;
                    });
                    return proxy.getProxy();
                }
            };
        }
    }

    private static void blockUntilKilled() {
        while (!Thread.currentThread().isInterrupted()) {
            LockSupport.parkNanos(100_000_000L);
        }
        throw new IllegalStateException("acceptance process interrupted");
    }
}
