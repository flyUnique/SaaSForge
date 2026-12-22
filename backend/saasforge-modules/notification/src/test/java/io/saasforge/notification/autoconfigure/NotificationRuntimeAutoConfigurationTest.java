package io.saasforge.notification.autoconfigure;

import io.saasforge.asynctask.autoconfigure.AsyncTaskRuntimeAutoConfiguration;
import io.saasforge.asynctask.core.AsyncJobService;
import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.asynctask.core.AsyncJobWorker;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.event.action.ActionCatalog;
import io.saasforge.event.action.ActionTriggerListener;
import io.saasforge.event.autoconfigure.EventRuntimeAutoConfiguration;
import io.saasforge.event.catalog.EventCatalog;
import io.saasforge.event.listener.DomainEventListener;
import io.saasforge.notification.adapter.channel.sms.RoutingSmsMessageChannelPort;
import io.saasforge.notification.adapter.channel.sms.SmsSender;
import io.saasforge.notification.adapter.channel.sms.SmsSenderContext;
import io.saasforge.notification.adapter.messaging.AsyncJobMessageDeliveryDispatchPort;
import io.saasforge.notification.adapter.messaging.LocalMessageChannelPort;
import io.saasforge.notification.adapter.messaging.NotificationActionTriggerListener;
import io.saasforge.notification.adapter.messaging.NotificationEventListener;
import io.saasforge.notification.adapter.messaging.NotificationSendJobHandler;
import io.saasforge.notification.application.MessageRuleValidator;
import io.saasforge.notification.application.MarkdownMessageBodyRenderer;
import io.saasforge.notification.application.InboxMessageViewFactory;
import io.saasforge.notification.application.MessageChannelAccountManagementService;
import io.saasforge.notification.application.NotificationApplicationService;
import io.saasforge.notification.application.NotificationRuleCatalog;
import io.saasforge.notification.application.NotificationRetentionService;
import io.saasforge.notification.application.TemplateVariableSchemaParser;
import io.saasforge.notification.application.email.EmailChannelPayloadCodec;
import io.saasforge.notification.application.email.EmailTemplateConfigurationParser;
import io.saasforge.notification.application.email.EmailTemplateInputResolver;
import io.saasforge.notification.application.recipient.bizref.BizReferenceRecipientLookupCatalog;
import io.saasforge.notification.application.recipient.iam.IamAudienceRecipientStrategyResolver;
import io.saasforge.notification.application.recipient.MessageRecipientStrategyCatalog;
import io.saasforge.notification.application.recipient.RecipientChannelPlanner;
import io.saasforge.notification.application.recipient.RecipientStrategyBindingJsonCodec;
import io.saasforge.notification.application.templateroute.MessageTemplateRouteStrategyCatalog;
import io.saasforge.notification.application.templateroute.region.ContactRegionTemplateRouteStrategyResolver;
import io.saasforge.notification.application.templateroute.sms.SmsPhoneRegionClassifier;
import io.saasforge.notification.domain.MessageChannel;
import io.saasforge.notification.domain.MessageDelivery;
import io.saasforge.notification.domain.RecipientType;
import io.saasforge.notification.port.MessageChannelPort;
import io.saasforge.notification.port.MessageDeliveryDispatchPort;
import io.saasforge.notification.port.NotificationAudienceResolverPort;
import io.saasforge.notification.port.NotificationRepository;
import io.saasforge.notification.port.SendMessageResult;
import io.saasforge.security.AppContext;
import io.saasforge.security.AppContextResolver;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class NotificationRuntimeAutoConfigurationTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(
                    AsyncTaskRuntimeAutoConfiguration.class,
                    EventRuntimeAutoConfiguration.class,
                    NotificationRuntimeAutoConfiguration.class,
                    NotificationMessagingAutoConfiguration.class
            ))
            .withBean(AsyncJobRepository.class, () -> mock(AsyncJobRepository.class))
            .withBean(AppContextResolver.class, () -> appId -> new AppContext(1L, "app-one", "App One", 0L))
            .withBean(io.saasforge.notification.application.MessageEventRulePublicationCoordinator.class, () -> org.mockito.Mockito.mock(io.saasforge.notification.application.MessageEventRulePublicationCoordinator.class))
                .withBean(NotificationRepository.class, () -> mock(NotificationRepository.class));

    @Test
    void legacyModeCannotOverrideUnconfiguredDefaultOrPreventStartup() {
        contextRunner.withPropertyValues("saasforge.notification.delivery.trigger-mode=manual")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    context.getBean(MessageDeliveryDispatchPort.class).validateSelection(security(), null);
                });
    }

    @Test
    void mqSelectionFailsAtAdmissionWhenNoMqTriggerIsInstalled() {
        contextRunner.withBean(io.saasforge.notification.port.NotificationDeliveryRouting.class,
                        () -> (security, code) -> AsyncJobTriggerMode.MQ)
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    org.assertj.core.api.Assertions.assertThatThrownBy(() ->
                            context.getBean(MessageDeliveryDispatchPort.class).validateSelection(security(), null))
                            .hasMessageContaining("ASYNC_JOB_TRIGGER_MODE_UNAVAILABLE");
                    org.mockito.Mockito.verifyNoInteractions(context.getBean(AsyncJobRepository.class));
                });
    }

    private static io.saasforge.security.SecurityContext security() {
        return io.saasforge.security.SecurityContext.systemExecution(
                new io.saasforge.security.TenantContext(1L, "test", "PLATFORM", "Test", 0L),
                new AppContext(2L, "app-two", "App Two", 0L), "trace-notification", "test:notification");
    }

    @Test
    void rejectsNonpositiveDeliveryExecutionTimeout() {
        contextRunner.withPropertyValues("saasforge.notification.delivery.execution-timeout=0s")
                .run(context -> assertThat(context).hasFailed());
    }

    @Test
    void persistsConfiguredMqModeAndRecoveryWindowInNotificationJob() {
        contextRunner.withPropertyValues("saasforge.notification.delivery.trigger-mode=THREAD",
                        "saasforge.notification.delivery.execution-timeout=17s")
                .withBean(io.saasforge.notification.port.NotificationDeliveryRouting.class, () -> (security, code) -> AsyncJobTriggerMode.MQ)
                .withBean(io.saasforge.asynctask.port.AsyncJobMessagePublisher.class, () -> job -> { })
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    var security = io.saasforge.security.SecurityContext.systemExecution(
                            new io.saasforge.security.TenantContext(1L, "test", "PLATFORM", "Test", 0L),
                            new AppContext(2L, "app-two", "App Two", 0L), "trace-notification", "test:notification");
                    MessageDelivery delivery = MessageDelivery.pending(2001L, 1L, 1001L, MessageChannel.EMAIL,
                            3001L, "delivery-test", 1, RecipientType.EMAIL_ADDRESS, null, "test-address-hash",
                            "t***@example.com", "Subject", "Body", 0, java.time.Instant.now());
                    context.getBean(MessageDeliveryDispatchPort.class).schedule(security, delivery);
                    var capture = org.mockito.ArgumentCaptor.forClass(AsyncJob.class);
                    org.mockito.Mockito.verify(context.getBean(AsyncJobRepository.class)).insert(capture.capture());
                    AsyncJob job = capture.getValue();
                    assertThat(job.triggerMode()).isEqualTo(AsyncJobTriggerMode.MQ);
                    assertThat(job.sourceAppId()).isEqualTo(2L);
                    assertThat(job.tenantId()).isEqualTo(1L);
                    assertThat(job.timeoutAt()).isEqualTo(job.createdAt().plusSeconds(17));
                    assertThat(job.retryOnTimeout()).isTrue();
                    assertThat(job.payload()).containsEntry("deliveryId", "2001");
                });
    }

    @Test
    void refusesNotificationApplicationWhenNoDeliveryMechanismIsAvailable() {
        NotificationRepository repository = mock(NotificationRepository.class);
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(
                        EventRuntimeAutoConfiguration.class, NotificationRuntimeAutoConfiguration.class))
                .withBean(io.saasforge.notification.application.MessageEventRulePublicationCoordinator.class, () -> org.mockito.Mockito.mock(io.saasforge.notification.application.MessageEventRulePublicationCoordinator.class))
                .withBean(NotificationRepository.class, () -> repository)
                .run(context -> {
                    assertThat(context).hasFailed();
                    org.mockito.Mockito.verifyNoInteractions(repository);
                });
    }

    @Test
    void acceptsAnExplicitCustomDeliveryMechanismWithoutAsyncJobService() {
        MessageDeliveryDispatchPort delivery = mock(MessageDeliveryDispatchPort.class);
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(
                        EventRuntimeAutoConfiguration.class, NotificationRuntimeAutoConfiguration.class))
                .withBean(io.saasforge.notification.application.MessageEventRulePublicationCoordinator.class, () -> org.mockito.Mockito.mock(io.saasforge.notification.application.MessageEventRulePublicationCoordinator.class))
                .withBean(NotificationRepository.class, () -> mock(NotificationRepository.class))
                .withBean(MessageDeliveryDispatchPort.class, () -> delivery)
                .run(context -> {
                    assertThat(context).hasNotFailed().hasSingleBean(NotificationApplicationService.class);
                    assertThat(context.getBean(MessageDeliveryDispatchPort.class)).isSameAs(delivery);
                });
    }

    @Test
    void registersNotificationRuntimeWithAsyncJobDispatchWithoutCircularDependency() {
        contextRunner.run(context -> {
            assertThat(context).hasSingleBean(AsyncJobService.class);
            assertThat(context).hasSingleBean(AsyncJobWorker.class);
            assertThat(context).hasSingleBean(io.saasforge.notification.application.NotificationDeliveryRecoveryService.class);
            assertThat(context).hasSingleBean(io.saasforge.notification.adapter.messaging.NotificationDeliveryJobRecovery.class);
            assertThat(context).hasSingleBean(io.saasforge.notification.port.NotificationDeliveryJobStatePort.class);
            assertThat(context).hasSingleBean(EventCatalog.class);
            assertThat(context).hasSingleBean(ActionCatalog.class);
            assertThat(context.getBean(ActionCatalog.class).notificationDefinitions()).isEmpty();
            assertThat(context).hasSingleBean(TemplateVariableSchemaParser.class);
            assertThat(context).hasSingleBean(BizReferenceRecipientLookupCatalog.class);
            assertThat(context).hasSingleBean(MessageRecipientStrategyCatalog.class);
            assertThat(context).hasSingleBean(RecipientStrategyBindingJsonCodec.class);
            assertThat(context).hasSingleBean(RecipientChannelPlanner.class);
            assertThat(context).hasSingleBean(SmsPhoneRegionClassifier.class);
            assertThat(context).hasSingleBean(ContactRegionTemplateRouteStrategyResolver.class);
            assertThat(context).hasSingleBean(MessageTemplateRouteStrategyCatalog.class);
            assertThat(context.getBean(MessageTemplateRouteStrategyCatalog.class).definitions())
                    .extracting(definition -> definition.strategyType())
                    .containsExactly("CONTACT_REGION", "SMS_REGION");
            assertThat(context).hasSingleBean(EmailTemplateConfigurationParser.class);
            assertThat(context).hasSingleBean(EmailChannelPayloadCodec.class);
            assertThat(context).hasSingleBean(MarkdownMessageBodyRenderer.class);
            assertThat(context).hasSingleBean(InboxMessageViewFactory.class);
            assertThat(context).hasSingleBean(EmailTemplateInputResolver.class);
            assertThat(context.getBean(MessageRecipientStrategyCatalog.class).definitions())
                    .extracting(definition -> definition.strategyType())
                    .containsExactly("BIZ_REFERENCE_RECIPIENT", "FIXED_RECIPIENTS", "TRIGGER_FIELD_RECIPIENT");
            assertThat(context).hasSingleBean(MessageRuleValidator.class);
            assertThat(context).hasSingleBean(NotificationRuleCatalog.class);
            assertThat(context).hasSingleBean(NotificationApplicationService.class);
            assertThat(context).hasSingleBean(NotificationRetentionService.class);
            assertThat(context).hasSingleBean(MessageChannelAccountManagementService.class);
            assertThat(context).hasSingleBean(NotificationEventListener.class);
            assertThat(context).hasSingleBean(NotificationActionTriggerListener.class);
            assertThat(context).hasSingleBean(DomainEventListener.class);
            assertThat(context).hasSingleBean(ActionTriggerListener.class);
            assertThat(context).hasSingleBean(NotificationSendJobHandler.class);
            assertThat(context).hasSingleBean(MessageDeliveryDispatchPort.class);
            assertThat(context.getBean(MessageDeliveryDispatchPort.class))
                    .isInstanceOf(AsyncJobMessageDeliveryDispatchPort.class);
        });
    }

    @Test
    void usesCustomCoreServicesWithoutReplacingTheirMessagingAdapters() {
        MessageRuleValidator validator = mock(MessageRuleValidator.class);
        NotificationApplicationService application = mock(NotificationApplicationService.class);
        contextRunner.withBean(MessageRuleValidator.class, () -> validator)
                .withBean(NotificationApplicationService.class, () -> application)
                .run(context -> {
                    assertThat(context).hasNotFailed().hasSingleBean(MessageRuleValidator.class)
                            .hasSingleBean(NotificationApplicationService.class)
                            .hasSingleBean(NotificationSendJobHandler.class);
                    assertThat(context.getBean(MessageRuleValidator.class)).isSameAs(validator);
                    assertThat(context.getBean(NotificationApplicationService.class)).isSameAs(application);
                });
    }

    @Test
    void backsOffForCustomNotificationMessagingAdapters() {
        NotificationApplicationService applicationService = mock(NotificationApplicationService.class);
        NotificationEventListener eventListener = new NotificationEventListener(
                applicationService,
                mock(EventCatalog.class),
                appId -> new AppContext(1L, "app-one", "App One", 0L)
        );
        NotificationActionTriggerListener actionListener = new NotificationActionTriggerListener(
                applicationService,
                mock(ActionCatalog.class),
                appId -> new AppContext(1L, "app-one", "App One", 0L)
        );

        contextRunner
                .withBean(NotificationEventListener.class, () -> eventListener)
                .withBean(NotificationActionTriggerListener.class, () -> actionListener)
                .run(context -> {
                    assertThat(context).hasSingleBean(NotificationEventListener.class);
                    assertThat(context).hasSingleBean(NotificationActionTriggerListener.class);
                    assertThat(context.getBean(NotificationEventListener.class)).isSameAs(eventListener);
                    assertThat(context.getBean(NotificationActionTriggerListener.class)).isSameAs(actionListener);
                    assertThat(context).hasSingleBean(NotificationRuleCatalog.class);
                });
    }

    @Test
    void registersRoutingSmsPortWhenSmsSenderIsPresent() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(NotificationRuntimeAutoConfiguration.class))
                .withBean(SmsSender.class, FakeSmsSender::new)
                .run(context -> {
                    assertThat(context.getBean("smsMessageChannelPort"))
                            .isInstanceOf(RoutingSmsMessageChannelPort.class);
                    assertThat(context.getBeansOfType(MessageChannelPort.class).values())
                            .filteredOn(port -> port.channel() == MessageChannel.SMS)
                            .singleElement()
                            .isInstanceOf(RoutingSmsMessageChannelPort.class);
                });
    }

    @Test
    void keepsLocalSmsFallbackWhenNoSmsSenderIsPresent() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(NotificationRuntimeAutoConfiguration.class))
                .run(context -> assertThat(context.getBean("smsMessageChannelPort"))
                        .isInstanceOf(LocalMessageChannelPort.class));
    }

    @Test
    void keepsLocalDingTalkFallbackWhenNoRealDingTalkPortIsPresent() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(NotificationRuntimeAutoConfiguration.class))
                .run(context -> assertThat(context.getBeansOfType(MessageChannelPort.class).values())
                        .filteredOn(port -> port.channel() == MessageChannel.DINGTALK)
                        .singleElement()
                        .isInstanceOf(LocalMessageChannelPort.class));
    }

    @Test
    void doesNotRegisterLocalDingTalkFallbackWhenDingTalkRobotIsEnabled() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(NotificationRuntimeAutoConfiguration.class))
                .withPropertyValues("saasforge.notification.dingtalk.robot.enabled=true")
                .run(context -> assertThat(context).doesNotHaveBean("localDingTalkMessageChannelPort"));
    }

    @Test
    void registersIamAudienceStrategyWhenAudiencePortExists() {
        contextRunner
                .withBean(NotificationAudienceResolverPort.class, () -> command -> java.util.List.of())
                .run(context -> {
                    assertThat(context).hasSingleBean(IamAudienceRecipientStrategyResolver.class);
                    assertThat(context.getBean(MessageRecipientStrategyCatalog.class).definitions())
                            .extracting(definition -> definition.strategyType())
                            .contains("FIXED_RECIPIENTS", "IAM_AUDIENCE");
                });
    }

    private static final class FakeSmsSender implements SmsSender {

        @Override
        public String providerCode() {
            return "fake-sms";
        }

        @Override
        public boolean supports(SmsSenderContext context) {
            return true;
        }

        @Override
        public SendMessageResult send(SmsSenderContext context) {
            return new SendMessageResult(true, "fake-1", "ACCEPTED", null, null, providerCode());
        }
    }
}
