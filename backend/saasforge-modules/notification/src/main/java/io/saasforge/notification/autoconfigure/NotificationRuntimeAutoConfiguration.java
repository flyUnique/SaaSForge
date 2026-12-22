package io.saasforge.notification.autoconfigure;

import io.saasforge.asynctask.autoconfigure.AsyncTaskRuntimeAutoConfiguration;
import io.saasforge.asynctask.core.AsyncJobService;
import io.saasforge.common.id.MybatisPlusIdGenerator;
import io.saasforge.event.action.ActionCatalog;
import io.saasforge.event.autoconfigure.EventRuntimeAutoConfiguration;
import io.saasforge.event.catalog.EventCatalog;
import io.saasforge.notification.adapter.channel.sms.RoutingSmsMessageChannelPort;
import io.saasforge.notification.adapter.channel.sms.SmsSender;
import io.saasforge.notification.adapter.messaging.AsyncJobMessageDeliveryDispatchPort;
import io.saasforge.notification.adapter.messaging.LocalMessageChannelPort;
import io.saasforge.notification.application.DingTalkGroupQueryService;
import io.saasforge.notification.application.InboxMessageViewFactory;
import io.saasforge.notification.application.MessageChannelAccountManagementService;
import io.saasforge.notification.application.MarkdownMessageBodyRenderer;
import io.saasforge.notification.application.MessageTemplateRenderer;
import io.saasforge.notification.application.MessageRuleValidator;
import io.saasforge.notification.application.NotificationApplicationService;
import io.saasforge.notification.application.NotificationRuleCatalog;
import io.saasforge.notification.application.NotificationRetentionService;
import io.saasforge.notification.application.SimpleMessageTemplateRenderer;
import io.saasforge.notification.application.TemplateVariableSchemaParser;
import io.saasforge.notification.application.markdown.CommonmarkMarkdownMessageBodyRenderer;
import io.saasforge.notification.application.context.NotificationContextEnrichmentJsonCodec;
import io.saasforge.notification.application.context.NotificationContextEnricherCatalog;
import io.saasforge.notification.application.email.EmailChannelPayloadCodec;
import io.saasforge.notification.application.email.EmailChannelSettingsService;
import io.saasforge.notification.application.email.EmailHtmlSanitizer;
import io.saasforge.notification.application.email.EmailTemplateConfigurationParser;
import io.saasforge.notification.application.email.EmailTemplateInputResolver;
import io.saasforge.notification.application.recipient.FixedRecipientsStrategyResolver;
import io.saasforge.notification.application.recipient.MessageRecipientStrategyCatalog;
import io.saasforge.notification.application.recipient.RecipientStrategyConfigValidator;
import io.saasforge.notification.application.recipient.RecipientChannelPlanner;
import io.saasforge.notification.application.recipient.RecipientStrategyBindingJsonCodec;
import io.saasforge.notification.application.recipient.TriggerFieldRecipientStrategyResolver;
import io.saasforge.notification.application.recipient.bizref.BizReferenceRecipientLookupCatalog;
import io.saasforge.notification.application.recipient.bizref.BizReferenceRecipientStrategyResolver;
import io.saasforge.notification.application.recipient.iam.IamAudienceRecipientStrategyResolver;
import io.saasforge.notification.application.templateroute.MessageTemplateRouteStrategyCatalog;
import io.saasforge.notification.application.templateroute.region.ContactRegionTemplateRouteStrategyResolver;
import io.saasforge.notification.application.templateroute.sms.DefaultSmsPhoneRegionClassifier;
import io.saasforge.notification.application.templateroute.sms.SmsPhoneRegionClassifier;
import io.saasforge.notification.application.templateroute.sms.SmsRegionTemplateRouteStrategyResolver;
import io.saasforge.notification.domain.MessageChannel;
import io.saasforge.notification.port.BizReferenceRecipientLookupPort;
import io.saasforge.notification.port.ContactRegionResolverPort;
import io.saasforge.notification.port.EmailAttachmentFilePort;
import io.saasforge.notification.port.DingTalkRobotCredentialPort;
import io.saasforge.notification.port.MessageChannelPort;
import io.saasforge.notification.port.MessageDeliveryDispatchPort;
import io.saasforge.notification.port.MessageRecipientStrategyResolverPort;
import io.saasforge.notification.port.MessageTemplateRouteStrategyResolverPort;
import io.saasforge.notification.port.NotificationContextEnricherPort;
import io.saasforge.notification.port.NotificationAudienceResolverPort;
import io.saasforge.notification.port.NotificationRepository;
import io.saasforge.notification.adapter.messaging.NotificationDeliveryProperties;
import io.saasforge.asynctask.port.AsyncJobTrigger;
import io.saasforge.notification.port.SmsRecipientResolverPort;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;

import java.time.Clock;
import java.time.Duration;
import java.util.List;

@AutoConfiguration(after = {
        NotificationPersistenceAutoConfiguration.class,
        AsyncTaskRuntimeAutoConfiguration.class,
        EventRuntimeAutoConfiguration.class
})
@ConditionalOnClass(NotificationApplicationService.class)
@EnableConfigurationProperties(NotificationDeliveryProperties.class)
public class NotificationRuntimeAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    @ConditionalOnBean({NotificationRepository.class, EventCatalog.class, ActionCatalog.class})
    io.saasforge.notification.application.MessageEventRuleManagementService messageEventRuleManagementService(
            NotificationApplicationService notifications,
            io.saasforge.notification.application.MessageEventRulePublicationCoordinator publications) {
        return new io.saasforge.notification.application.MessageEventRuleManagementService(notifications, publications);
    }

    @Bean
    @ConditionalOnBean(NotificationRepository.class)
    @ConditionalOnMissingBean(NotificationRetentionService.class)
    public NotificationRetentionService notificationRetentionService(NotificationRepository repository) {
        return new NotificationRetentionService(repository);
    }

    @Bean
    @ConditionalOnMissingBean(TemplateVariableSchemaParser.class)
    public TemplateVariableSchemaParser templateVariableSchemaParser() {
        return new TemplateVariableSchemaParser();
    }

    @Bean
    @ConditionalOnMissingBean(FixedRecipientsStrategyResolver.class)
    public MessageRecipientStrategyResolverPort fixedRecipientsStrategyResolver() {
        return new FixedRecipientsStrategyResolver();
    }

    @Bean
    @ConditionalOnMissingBean(TriggerFieldRecipientStrategyResolver.class)
    public MessageRecipientStrategyResolverPort triggerFieldRecipientStrategyResolver() {
        return new TriggerFieldRecipientStrategyResolver();
    }

    @Bean
    @ConditionalOnMissingBean(BizReferenceRecipientLookupCatalog.class)
    public BizReferenceRecipientLookupCatalog bizReferenceRecipientLookupCatalog(
            List<BizReferenceRecipientLookupPort> lookups
    ) {
        return new BizReferenceRecipientLookupCatalog(lookups);
    }

    @Bean
    @ConditionalOnMissingBean(BizReferenceRecipientStrategyResolver.class)
    public MessageRecipientStrategyResolverPort bizReferenceRecipientStrategyResolver(
            BizReferenceRecipientLookupCatalog lookupCatalog
    ) {
        return new BizReferenceRecipientStrategyResolver(lookupCatalog);
    }

    @Bean
    @ConditionalOnBean(NotificationAudienceResolverPort.class)
    @ConditionalOnMissingBean(IamAudienceRecipientStrategyResolver.class)
    public IamAudienceRecipientStrategyResolver iamAudienceRecipientStrategyResolver(
            NotificationAudienceResolverPort audienceResolverPort
    ) {
        return new IamAudienceRecipientStrategyResolver(audienceResolverPort);
    }

    @Bean
    @ConditionalOnMissingBean(MessageRecipientStrategyCatalog.class)
    public MessageRecipientStrategyCatalog messageRecipientStrategyCatalog(
            List<MessageRecipientStrategyResolverPort> resolvers
    ) {
        return new MessageRecipientStrategyCatalog(resolvers);
    }

    @Bean
    @ConditionalOnMissingBean(RecipientStrategyConfigValidator.class)
    public RecipientStrategyConfigValidator recipientStrategyConfigValidator() {
        return new RecipientStrategyConfigValidator();
    }

    @Bean
    @ConditionalOnMissingBean(RecipientStrategyBindingJsonCodec.class)
    public RecipientStrategyBindingJsonCodec recipientStrategyBindingJsonCodec() {
        return new RecipientStrategyBindingJsonCodec();
    }

    @Bean
    @ConditionalOnMissingBean(NotificationContextEnrichmentJsonCodec.class)
    public NotificationContextEnrichmentJsonCodec notificationContextEnrichmentJsonCodec() {
        return new NotificationContextEnrichmentJsonCodec();
    }

    @Bean
    @ConditionalOnMissingBean(NotificationContextEnricherCatalog.class)
    public NotificationContextEnricherCatalog notificationContextEnricherCatalog(
            List<NotificationContextEnricherPort> enrichers
    ) {
        return new NotificationContextEnricherCatalog(enrichers);
    }

    @Bean
    @ConditionalOnMissingBean(RecipientChannelPlanner.class)
    public RecipientChannelPlanner recipientChannelPlanner() {
        return new RecipientChannelPlanner();
    }

    @Bean
    @ConditionalOnMissingBean(SmsPhoneRegionClassifier.class)
    public SmsPhoneRegionClassifier smsPhoneRegionClassifier() {
        return new DefaultSmsPhoneRegionClassifier();
    }

    @Bean
    @ConditionalOnMissingBean(SmsRegionTemplateRouteStrategyResolver.class)
    public SmsRegionTemplateRouteStrategyResolver smsRegionTemplateRouteStrategyResolver(
            List<SmsRecipientResolverPort> recipientResolvers,
            SmsPhoneRegionClassifier classifier
    ) {
        return new SmsRegionTemplateRouteStrategyResolver(recipientResolvers, classifier);
    }

    @Bean
    @ConditionalOnMissingBean(ContactRegionTemplateRouteStrategyResolver.class)
    public ContactRegionTemplateRouteStrategyResolver contactRegionTemplateRouteStrategyResolver(
            List<ContactRegionResolverPort> regionResolvers,
            List<SmsRecipientResolverPort> smsRecipientResolvers,
            SmsPhoneRegionClassifier classifier
    ) {
        return new ContactRegionTemplateRouteStrategyResolver(regionResolvers, smsRecipientResolvers, classifier);
    }

    @Bean
    @ConditionalOnMissingBean(MessageTemplateRouteStrategyCatalog.class)
    public MessageTemplateRouteStrategyCatalog messageTemplateRouteStrategyCatalog(
            List<MessageTemplateRouteStrategyResolverPort> resolvers
    ) {
        return new MessageTemplateRouteStrategyCatalog(resolvers);
    }

    @Bean
    @ConditionalOnBean({EventCatalog.class, ActionCatalog.class, NotificationRepository.class})
    @ConditionalOnMissingBean(MessageRuleValidator.class)
    public MessageRuleValidator messageRuleValidator(
            EventCatalog eventCatalog,
            ActionCatalog actionCatalog,
            NotificationRepository repository,
            TemplateVariableSchemaParser parser,
            MessageRecipientStrategyCatalog catalog,
            RecipientStrategyConfigValidator recipientStrategyConfigValidator,
            NotificationContextEnricherCatalog contextEnricherCatalog,
            MessageTemplateRouteStrategyCatalog templateRouteStrategyCatalog,
            ObjectProvider<io.saasforge.notification.port.NotificationDeliveryTargetCatalog> targets
    ) {
        return new MessageRuleValidator(
                eventCatalog,
                actionCatalog,
                repository,
                parser,
                catalog,
                recipientStrategyConfigValidator,
                contextEnricherCatalog,
                templateRouteStrategyCatalog, targets.getIfAvailable(io.saasforge.notification.port.NotificationDeliveryTargetCatalog::unavailable)
        );
    }

    @Bean
    @ConditionalOnMissingBean(MessageTemplateRenderer.class)
    public MessageTemplateRenderer messageTemplateRenderer() {
        return new SimpleMessageTemplateRenderer();
    }

    @Bean
    @ConditionalOnMissingBean(EmailHtmlSanitizer.class)
    public EmailHtmlSanitizer emailHtmlSanitizer() {
        return new EmailHtmlSanitizer();
    }

    @Bean
    @ConditionalOnMissingBean(MarkdownMessageBodyRenderer.class)
    public MarkdownMessageBodyRenderer markdownMessageBodyRenderer(EmailHtmlSanitizer htmlSanitizer) {
        return new CommonmarkMarkdownMessageBodyRenderer(htmlSanitizer);
    }

    @Bean
    @ConditionalOnMissingBean(InboxMessageViewFactory.class)
    public InboxMessageViewFactory inboxMessageViewFactory(MarkdownMessageBodyRenderer markdownRenderer) {
        return new InboxMessageViewFactory(markdownRenderer);
    }

    @Bean
    @ConditionalOnMissingBean(EmailTemplateConfigurationParser.class)
    public EmailTemplateConfigurationParser emailTemplateConfigurationParser(
            TemplateVariableSchemaParser templateVariableSchemaParser
    ) {
        return new EmailTemplateConfigurationParser(templateVariableSchemaParser);
    }

    @Bean
    @ConditionalOnMissingBean(io.saasforge.notification.application.MessageTemplateDefinitionValidator.class)
    public io.saasforge.notification.application.MessageTemplateDefinitionValidator messageTemplateDefinitionValidator(
            TemplateVariableSchemaParser variables, EmailTemplateConfigurationParser email) {
        return new io.saasforge.notification.application.MessageTemplateDefinitionValidator(variables, email);
    }

    @Bean
    @ConditionalOnMissingBean(EmailChannelPayloadCodec.class)
    public EmailChannelPayloadCodec emailChannelPayloadCodec() {
        return new EmailChannelPayloadCodec();
    }

    @Bean
    @ConditionalOnMissingBean(Clock.class)
    public Clock notificationClock() {
        return Clock.systemUTC();
    }

    @Bean
    @ConditionalOnBean(NotificationRepository.class)
    @ConditionalOnMissingBean(EmailChannelSettingsService.class)
    public EmailChannelSettingsService emailChannelSettingsService(
            NotificationRepository repository,
            EmailHtmlSanitizer htmlSanitizer,
            Clock clock
    ) {
        return new EmailChannelSettingsService(repository, htmlSanitizer, MybatisPlusIdGenerator::nextId, clock);
    }

    @Bean
    @ConditionalOnBean(NotificationRepository.class)
    @ConditionalOnMissingBean(DingTalkGroupQueryService.class)
    public DingTalkGroupQueryService dingTalkGroupQueryService(NotificationRepository repository) {
        return new DingTalkGroupQueryService(repository);
    }

    @Bean
    @ConditionalOnBean(NotificationRepository.class)
    @ConditionalOnMissingBean(MessageChannelAccountManagementService.class)
    public MessageChannelAccountManagementService messageChannelAccountManagementService(
            NotificationRepository repository,
            Clock clock,
            ObjectProvider<DingTalkRobotCredentialPort> dingTalk,
            ObjectProvider<io.saasforge.notification.port.NotificationHttpAccountPolicy> httpPolicy
    ) {
        return new MessageChannelAccountManagementService(
                repository,
                MybatisPlusIdGenerator::nextId,
                clock,
                dingTalk.getIfAvailable(),
                httpPolicy.getIfAvailable(io.saasforge.notification.port.NotificationHttpAccountPolicy::unavailable)
        );
    }

    @Bean
    @ConditionalOnBean(NotificationRepository.class)
    @ConditionalOnMissingBean(EmailTemplateInputResolver.class)
    public EmailTemplateInputResolver emailTemplateInputResolver(
            NotificationRepository repository,
            MessageTemplateRenderer renderer,
            EmailTemplateConfigurationParser parser,
            ObjectProvider<EmailAttachmentFilePort> filePort,
            EmailHtmlSanitizer htmlSanitizer,
            MarkdownMessageBodyRenderer markdownRenderer,
            EmailChannelPayloadCodec codec
    ) {
        return new EmailTemplateInputResolver(
                repository,
                renderer,
                parser,
                filePort.getIfAvailable(EmailAttachmentFilePort::unavailable),
                htmlSanitizer,
                markdownRenderer,
                codec
        );
    }

    @Bean
    @ConditionalOnBean(NotificationRepository.class)
    @ConditionalOnMissingBean(NotificationRuleCatalog.class)
    public NotificationRuleCatalog notificationRuleCatalog(NotificationRepository repository) {
        return new NotificationRuleCatalog(repository);
    }

    @Bean("localInboxMessageChannelPort")
    @Order(Ordered.LOWEST_PRECEDENCE)
    @ConditionalOnMissingBean(name = "localInboxMessageChannelPort")
    public MessageChannelPort localInboxMessageChannelPort() {
        return new LocalMessageChannelPort(MessageChannel.INBOX);
    }

    @Bean("smsMessageChannelPort")
    @ConditionalOnBean(SmsSender.class)
    @ConditionalOnMissingBean(name = "smsMessageChannelPort")
    public MessageChannelPort routingSmsMessageChannelPort(
            List<SmsRecipientResolverPort> recipientResolvers,
            List<SmsSender> smsSenders
    ) {
        return new RoutingSmsMessageChannelPort("sms-router", recipientResolvers, smsSenders, new LocalMessageChannelPort(MessageChannel.SMS));
    }

    @Bean("smsMessageChannelPort")
    @Order(Ordered.LOWEST_PRECEDENCE)
    @ConditionalOnMissingBean(name = "smsMessageChannelPort")
    public MessageChannelPort smsMessageChannelPort() {
        return new LocalMessageChannelPort(MessageChannel.SMS);
    }

    @Bean("localDingTalkMessageChannelPort")
    @Order(Ordered.LOWEST_PRECEDENCE)
    @ConditionalOnProperty(
            prefix = "saasforge.notification.dingtalk.robot",
            name = "enabled",
            havingValue = "false",
            matchIfMissing = true
    )
    @ConditionalOnMissingBean(name = {"dingtalkRobotMessageChannelPort", "localDingTalkMessageChannelPort"})
    public MessageChannelPort localDingTalkMessageChannelPort() {
        return new LocalMessageChannelPort(MessageChannel.DINGTALK);
    }

    @Bean
    @ConditionalOnBean(AsyncJobService.class)
    @ConditionalOnMissingBean(MessageDeliveryDispatchPort.class)
    public MessageDeliveryDispatchPort asyncJobMessageDeliveryDispatchPort(AsyncJobService asyncJobService,
            NotificationDeliveryProperties properties, @Qualifier("asyncJobTrigger") AsyncJobTrigger trigger,
            ObjectProvider<io.saasforge.notification.port.NotificationDeliveryRouting> routing,
            ObjectProvider<io.saasforge.notification.application.http.NotificationHttpSubmissionService> httpSubmissions,
            ObjectProvider<io.saasforge.notification.application.http.NotificationHttpExecutionService> httpExecutions) {
        return new AsyncJobMessageDeliveryDispatchPort(asyncJobService, properties,
                routing.getIfAvailable(io.saasforge.notification.port.NotificationDeliveryRouting::threadOnly), trigger,
                httpSubmissions.getIfAvailable(), httpExecutions.getIfAvailable());
    }

    @Bean
    @ConditionalOnBean({NotificationRepository.class, EventCatalog.class, ActionCatalog.class})
    @ConditionalOnMissingBean(NotificationApplicationService.class)
    public NotificationApplicationService notificationApplicationService(
            NotificationRepository repository,
            NotificationRuleCatalog ruleCatalog,
            MessageRuleValidator ruleValidator,
            MessageTemplateRenderer renderer,
            List<MessageChannelPort> channelPorts,
            MessageDeliveryDispatchPort dispatchPort,
            MessageRecipientStrategyCatalog recipientStrategyCatalog,
            RecipientStrategyBindingJsonCodec recipientStrategyCodec,
            NotificationContextEnrichmentJsonCodec contextEnrichmentCodec,
            NotificationContextEnricherCatalog contextEnricherCatalog,
            RecipientChannelPlanner recipientChannelPlanner,
            EmailTemplateInputResolver emailTemplateInputResolver,
            MessageTemplateRouteStrategyCatalog templateRouteStrategyCatalog,
            Clock clock,
            io.saasforge.notification.application.MessageEventRulePublicationCoordinator rulePublications,
            ObjectProvider<io.saasforge.notification.application.NotificationSecretCodec> secretCodec,
            ObjectProvider<org.springframework.transaction.PlatformTransactionManager> transactionManagers,
            ObjectProvider<io.saasforge.notification.port.NotificationSmsEffectPort> nativeSmsEffects
    ) {
        var manager = transactionManagers.getIfUnique();
        var testTransactions = manager == null ? org.springframework.transaction.support.TransactionOperations.withoutTransaction()
                : new org.springframework.transaction.support.TransactionTemplate(manager);
        return new NotificationApplicationService(
                repository,
                ruleCatalog,
                ruleValidator,
                renderer,
                emailTemplateInputResolver,
                channelPorts,
                dispatchPort,
                recipientStrategyCatalog,
                recipientStrategyCodec,
                contextEnrichmentCodec,
                contextEnricherCatalog,
                recipientChannelPlanner,
                templateRouteStrategyCatalog,
                MybatisPlusIdGenerator::nextId,
                clock,
                rulePublications,
                secretCodec.getIfAvailable(io.saasforge.notification.application.NotificationSecretCodec::unavailable),
                testTransactions,
                nativeSmsEffects.getIfAvailable(io.saasforge.notification.port.NotificationSmsEffectPort::unavailable)
        );
    }

}
