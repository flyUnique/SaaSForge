package io.saasforge.notification.application;

import io.saasforge.metadata.MetadataScope;

import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.common.text.PinyinCodeGenerator;
import io.saasforge.error.ErrorType;
import io.saasforge.notification.domain.InboxMessage;
import io.saasforge.notification.domain.MessageChannel;
import io.saasforge.notification.domain.MessageChannelAccount;
import io.saasforge.notification.domain.MessageContentFormat;
import io.saasforge.notification.domain.MessageContentFormatPolicy;
import io.saasforge.notification.domain.MessageDelivery;
import io.saasforge.notification.domain.MessageDeliveryStatus;
import io.saasforge.notification.domain.MessageEventRule;
import io.saasforge.notification.domain.MessageEventRuleStatus;
import io.saasforge.notification.domain.MessageRequest;
import io.saasforge.notification.domain.MessageRequestSource;
import io.saasforge.notification.domain.MessageTemplate;
import io.saasforge.notification.domain.MessageTemplateStatus;
import io.saasforge.notification.domain.MessageTriggerKey;
import io.saasforge.notification.domain.RecipientType;
import io.saasforge.notification.domain.SuppressionReason;
import io.saasforge.notification.application.context.NotificationContextEnrichmentBinding;
import io.saasforge.notification.application.context.NotificationContextEnrichmentJsonCodec;
import io.saasforge.notification.application.context.NotificationContextEnricherCatalog;
import io.saasforge.notification.application.email.EmailChannelPayloadCodec;
import io.saasforge.notification.application.email.EmailChannelPayloadSnapshot;
import io.saasforge.notification.application.email.EmailContentType;
import io.saasforge.notification.application.email.EmailHtmlSanitizer;
import io.saasforge.notification.application.email.EmailTemplateConfigurationParser;
import io.saasforge.notification.application.email.EmailTemplateInputResolver;
import io.saasforge.notification.application.email.ResolvedEmailTemplateInputs;
import io.saasforge.notification.application.recipient.MessageRecipientStrategyCatalog;
import io.saasforge.notification.application.recipient.PlannedRecipientDelivery;
import io.saasforge.notification.application.recipient.RecipientChannelPlanner;
import io.saasforge.notification.application.recipient.RecipientResolutionSnapshot;
import io.saasforge.notification.application.recipient.RecipientStrategyBinding;
import io.saasforge.notification.application.recipient.RecipientStrategyBindingJsonCodec;
import io.saasforge.notification.application.recipient.RecipientStrategyResolution;
import io.saasforge.notification.application.recipient.RecipientStrategyResolutionStatus;
import io.saasforge.notification.application.recipient.ResolvedMessageRecipient;
import io.saasforge.notification.application.recipient.ResolveMessageRecipientsCommand;
import io.saasforge.notification.application.templateroute.MessageTemplateRouteResolution;
import io.saasforge.notification.application.templateroute.MessageTemplateRouteResolutionStatus;
import io.saasforge.notification.application.templateroute.MessageTemplateRouteStrategyCatalog;
import io.saasforge.notification.application.templateroute.ResolveMessageTemplateRouteCommand;
import io.saasforge.notification.port.EmailAttachmentFilePort;
import io.saasforge.notification.port.EmailSendAttachment;
import io.saasforge.notification.port.EmailSendInlineImage;
import io.saasforge.notification.port.EmailSendOptions;
import io.saasforge.notification.port.MessageDeliveryDispatchPort;
import io.saasforge.notification.port.MessageChannelPort;
import io.saasforge.notification.port.NotificationRepository;
import io.saasforge.notification.port.SendFailureDisposition;
import io.saasforge.notification.port.SendMessageCommand;
import io.saasforge.notification.port.NotificationProviderExecution;
import io.saasforge.notification.port.NotificationSmsEffectPort;
import io.saasforge.notification.port.SendMessageResult;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionOperations;

import java.math.BigDecimal;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collectors;

public class NotificationApplicationService {

    private static final Logger log = LoggerFactory.getLogger(NotificationApplicationService.class);
    private static final ObjectMapper JSON = new tools.jackson.databind.json.JsonMapper();
    private static final TypeReference<Map<String, Object>> JSON_OBJECT = new TypeReference<>() {
    };
    private static final String SMS_TEMPLATE_PARAMETERS_INVALID = "SMS_TEMPLATE_PARAMETERS_INVALID";
    private static final String SMS_TEMPLATE_PARAMETERS_INVALID_MESSAGE = "SMS template parameters are invalid";
    private static final String DEFAULT_LANGUAGE_TAG = "zh-HK";
    private static final int DEFAULT_TEMPLATE_VERSION = 1;
    private static final String DEBUG_TRIGGER_ID = "debug-test";

    private final NotificationRepository repository;
    private final NotificationRuleCatalog ruleCatalog;
    private final MessageRuleValidator ruleValidator;
    private final MessageTemplateRenderer renderer;
    private final EmailTemplateInputResolver emailTemplateInputResolver;
    private final TemplateVariableSchemaParser templateSchemaParser = new TemplateVariableSchemaParser();
    private final MessageTemplateDefinitionValidator templateDefinitionValidator = new MessageTemplateDefinitionValidator(templateSchemaParser,
            new io.saasforge.notification.application.email.EmailTemplateConfigurationParser(templateSchemaParser));
    private final Map<MessageChannel, MessageChannelPort> channelPorts;
    private final MessageDeliveryDispatchPort dispatchPort;
    private final MessageRecipientStrategyCatalog recipientStrategyCatalog;
    private final RecipientStrategyBindingJsonCodec recipientStrategyCodec;
    private final TemplateBindingJsonCodec templateBindingCodec = new TemplateBindingJsonCodec();
    private final NotificationContextEnrichmentJsonCodec contextEnrichmentCodec;
    private final NotificationContextEnricherCatalog contextEnricherCatalog;
    private final RecipientChannelPlanner recipientChannelPlanner;
    private final MessageTemplateRouteStrategyCatalog templateRouteStrategyCatalog;
    private final NotificationTestSendExecutor testSendExecutor;
    private final NotificationSmsEffectPort nativeSmsEffects;
    private final TransactionOperations testTransactions;
    private final NotificationSecretCodec secretCodec;
    private final Supplier<Long> idSupplier;
    private final Clock clock;
    private final MessageEventRulePublicationCoordinator rulePublications;

    public NotificationApplicationService(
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
            Supplier<Long> idSupplier,
            Clock clock,
            MessageEventRulePublicationCoordinator rulePublications
    ) {
        this(
                repository,
                ruleCatalog,
                ruleValidator,
                renderer,
                defaultEmailTemplateInputResolver(repository, renderer),
                channelPorts,
                dispatchPort,
                recipientStrategyCatalog,
                recipientStrategyCodec,
                contextEnrichmentCodec,
                contextEnricherCatalog,
                recipientChannelPlanner,
                new MessageTemplateRouteStrategyCatalog(List.of()),
                idSupplier,
                clock,
                rulePublications
        );
    }

    public NotificationApplicationService(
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
            MessageTemplateRouteStrategyCatalog templateRouteStrategyCatalog,
            Supplier<Long> idSupplier,
            Clock clock,
            MessageEventRulePublicationCoordinator rulePublications
    ) {
        this(
                repository,
                ruleCatalog,
                ruleValidator,
                renderer,
                defaultEmailTemplateInputResolver(repository, renderer),
                channelPorts,
                dispatchPort,
                recipientStrategyCatalog,
                recipientStrategyCodec,
                contextEnrichmentCodec,
                contextEnricherCatalog,
                recipientChannelPlanner,
                templateRouteStrategyCatalog,
                idSupplier,
                clock,
                rulePublications
        );
    }

    public NotificationApplicationService(
            NotificationRepository repository,
            NotificationRuleCatalog ruleCatalog,
            MessageRuleValidator ruleValidator,
            MessageTemplateRenderer renderer,
            EmailTemplateInputResolver emailTemplateInputResolver,
            List<MessageChannelPort> channelPorts,
            MessageDeliveryDispatchPort dispatchPort,
            MessageRecipientStrategyCatalog recipientStrategyCatalog,
            RecipientStrategyBindingJsonCodec recipientStrategyCodec,
            NotificationContextEnrichmentJsonCodec contextEnrichmentCodec,
            NotificationContextEnricherCatalog contextEnricherCatalog,
            RecipientChannelPlanner recipientChannelPlanner,
            MessageTemplateRouteStrategyCatalog templateRouteStrategyCatalog,
            Supplier<Long> idSupplier,
            Clock clock,
            MessageEventRulePublicationCoordinator rulePublications
    ) {
        this(repository, ruleCatalog, ruleValidator, renderer, emailTemplateInputResolver, channelPorts, dispatchPort,
                recipientStrategyCatalog, recipientStrategyCodec, contextEnrichmentCodec, contextEnricherCatalog,
                recipientChannelPlanner, templateRouteStrategyCatalog, idSupplier, clock, rulePublications,
                NotificationSecretCodec.unavailable());
    }

    public NotificationApplicationService(
            NotificationRepository repository,
            NotificationRuleCatalog ruleCatalog,
            MessageRuleValidator ruleValidator,
            MessageTemplateRenderer renderer,
            EmailTemplateInputResolver emailTemplateInputResolver,
            List<MessageChannelPort> channelPorts,
            MessageDeliveryDispatchPort dispatchPort,
            MessageRecipientStrategyCatalog recipientStrategyCatalog,
            RecipientStrategyBindingJsonCodec recipientStrategyCodec,
            NotificationContextEnrichmentJsonCodec contextEnrichmentCodec,
            NotificationContextEnricherCatalog contextEnricherCatalog,
            RecipientChannelPlanner recipientChannelPlanner,
            MessageTemplateRouteStrategyCatalog templateRouteStrategyCatalog,
            Supplier<Long> idSupplier,
            Clock clock,
            MessageEventRulePublicationCoordinator rulePublications,
            NotificationSecretCodec secretCodec
    ) {
        this(repository, ruleCatalog, ruleValidator, renderer, emailTemplateInputResolver, channelPorts, dispatchPort,
                recipientStrategyCatalog, recipientStrategyCodec, contextEnrichmentCodec, contextEnricherCatalog,
                recipientChannelPlanner, templateRouteStrategyCatalog, idSupplier, clock, rulePublications, secretCodec,
                TransactionOperations.withoutTransaction());
    }

    public NotificationApplicationService(
            NotificationRepository repository, NotificationRuleCatalog ruleCatalog, MessageRuleValidator ruleValidator,
            MessageTemplateRenderer renderer, EmailTemplateInputResolver emailTemplateInputResolver,
            List<MessageChannelPort> channelPorts, MessageDeliveryDispatchPort dispatchPort,
            MessageRecipientStrategyCatalog recipientStrategyCatalog, RecipientStrategyBindingJsonCodec recipientStrategyCodec,
            NotificationContextEnrichmentJsonCodec contextEnrichmentCodec, NotificationContextEnricherCatalog contextEnricherCatalog,
            RecipientChannelPlanner recipientChannelPlanner, MessageTemplateRouteStrategyCatalog templateRouteStrategyCatalog,
            Supplier<Long> idSupplier, Clock clock, MessageEventRulePublicationCoordinator rulePublications,
            NotificationSecretCodec secretCodec, TransactionOperations testTransactions
    ) {
        this(repository, ruleCatalog, ruleValidator, renderer, emailTemplateInputResolver, channelPorts, dispatchPort,
                recipientStrategyCatalog, recipientStrategyCodec, contextEnrichmentCodec, contextEnricherCatalog,
                recipientChannelPlanner, templateRouteStrategyCatalog, idSupplier, clock, rulePublications, secretCodec,
                testTransactions, NotificationSmsEffectPort.unavailable());
    }

    public NotificationApplicationService(
            NotificationRepository repository, NotificationRuleCatalog ruleCatalog, MessageRuleValidator ruleValidator,
            MessageTemplateRenderer renderer, EmailTemplateInputResolver emailTemplateInputResolver,
            List<MessageChannelPort> channelPorts, MessageDeliveryDispatchPort dispatchPort,
            MessageRecipientStrategyCatalog recipientStrategyCatalog, RecipientStrategyBindingJsonCodec recipientStrategyCodec,
            NotificationContextEnrichmentJsonCodec contextEnrichmentCodec,
            NotificationContextEnricherCatalog contextEnricherCatalog, RecipientChannelPlanner recipientChannelPlanner,
            MessageTemplateRouteStrategyCatalog templateRouteStrategyCatalog, Supplier<Long> idSupplier,
            Clock clock, MessageEventRulePublicationCoordinator rulePublications, NotificationSecretCodec secretCodec,
            TransactionOperations testTransactions, NotificationSmsEffectPort nativeSmsEffects
    ) {
        this.nativeSmsEffects = Objects.requireNonNull(nativeSmsEffects);
        this.testTransactions = Objects.requireNonNull(testTransactions);
        this.secretCodec = Objects.requireNonNull(secretCodec, "secretCodec must not be null");
        this.repository = Objects.requireNonNull(repository, "repository must not be null");
        this.testSendExecutor = new NotificationTestSendExecutor(repository);
        this.ruleCatalog = Objects.requireNonNull(ruleCatalog, "ruleCatalog must not be null");
        this.ruleValidator = Objects.requireNonNull(ruleValidator, "ruleValidator must not be null");
        this.renderer = Objects.requireNonNull(renderer, "renderer must not be null");
        this.emailTemplateInputResolver = Objects.requireNonNull(
                emailTemplateInputResolver,
                "emailTemplateInputResolver must not be null"
        );
        this.channelPorts = Objects.requireNonNull(channelPorts, "channelPorts must not be null")
                .stream()
                .collect(Collectors.toUnmodifiableMap(MessageChannelPort::channel, port -> port, (left, right) -> left));
        this.dispatchPort = Objects.requireNonNull(dispatchPort, "dispatchPort must not be null");
        this.recipientStrategyCatalog = Objects.requireNonNull(
                recipientStrategyCatalog,
                "recipientStrategyCatalog must not be null"
        );
        this.recipientStrategyCodec = Objects.requireNonNull(recipientStrategyCodec, "recipientStrategyCodec must not be null");
        this.contextEnrichmentCodec = Objects.requireNonNull(
                contextEnrichmentCodec,
                "contextEnrichmentCodec must not be null"
        );
        this.contextEnricherCatalog = Objects.requireNonNull(
                contextEnricherCatalog,
                "contextEnricherCatalog must not be null"
        );
        this.recipientChannelPlanner = Objects.requireNonNull(
                recipientChannelPlanner,
                "recipientChannelPlanner must not be null"
        );
        this.templateRouteStrategyCatalog = Objects.requireNonNull(
                templateRouteStrategyCatalog,
                "templateRouteStrategyCatalog must not be null"
        );
        this.idSupplier = Objects.requireNonNull(idSupplier, "idSupplier must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
        this.rulePublications = Objects.requireNonNull(rulePublications, "rulePublications must not be null");
    }

    public NotificationApplicationService(
            NotificationRepository repository,
            NotificationRuleCatalog ruleCatalog,
            MessageRuleValidator ruleValidator,
            MessageTemplateRenderer renderer,
            EmailTemplateInputResolver emailTemplateInputResolver,
            List<MessageChannelPort> channelPorts,
            MessageDeliveryDispatchPort dispatchPort,
            MessageRecipientStrategyCatalog recipientStrategyCatalog,
            RecipientStrategyBindingJsonCodec recipientStrategyCodec,
            NotificationContextEnrichmentJsonCodec contextEnrichmentCodec,
            NotificationContextEnricherCatalog contextEnricherCatalog,
            RecipientChannelPlanner recipientChannelPlanner,
            Supplier<Long> idSupplier,
            Clock clock,
            MessageEventRulePublicationCoordinator rulePublications
    ) {
        this(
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
                new MessageTemplateRouteStrategyCatalog(List.of()),
                idSupplier,
                clock,
                rulePublications
        );
    }

    public NotificationApplicationService(
            NotificationRepository repository,
            NotificationRuleCatalog ruleCatalog,
            MessageRuleValidator ruleValidator,
            MessageTemplateRenderer renderer,
            List<MessageChannelPort> channelPorts,
            MessageDeliveryDispatchPort dispatchPort,
            MessageRecipientStrategyCatalog recipientStrategyCatalog,
            RecipientStrategyBindingJsonCodec recipientStrategyCodec,
            RecipientChannelPlanner recipientChannelPlanner,
            Supplier<Long> idSupplier,
            Clock clock,
            MessageEventRulePublicationCoordinator rulePublications
    ) {
        this(
                repository,
                ruleCatalog,
                ruleValidator,
                renderer,
                defaultEmailTemplateInputResolver(repository, renderer),
                channelPorts,
                dispatchPort,
                recipientStrategyCatalog,
                recipientStrategyCodec,
                new NotificationContextEnrichmentJsonCodec(),
                new NotificationContextEnricherCatalog(List.of()),
                recipientChannelPlanner,
                new MessageTemplateRouteStrategyCatalog(List.of()),
                idSupplier,
                clock,
                rulePublications
        );
    }

    public NotificationApplicationService(
            NotificationRepository repository,
            NotificationRuleCatalog ruleCatalog,
            MessageRuleValidator ruleValidator,
            MessageTemplateRenderer renderer,
            EmailTemplateInputResolver emailTemplateInputResolver,
            List<MessageChannelPort> channelPorts,
            MessageDeliveryDispatchPort dispatchPort,
            MessageRecipientStrategyCatalog recipientStrategyCatalog,
            RecipientStrategyBindingJsonCodec recipientStrategyCodec,
            RecipientChannelPlanner recipientChannelPlanner,
            Supplier<Long> idSupplier,
            Clock clock,
            MessageEventRulePublicationCoordinator rulePublications
    ) {
        this(
                repository,
                ruleCatalog,
                ruleValidator,
                renderer,
                emailTemplateInputResolver,
                channelPorts,
                dispatchPort,
                recipientStrategyCatalog,
                recipientStrategyCodec,
                new NotificationContextEnrichmentJsonCodec(),
                new NotificationContextEnricherCatalog(List.of()),
                recipientChannelPlanner,
                new MessageTemplateRouteStrategyCatalog(List.of()),
                idSupplier,
                clock,
                rulePublications
        );
    }

    private static EmailTemplateInputResolver defaultEmailTemplateInputResolver(
            NotificationRepository repository,
            MessageTemplateRenderer renderer
    ) {
        return new EmailTemplateInputResolver(
                repository,
                renderer,
                new EmailTemplateConfigurationParser(),
                EmailAttachmentFilePort.unavailable(),
                new EmailHtmlSanitizer(),
                new EmailChannelPayloadCodec()
        );
    }

    public MessageTemplate createTemplate(CreateMessageTemplateCommand command) {
        SecurityContext context = requireContext(command.context());
        requireTemplatePermission(context, "notification:message:manage");
        Instant now = clock.instant();
        String templateCode = defaultText(command.templateCode(), generateTemplateCode(command.templateName()));
        String languageTag = defaultText(command.languageTag(), DEFAULT_LANGUAGE_TAG);
        Integer version = command.version() == null ? DEFAULT_TEMPLATE_VERSION : command.version();
        validateContentFormat(command.channels(), command.contentFormat());
        MessageTemplate template = MessageTemplate.draft(
                idSupplier.get(),
                context.appId(),
                io.saasforge.notification.application.NotificationMetadataOwners.owner(command.ownerScope(), context).tenantId(),
                templateCode,
                command.templateName(),
                command.channels(),
                command.messageType(),
                command.contentFormat(),
                languageTag,
                version,
                command.subjectTemplate(),
                command.bodyTemplate(),
                command.providerTemplateId(),
                command.variablesSchema(),
                MessageTemplateConfigNormalizer.normalize(command.configPayload()),
                configurationActorId(context),
                now
        );
        repository.saveTemplate(template);
        return template;
    }

    private static String defaultText(String value, String defaultValue) {
        return value == null || value.isBlank() ? defaultValue : value;
    }

    private static String generateTemplateCode(String templateName) {
        return PinyinCodeGenerator.generate(templateName, "template name must produce a code");
    }

    public MessageTemplate publishTemplate(PublishMessageTemplateCommand command) {
        SecurityContext context = requireContext(command.context());
        requireTemplatePermission(context, "notification:message:manage");
        MessageTemplate template = repository.findTemplateById(context.appId(), io.saasforge.notification.application.NotificationMetadataOwners.owner(command.ownerScope(), context).tenantId(), command.templateId())
                .orElseThrow(() -> notFound("template not found: " + command.templateId()));
        validateContentFormat(template.channels(), template.contentFormat());
        templateDefinitionValidator.validate(io.saasforge.notification.domain.MessageTemplateDefinition.of(template));
        MessageTemplate published = template.publish(configurationActorId(context), clock.instant());
        repository.saveTemplate(published);
        return published;
    }

    @org.springframework.transaction.annotation.Transactional
    public MessageTemplate publishExactTemplate(SecurityContext context, String templateCode, Long templateId,
            Long ownerTenantId, long expectedVersionNo) {
        requireTemplatePermission(context, "notification:message:manage");
        if (ownerTenantId != null && !ownerTenantId.equals(context.tenantId())) {
            throw new NotificationException(ErrorType.FORBIDDEN, "NOTIFICATION_TEMPLATE_SCOPE_MISMATCH", "Template scope mismatch");
        }
        MessageTemplate template = repository.findExactTemplate(context.appId(), ownerTenantId, templateCode, templateId)
                .orElseThrow(() -> notFound("template not found"));
        if (!Objects.equals(template.appId(), context.appId()) || !Objects.equals(template.tenantId(), ownerTenantId)
                || !Objects.equals(template.id(), templateId) || !Objects.equals(template.templateCode(), templateCode)
                || template.versionNo() != expectedVersionNo) {
            throw new NotificationException(ErrorType.CONFLICT, "NOTIFICATION_TEMPLATE_VERSION_CONFLICT", "Template changed before publication");
        }
        validateContentFormat(template.channels(), template.contentFormat());
        templateDefinitionValidator.validate(io.saasforge.notification.domain.MessageTemplateDefinition.of(template));
        MessageTemplate published = template.publish(configurationActorId(context), clock.instant());
        repository.saveTemplate(published);
        return published;
    }

    public MessageTemplate updateTemplate(UpdateMessageTemplateCommand command) {
        SecurityContext context = requireContext(command.context());
        requireTemplatePermission(context, "notification:message:manage");
        MessageTemplate template = repository.findTemplateById(context.appId(), io.saasforge.notification.application.NotificationMetadataOwners.owner(command.ownerScope(), context).tenantId(), command.templateId())
                .orElseThrow(() -> notFound("template not found: " + command.templateId()));
        validateContentFormat(command.channels(), command.contentFormat());
        MessageTemplate updated = template.updateDraft(
                command.templateCode(),
                command.templateName(),
                command.channels(),
                command.messageType(),
                command.contentFormat(),
                command.languageTag(),
                command.version(),
                command.subjectTemplate(),
                command.bodyTemplate(),
                command.providerTemplateId(),
                command.variablesSchema(),
                MessageTemplateConfigNormalizer.normalize(command.configPayload()),
                configurationActorId(context),
                clock.instant()
        );
        repository.saveTemplate(updated);
        return updated;
    }

    private static void validateContentFormat(
            List<MessageChannel> channels,
            MessageContentFormat contentFormat
    ) {
        List<MessageChannel> unsupported = MessageContentFormatPolicy.unsupportedChannels(channels, contentFormat);
        if (!unsupported.isEmpty()) {
            throw new NotificationException(
                    ErrorType.BAD_REQUEST,
                    "NOTIFICATION_CONTENT_FORMAT_UNSUPPORTED",
                    "content format " + contentFormat + " is unsupported by channels " + unsupported
            );
        }
    }

    public MessageTemplate deleteTemplate(DeleteMessageTemplateCommand command) {
        SecurityContext context = requireContext(command.context());
        requireTemplatePermission(context, "notification:message:manage");
        MessageTemplate template = repository.findTemplateById(context.appId(), io.saasforge.notification.application.NotificationMetadataOwners.owner(command.ownerScope(), context).tenantId(), command.templateId())
                .orElseThrow(() -> notFound("template not found: " + command.templateId()));
        MessageTemplate archived = template.archive(configurationActorId(context), clock.instant());
        repository.saveTemplate(archived);
        return archived;
    }

    public MessageTemplatePage listTemplates(ListMessageTemplatesQuery query) {
        SecurityContext context = requireContext(query.context());
        requireTemplatePermission(context, "notification:message:read");
        long total = repository.countTemplates(
                context.appId(),
                io.saasforge.notification.application.NotificationMetadataOwners.owner(query.ownerScope(), context).tenantId(),
                query.keyword(),
                query.channel(),
                query.status()
        );
        if (total == 0) {
            return new MessageTemplatePage(List.of(), 0L);
        }
        List<MessageTemplateListItem> items = repository.findTemplates(
                        context.appId(),
                        io.saasforge.notification.application.NotificationMetadataOwners.owner(query.ownerScope(), context).tenantId(),
                        query.keyword(),
                        query.channel(),
                        query.status(),
                        query.pageNo(),
                        query.pageSize()
                )
                .stream()
                .map(template -> MessageTemplateListItem.of(
                        template,
                        repository.findLivePublishedVersion(
                                context.appId(),
                                io.saasforge.notification.application.NotificationMetadataOwners.owner(query.ownerScope(), context).tenantId(),
                                template.templateCode()
                        ).orElse(null),
                        repository.findLatestVersion(context.appId(), io.saasforge.notification.application.NotificationMetadataOwners.owner(query.ownerScope(), context).tenantId(), template.templateCode())
                                .orElse(template.version()),
                        repository.countTemplateVersions(context.appId(), io.saasforge.notification.application.NotificationMetadataOwners.owner(query.ownerScope(), context).tenantId(), template.templateCode())
                ))
                .toList();
        return new MessageTemplatePage(items, total);
    }

    public List<MessageTemplate> listTemplateVersions(SecurityContext context, MetadataScope ownerScope, String templateCode) {
        SecurityContext required = requireContext(context);
        requireTemplatePermission(required, "notification:message:read");
        if (templateCode == null || templateCode.isBlank()) {
            throw new IllegalArgumentException("templateCode must not be blank");
        }
        return repository.findTemplatesByCode(required.appId(), io.saasforge.notification.application.NotificationMetadataOwners.owner(ownerScope, required).tenantId(), templateCode.trim());
    }

    @Transactional
    public MessageEventRule createEventRule(CreateMessageEventRuleCommand command) {
        SecurityContext context = requireContext(command.context());
        requireTemplatePermission(context, "notification:message:manage");
        configurationActorId(context);
        ruleValidator.validate(command);
        Instant now = clock.instant();
        MessageEventRule rule = MessageEventRule.enabled(
                idSupplier.get(),
                context.appId(),
                io.saasforge.notification.application.NotificationMetadataOwners.owner(command.ownerScope(), context).tenantId(),
                command.ruleCode(),
                command.ruleName(),
                command.triggerKey(),
                normalizeEventRulePriority(command.priority()),
                mapToJson(linkedMapOf(
                        "bizType", command.bizType(),
                        "bizId", command.bizId()
                )),
                recipientStrategyCodec.serialize(command.recipientStrategies()),
                templateBindingCodec.serialize(command.templateBindings()),
                contextEnrichmentCodec.serialize(command.contextEnrichments()),
                mapToJson(linkedMapOf("rateLimitSeconds", command.rateLimitSeconds())),
                "{}",
                command.bizType(),
                command.bizId(),
                configurationActorId(context),
                now
        );
        return rulePublications.create(context, rule.withMqBindingCode(command.mqBindingCode()));
    }

    public MessageEventRulePage listEventRules(ListMessageEventRulesQuery query) {
        return rulePublications.list(query);
    }

    @Transactional
    public MessageEventRule updateEventRule(UpdateMessageEventRuleCommand command) {
        SecurityContext context = requireContext(command.context());
        requireTemplatePermission(context, "notification:message:manage");
        configurationActorId(context);
        MessageEventRule existing = repository.findExactEventRule(context.appId(), io.saasforge.notification.application.NotificationMetadataOwners.owner(command.ownerScope(), context).tenantId(), command.ruleId())
                .orElseThrow(() -> notFound("event rule not found: " + command.ruleId()));
        ruleValidator.validate(command);
        existing = rulePublications.editable(context, existing);
        MessageEventRule updated = existing.update(
                command.ruleName(),
                command.triggerKey(),
                command.priority() == null ? existing.priority() : normalizeEventRulePriority(command.priority()),
                mapToJson(linkedMapOf(
                        "bizType", command.bizType(),
                        "bizId", command.bizId()
                )),
                recipientStrategyCodec.serialize(command.recipientStrategies()),
                templateBindingCodec.serialize(command.templateBindings()),
                contextEnrichmentCodec.serialize(command.contextEnrichments()),
                mapToJson(linkedMapOf("rateLimitSeconds", command.rateLimitSeconds())),
                command.bizType(),
                command.bizId(),
                configurationActorId(context),
                clock.instant()
        );
        return rulePublications.update(context, updated.withMqBindingCode(command.mqBindingCode()), command.expectedPublicationVersion());
    }

    @Transactional
    public MessageEventRule disableEventRule(DisableMessageEventRuleCommand command) {
        return rulePublications.setEnabled(command.context(), command.ownerScope(), command.ruleId(), false, rule -> { });
    }

    @Transactional
    public MessageEventRule enableEventRule(EnableMessageEventRuleCommand command) {
        return rulePublications.setEnabled(command.context(), command.ownerScope(), command.ruleId(), true, rule -> validateRuleContent(command.context(), rule));
    }

    @Transactional
    public MessageEventRule publishEventRule(SecurityContext context, Long ruleId, Long ownerTenantId, Long revisionId, String expectedContentRevision) {
        return rulePublications.publish(context, ruleId, ownerTenantId, revisionId, expectedContentRevision, rule -> validateRuleContent(context, rule));
    }

    public io.saasforge.metadatarelease.core.publication.MetadataPublicationHead eventRulePublication(SecurityContext context, MessageEventRule rule) {
        return rulePublications.head(context, rule);
    }

    public Map<Long, io.saasforge.metadatarelease.core.publication.MetadataPublicationHead> eventRulePublications(SecurityContext context, List<MessageEventRule> rules) {
        return rulePublications.heads(context, rules);
    }

    private void validateRuleContent(SecurityContext context, MessageEventRule rule) {
        ruleValidator.requirePublishedTarget(context, rule.mqBindingCode());
        MessageRulePolicyCodec.validate(rule.conditionPayload(), rule.throttlePolicy(), rule.idempotencyPolicy(), rule.bizType(), rule.bizId());
        ruleValidator.validateOwned(context, rule.tenantId() == null ? MetadataScope.APP : MetadataScope.TENANT, rule.triggerKey(), rule.bizType(), rule.bizId(), templateBindingCodec.parse(rule.templateBindings()),
                recipientStrategyCodec.parse(rule.recipientStrategy()), contextEnrichmentCodec.parse(rule.contextEnrichments()));
    }

    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public MessageTemplateTestResult testTemplate(TestMessageTemplateCommand command) {
        boolean directManagedProvider = command.liveSend() && managedProvider(command.testChannel());
        return directManagedProvider ? testTemplateInternal(command, true)
                : testTransactions.execute(status -> testTemplateInternal(command, false));
    }

    private MessageTemplateTestResult testTemplateInternal(TestMessageTemplateCommand command, boolean directManagedProvider) {
        SecurityContext context = requireContext(command.context());
        requireTemplatePermission(context, "notification:message:manage");
        MessageTemplate template = repository.findTemplateById(context.appId(), io.saasforge.notification.application.NotificationMetadataOwners.owner(command.ownerScope(), context).tenantId(), command.templateId())
                .orElseThrow(() -> notFound("message template not found: " + command.templateId()));
        if (command.liveSend() && template.status() == MessageTemplateStatus.ARCHIVED) {
            throw templateTestError(
                    "NOTIFICATION_TEMPLATE_TEST_ARCHIVED",
                    "archived template cannot live-send"
            );
        }
        if (command.liveSend() && command.testChannel() == null) {
            throw templateTestError(
                    "NOTIFICATION_TEMPLATE_TEST_CHANNEL_REQUIRED",
                    "testChannel is required for live send"
            );
        }
        List<MessageChannel> selectedChannels = selectedTemplateTestChannels(template, command.testChannel());
        Map<String, String> variables = validateTemplateTestVariables(template, command.variables());
        List<MessageTemplateTestResult.RenderedTemplatePreview> renderedTemplates = selectedChannels.stream()
                .map(channel -> renderTemplateTestPreview(context, template, channel, variables))
                .toList();
        if (!command.liveSend()) {
            return new MessageTemplateTestResult(
                    true,
                    true,
                    MessageTemplateTestResult.STATUS_OK,
                    "干跑校验通过",
                    template.id(),
                    template.templateCode(),
                    template.version(),
                    template.status(),
                    renderedTemplates,
                    null,
                    List.of()
            );
        }

        MessageChannel testChannel = command.testChannel();
        NotificationTestTarget target = testSendExecutor.resolveTarget(
                context,
                testChannel,
                command.testRecipient(),
                "NOTIFICATION_TEMPLATE_TEST"
        );
        TemplateBinding binding = new TemplateBinding(testChannel, template.templateCode(), true);
        Function<Long, DispatchMessageDeliveryCommand> testDispatch = deliveryId ->
                new DispatchMessageDeliveryCommand(context, deliveryId,
                        command.testChannel() == MessageChannel.SMS ? command.testSignName() : null);
        NotificationTestSendExecution execution = testSendExecutor.execute(
                target,
                resolvedTarget -> prepareLiveSend(context, directManagedProvider, () -> createRequest(
                        context,
                        MessageRequestSource.MANUAL,
                        "template-test:" + UUID.randomUUID(),
                        "notification.template.test",
                        null,
                        template.messageType(),
                        "NOTIFICATION_TEMPLATE_TEST",
                        template.id().toString(),
                        "template-test:" + template.id() + ":" + UUID.randomUUID(),
                        variables,
                        variables,
                        List.of(binding),
                        List.of(resolvedTarget.recipientStrategy()),
                        0,
                        true,
                        null,
                        Map.of(testChannel, template)
                ).result(), testDispatch),
                (deliveryId, version) -> dispatchLiveTest(context, testDispatch.apply(deliveryId), version)
        );
        List<MessageDelivery> deliveries = execution.deliveries();
        boolean accepted = httpTestAccepted(context, deliveries);
        boolean success = accepted || !deliveries.isEmpty() && deliveries.stream().allMatch(delivery ->
                delivery.status() == MessageDeliveryStatus.SENT
                        || delivery.status() == MessageDeliveryStatus.DELIVERED
        );
        return new MessageTemplateTestResult(
                false,
                success,
                accepted ? MessageTemplateTestResult.STATUS_ACCEPTED
                        : success ? MessageTemplateTestResult.STATUS_OK : MessageTemplateTestResult.STATUS_FAILED,
                liveSendMessage(deliveries, testChannel, execution.targetDescription(), accepted),
                template.id(),
                template.templateCode(),
                template.version(),
                template.status(),
                renderedTemplates,
                execution.request().id(),
                deliveries.stream()
                        .map(delivery -> MessageTestDeliverySummary.from(delivery, execution.targetDescription()).withJob(delivery.channel()==MessageChannel.HTTP_CALLBACK?dispatchPort.httpJobId(context,delivery.id()):null))
                        .toList()
        );
    }

    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public MessageEventRuleTestResult testEventRule(TestMessageEventRuleCommand command) {
        boolean directManagedProvider = command.liveSend() && managedProvider(command.testChannel());
        return directManagedProvider ? testEventRuleInternal(command, true)
                : testTransactions.execute(status -> testEventRuleInternal(command, false));
    }

    private MessageEventRuleTestResult testEventRuleInternal(TestMessageEventRuleCommand command, boolean directManagedProvider) {
        SecurityContext context = requireContext(command.context());
        requireTemplatePermission(context, "notification:message:manage");
        MessageEventRule runtimeRule = repository.findExactEventRule(context.appId(), io.saasforge.notification.application.NotificationMetadataOwners.owner(command.ownerScope(), context).tenantId(), command.ruleId())
                .orElseThrow(() -> notFound("event rule not found: " + command.ruleId()));
        MessageEventRule rule = rulePublications.editable(context, runtimeRule);
        String effectiveBizType = firstNonBlank(command.bizType(), rule.bizType());
        String effectiveBizId = firstNonBlank(command.bizId(), rule.bizId());
        MessageTriggerKey triggerKey = rule.triggerKey();
        if (!rule.matches(triggerKey, effectiveBizType, effectiveBizId)) {
            return new MessageEventRuleTestResult(
                    !command.liveSend(),
                    false,
                    MessageEventRuleTestResult.STATUS_NO_MATCH,
                    "rule conditions do not match provided bizType/bizId",
                    rule.ruleCode(),
                    triggerKey,
                    rule.status(),
                    List.of(),
                    List.of(),
                    null,
                    List.of()
            );
        }

        List<TemplateBinding> bindings = templateBindingCodec.parse(rule.templateBindings());
        List<RecipientStrategyBinding> strategyBindings = recipientStrategyCodec.parse(rule.recipientStrategy());
        List<NotificationContextEnrichmentBinding> contextEnrichments =
                contextEnrichmentCodec.parse(rule.contextEnrichments());
        ruleValidator.validate(
                context,
                triggerKey,
                effectiveBizType,
                effectiveBizId,
                bindings,
                strategyBindings,
                contextEnrichments
        );
        Map<String, String> enrichedVariables = enrichVariables(
                context,
                DEBUG_TRIGGER_ID,
                triggerKey,
                effectiveBizType,
                effectiveBizId,
                command.variables(),
                contextEnrichments
        );
        if (!command.liveSend()) {
            Map<String, String> variables = filterTriggerVariables(context, bindings, enrichedVariables);
            List<MessageEventRuleTestResult.RenderedBindingPreview> renderedBindings =
                    renderBindingPreviews(context, bindings, variables);
            List<MessageEventRuleTestResult.RecipientStrategyDiagnostic> diagnostics =
                    diagnoseRecipientStrategies(
                            context,
                            triggerKey,
                            effectiveBizType,
                            effectiveBizId,
                            enrichedVariables,
                            bindings,
                            strategyBindings
                    );
            boolean disabled = rule.status() == MessageEventRuleStatus.DISABLED;
            return new MessageEventRuleTestResult(
                    true,
                    true,
                    disabled
                            ? MessageEventRuleTestResult.STATUS_RULE_DISABLED
                            : MessageEventRuleTestResult.STATUS_OK,
                    disabled
                            ? "规则已停用：干跑校验通过，真实发送将被拒绝"
                            : "干跑校验通过",
                    rule.ruleCode(),
                    triggerKey,
                    rule.status(),
                    renderedBindings,
                    diagnostics,
                    null,
                    List.of()
            );
        }

        if (rule.status() == MessageEventRuleStatus.DISABLED) {
            throw new NotificationException(
                    ErrorType.BAD_REQUEST,
                    "NOTIFICATION_RULE_DISABLED",
                    "disabled event rule cannot live-send"
            );
        }
        ruleValidator.requireTarget(context, rule.mqBindingCode());
        List<TemplateBinding> selectedBindings = selectedLiveBindings(bindings, command.testChannel());
        Map<String, String> variables = filterTriggerVariables(
                context,
                selectedBindings,
                enrichedVariables
        );
        List<MessageEventRuleTestResult.RenderedBindingPreview> renderedBindings = renderBindingPreviews(
                context,
                selectedBindings,
                variables
        );
        NotificationTestTarget target = testSendExecutor.resolveTarget(
                context,
                command.testChannel(),
                command.testRecipient(),
                "NOTIFICATION_RULE_TEST"
        );
        String liveBizType = firstNonBlank(effectiveBizType, "debug");
        String liveBizId = firstNonBlank(effectiveBizId, "rule-test");
        // Debug live-send bypasses rule throttle so repeated clicks are not RATE_LIMITED.
        Function<Long, DispatchMessageDeliveryCommand> testDispatch = deliveryId ->
                new DispatchMessageDeliveryCommand(context, deliveryId,
                        command.testChannel() == MessageChannel.SMS ? command.testSignName() : null);
        NotificationTestSendExecution execution = testSendExecutor.execute(
                target,
                resolvedTarget -> prepareLiveSend(context, directManagedProvider, () -> createRequest(
                        context,
                        MessageRequestSource.MANUAL,
                        DEBUG_TRIGGER_ID,
                        triggerKey.code(),
                        rule.id(),
                        messageTypeFromBindings(context, selectedBindings),
                        liveBizType,
                        liveBizId,
                        "test:" + rule.id() + ":" + UUID.randomUUID(),
                        variables,
                        variables,
                        selectedBindings,
                        List.of(resolvedTarget.recipientStrategy()),
                        0,
                        true,
                        triggerKey, Map.of(), null, rule.mqBindingCode()
                ).result(), testDispatch),
                (deliveryId, version) -> dispatchLiveTest(context, testDispatch.apply(deliveryId), version)
        );
        List<MessageDelivery> dispatched = execution.deliveries();
        List<MessageEventRuleTestResult.RecipientStrategyDiagnostic> liveDiagnostics = List.of(
                new MessageEventRuleTestResult.RecipientStrategyDiagnostic(
                        "FIXED_RECIPIENTS",
                        "RESOLVED",
                        1,
                        "本次真发临时覆盖为 " + execution.targetDescription() + "（规则原策略未改库）"
                )
        );
        boolean accepted = httpTestAccepted(context, dispatched);
        String liveMessage = liveSendMessage(dispatched, command.testChannel(), execution.targetDescription(), accepted);
        boolean liveOk = accepted || !dispatched.isEmpty() && dispatched.stream().allMatch(delivery ->
                delivery.status() == MessageDeliveryStatus.SENT
                        || delivery.status() == MessageDeliveryStatus.DELIVERED
        );
        return new MessageEventRuleTestResult(
                false,
                liveOk,
                accepted ? MessageEventRuleTestResult.STATUS_ACCEPTED
                        : liveOk ? MessageEventRuleTestResult.STATUS_OK : MessageEventRuleTestResult.STATUS_FAILED,
                liveMessage,
                rule.ruleCode(),
                triggerKey,
                rule.status(),
                renderedBindings,
                liveDiagnostics,
                execution.request().id(),
                dispatched.stream()
                        .map(delivery -> MessageTestDeliverySummary.from(
                                delivery,
                                execution.targetDescription()
                        ).withJob(delivery.channel()==MessageChannel.HTTP_CALLBACK?dispatchPort.httpJobId(context,delivery.id()):null))
                        .toList()
        );
    }

    private boolean managedProvider(MessageChannel channel) {
        var provider = channel == null ? null : channelPorts.get(channel);
        return provider != null && provider.requiresProviderExecution();
    }

    private boolean managedProvider(SecurityContext context, MessageDelivery delivery) {
        if (delivery.channel() == MessageChannel.SMS
                && nativeSmsEffects.pinnedProviderRoute(context.tenantId(), context.appId(), delivery.id()).isPresent()) return true;
        if (!managedProvider(delivery.channel())) return false;
        if (delivery.channel() != MessageChannel.SMS) return true;
        var inputs = smsTemplateInputs(context, delivery);
        if (inputs == null) return false;
        var port = channelPorts.get(delivery.channel());
        return prepareProvider(port, providerCommand(context, delivery, null, inputs, null, port.providerCode())).managed();
    }

    private NotificationTestSendExecutor.Prepared prepareLiveSend(SecurityContext context, boolean directManagedProvider,
            Supplier<MessageRequestResult> create, Function<Long, DispatchMessageDeliveryCommand> dispatch) {
        if (!directManagedProvider) return new NotificationTestSendExecutor.Prepared(create.get());
        return testTransactions.execute(status -> {
            var result = create.get();
            Map<Long, Long> claimedVersions = new LinkedHashMap<>();
            Set<Long> alreadyDispatched = new HashSet<>();
            var deliveries = result.deliveries().stream().map(delivery -> {
                if (!NotificationTestSendExecutor.dispatchable(delivery)) return delivery;
                if (!managedProvider(context, delivery)) {
                    var dispatched = dispatchDelivery(dispatch.apply(delivery.id()));
                    alreadyDispatched.add(delivery.id());
                    return dispatched;
                }
                var sending = delivery.markSending(clock.instant());
                if (!repository.compareAndSetDelivery(context.appId(), delivery.versionNo(), sending)) {
                    if (delivery.channel() == MessageChannel.EMAIL) {
                        throw new NotificationException(ErrorType.CONFLICT, "SMTP_LIVE_TEST_CLAIM_FAILED", "Email live test could not claim the delivery");
                    }
                    throw new NotificationException(ErrorType.CONFLICT, "NOTIFICATION_LIVE_TEST_CLAIM_FAILED", "Live test could not claim the delivery");
                }
                claimedVersions.put(sending.id(), sending.versionNo());
                return sending;
            }).toList();
            return new NotificationTestSendExecutor.Prepared(new MessageRequestResult(result.request(), deliveries),
                    claimedVersions, alreadyDispatched);
        });
    }

    private MessageDelivery dispatchLiveTest(SecurityContext context, DispatchMessageDeliveryCommand command, Long claimedVersion) {
        if (claimedVersion == null) return dispatchDelivery(command);
        var delivery = repository.findDeliveryById(context.tenantId(), command.deliveryId())
                .orElseThrow(() -> notFound("live-test delivery not found"));
        MessageRequest request = requestOf(context, delivery.requestId());
        if (delivery.status() != MessageDeliveryStatus.SENDING || !delivery.versionNo().equals(claimedVersion)) return delivery;
        return dispatchSendingDelivery(context, request, delivery, command.providerSignNameOverride(), null, true).delivery();
    }

    public boolean requiresTrustedProviderExecution(Long tenantId, Long sourceAppId, Long deliveryId) {
        if (channelPorts.values().stream().noneMatch(MessageChannelPort::requiresProviderExecution)) return false;
        return repository.findDeliveryById(tenantId, deliveryId)
                .filter(delivery -> managedProvider(delivery.channel()))
                .flatMap(delivery -> repository.findRequestById(tenantId, sourceAppId, delivery.requestId()))
                .isPresent();
    }

    public Instant managedProviderDispatchHoldUntil(SecurityContext context, MessageDelivery delivery) {
        if (delivery.status() != MessageDeliveryStatus.SENDING) return null;
        var admitted = nativeSmsEffect(context, delivery).map(NotificationSmsEffectPort.Effect::admittedAt)
                .or(() -> managedProviderEffectAdmittedAt(context, delivery));
        if (admitted.isPresent()) return managedProviderEffectHoldUntil(delivery, admitted.get());
        return managedProvider(context, delivery) ? delivery.updatedAt().plusSeconds(60) : null;
    }

    private static Instant managedProviderEffectHoldUntil(MessageDelivery delivery, Instant admittedAt) {
        Instant hold = admittedAt.plusSeconds(60);
        if (NotificationSecretCodec.isSecret(delivery.channelPayloadSnapshot())) {
            Instant secretDeadline = NotificationSecretCodec.deadline(delivery.channelPayloadSnapshot());
            if (secretDeadline.isBefore(hold)) return secretDeadline;
        }
        return hold;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public NotificationTriggerResult createFromTrigger(CreateNotificationFromTriggerCommand command) {
        return createFromTriggerInternal(command);
    }

    @Transactional
    public NotificationTriggerResult createFromTriggerInCurrentTransaction(CreateNotificationFromTriggerCommand command) {
        return createFromTriggerInternal(command);
    }

    private NotificationTriggerResult createFromTriggerInternal(CreateNotificationFromTriggerCommand command) {
        SecurityContext context = requireContext(command.context());
        var selected = selectCurrentTriggerRule(context, command);
        if (selected.isEmpty()) {
            log.info(
                    "notificationTriggerNoMatch tenantId={} triggerId={} triggerKey={} bizType={} bizId={} traceId={}",
                    context.tenantId(),
                    command.triggerId(),
                    command.triggerKey(),
                    command.bizType(),
                    command.bizId(),
                    context.traceId()
            );
            return NotificationTriggerResult.noMatch();
        }
        var selection = selected.orElseThrow();
        MessageEventRule rule = selection.rule();
        List<TemplateBinding> bindings = templateBindingCodec.parse(rule.templateBindings());
        List<NotificationContextEnrichmentBinding> contextEnrichments =
                contextEnrichmentCodec.parse(rule.contextEnrichments());
        Map<String, String> enrichedVariables = enrichVariables(
                context,
                command.triggerId(),
                command.triggerKey(),
                command.bizType(),
                command.bizId(),
                command.variables(),
                contextEnrichments
        );
        Map<String, String> triggerVariables = filterTriggerVariables(
                context,
                bindings,
                enrichedVariables
        );
        RequestCreation creation = createRequest(
                context,
                MessageRequestSource.EVENT,
                command.triggerId(),
                command.triggerKey().code(),
                rule.id(),
                messageTypeFromBindings(context, bindings),
                command.bizType(),
                command.bizId(),
                triggerIdempotencyKey(command),
                triggerVariables,
                enrichedVariables,
                bindings,
                recipientStrategyCodec.parse(rule.recipientStrategy()),
                MessageRulePolicyCodec.rateLimitSeconds(rule.throttlePolicy()),
                true,
                command.triggerKey(),
                Map.of(),
                command.secretExpiresAt(), rule.mqBindingCode(), selection.revisionId()
        );
        return creation.duplicate()
                ? NotificationTriggerResult.duplicate(creation.result())
                : NotificationTriggerResult.created(creation.result());
    }

    private Optional<MessageEventRulePublicationCoordinator.RuntimeSelection> selectCurrentTriggerRule(
            SecurityContext context, CreateNotificationFromTriggerCommand command) {
        while (true) {
            var rules = ruleCatalog.find(context.appId(), context.tenantId(), command.triggerKey()).stream()
                    .filter(rule -> rule.matches(command.triggerKey(), command.bizType(), command.bizId()))
                    .sorted(Comparator.comparing(MessageEventRule::priority).reversed()).toList();
            if (rules.isEmpty()) return Optional.empty();
            try {
                return Optional.of(rulePublications.runtimeSelection(context, rules.getFirst()));
            } catch (MessageEventRulePublicationCoordinator.StaleSelection changed) {
                // A nested transaction rolled back the attempted lock. Re-read matching and priority;
                // only a successful current selection retains its lock through request/job admission.
                log.debug("notificationRuleSelectionChanged tenantId={} sourceAppId={} triggerId={}",
                        context.tenantId(), context.appId(), command.triggerId());
            }
        }
    }

    @Transactional
    public MessageRequestResult sendManual(SendManualNotificationCommand command) {
        SecurityContext context = requireContext(command.context());
        ruleValidator.validateRecipientStrategiesForManual(
                command.recipientStrategies(),
                command.bizType(),
                command.bizId()
        );
        Map<String, String> manualVariables = filterManualVariables(
                context,
                command.templateBindings(),
                command.variables()
        );
        RequestCreation creation = createRequest(
                context,
                MessageRequestSource.MANUAL,
                null,
                null,
                null,
                command.messageType(),
                command.bizType(),
                command.bizId(),
                command.idempotencyKey(),
                manualVariables,
                manualVariables,
                command.templateBindings(),
                command.recipientStrategies(),
                command.rateLimitSeconds(),
                false,
                null
        ,
                Map.of(),null,command.mqBindingCode());
        return creation.result();
    }

    void failDeliveryFromStoppedJob(SecurityContext context, Long deliveryId, String errorCode) {
        MessageDelivery found = repository.findDeliveryById(context.tenantId(), deliveryId).orElse(null);
        if (found == null || !repository.lockRequestForDeliveryRecovery(context.tenantId(), context.appId(), found.requestId())) {
            return;
        }
        // Secret cleanup owns the root before children too. Reread after acquiring that lock.
        MessageDelivery current = repository.findDeliveryById(context.tenantId(), deliveryId).orElse(null);
        if (current == null || !current.requestId().equals(found.requestId()) || !isActiveDelivery(current)) return;
        if (recoverProviderEffectFence(context, current).isPresent() || NotificationSecretCodec.isErased(current.channelPayloadSnapshot())) return;
        Instant hold = managedProviderDispatchHoldUntil(context, current);
        if (hold != null && clock.instant().isBefore(hold)) return;
        var stopped = current.markFailedPermanently(errorCode, "notification task stopped before delivery completed", null, clock.instant());
        saveDispatchedDelivery(context, current, stopped);
    }

    /** Commit the original receipt and its exact accepted delivery outcome under the same owner locks. */
    @Transactional
    public boolean confirmNativeSmsEffect(SecurityContext execution, Long deliveryId, long effectVersion,
            BooleanSupplier confirmOriginalReceipt) {
        var context = requireContext(execution);
        var observed = repository.findDeliveryById(context.tenantId(), deliveryId).orElse(null);
        if (observed == null || observed.channel() != MessageChannel.SMS
                || !repository.lockRequestForDeliveryRecovery(context.tenantId(), context.appId(), observed.requestId())) {
            return false;
        }
        var current = repository.lockNativeSmsDeliveryForConfirmation(context.tenantId(), context.appId(),
                observed.requestId(), deliveryId).orElse(null);
        if (current == null || !confirmOriginalReceipt.getAsBoolean()) return false;
        boolean originalSending = current.status() == MessageDeliveryStatus.SENDING && current.versionNo() == effectVersion;
        boolean originalUnknown = current.status() == MessageDeliveryStatus.UNKNOWN && current.versionNo() - 1 == effectVersion;
        if (!originalSending && !originalUnknown) return true;
        var accepted = nativeSmsEffect(context, current)
                .filter(effect -> effect.deliveryVersion() == effectVersion)
                .map(NotificationSmsEffectPort.Effect::confirmedResult)
                .filter(SendMessageResult::accepted)
                .orElse(null);
        if (accepted == null) return true;
        var sent = applyProviderResult(current, accepted, true, accepted.actualProviderCode());
        if (NotificationSecretCodec.isErased(current.channelPayloadSnapshot())) {
            sent = sent.withoutSecretProviderDetails();
        }
        var publication = persistDispatchedDelivery(context, current, sent, false);
        if (!publication.saved() || publication.delivery().status() != MessageDeliveryStatus.SENT) {
            throw new IllegalStateException("NOTIFICATION_NATIVE_SMS_CONFIRMATION_CLAIM_CHANGED");
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                logDeliveryDispatched(context, publication.delivery(), accepted.actualProviderCode());
            }
        });
        return true;
    }

    private Optional<MessageDelivery> recoverProviderEffectFence(SecurityContext context, MessageDelivery delivery) {
        var nativeSms = nativeSmsEffect(context, delivery);
        if (nativeSms.isPresent() && isActiveDelivery(delivery)) {
            var effect = nativeSms.get();
            if (effect.confirmedResult() != null && effect.deliveryVersion() == delivery.versionNo()
                    && delivery.status() == MessageDeliveryStatus.SENDING) {
                return Optional.of(saveDispatchedDelivery(context, delivery,
                        applyProviderResult(delivery, effect.confirmedResult(), true, effect.confirmedResult().actualProviderCode())));
            }
        }
        var admission = nativeSms.map(NotificationSmsEffectPort.Effect::admittedAt)
                .or(() -> managedProviderEffectAdmittedAt(context, delivery));
        boolean fenced = admission.isPresent() || delivery.channel() == MessageChannel.EMAIL
                && repository.hasSmtpDataFence(context.tenantId(), context.appId(), delivery.id());
        if (!fenced) return Optional.empty();
        if (!isActiveDelivery(delivery)) return Optional.of(delivery);
        Instant now = clock.instant();
        Instant hold = admission.isPresent() ? managedProviderEffectHoldUntil(delivery, admission.get())
                : managedProviderDispatchHoldUntil(context, delivery);
        String snapshot = delivery.channelPayloadSnapshot();
        boolean expired = NotificationSecretCodec.isErased(snapshot)
                || (NotificationSecretCodec.isSecret(snapshot) && !now.isBefore(NotificationSecretCodec.deadline(snapshot)));
        if (hold != null && now.isBefore(hold) && !expired) return Optional.of(delivery);
        return Optional.of(saveDispatchedDelivery(context, delivery, delivery.markProviderAcceptanceUnknown(now)));
    }

    private Optional<NotificationSmsEffectPort.Effect> nativeSmsEffect(SecurityContext context, MessageDelivery delivery) {
        return delivery.channel() == MessageChannel.SMS
                ? nativeSmsEffects.find(context.tenantId(), context.appId(), delivery.id(), delivery.versionNo())
                : Optional.empty();
    }

    private Optional<Instant> managedProviderEffectAdmittedAt(SecurityContext context, MessageDelivery delivery) {
        return switch (delivery.channel()) {
            case SMS -> repository.wrappedSmsEffectAdmittedAt(context.tenantId(), context.appId(), delivery.id());
            case DINGTALK -> repository.dingTalkEffectAdmittedAt(context.tenantId(), context.appId(), delivery.id());
            default -> Optional.empty();
        };
    }

    private static boolean isActiveDelivery(MessageDelivery delivery) {
        return delivery.status() == MessageDeliveryStatus.PENDING || delivery.status() == MessageDeliveryStatus.SENDING
                || delivery.status() == MessageDeliveryStatus.RETRYING;
    }

    public record DeliveryDispatchOutcome(MessageDelivery delivery, boolean managed) { }

    public MessageDelivery dispatchDelivery(DispatchMessageDeliveryCommand command) {
        return dispatchDeliveryForJob(command).delivery();
    }

    public DeliveryDispatchOutcome dispatchDeliveryForJob(DispatchMessageDeliveryCommand command) {
        SecurityContext context = requireContext(command.context());
        MessageDelivery delivery = repository.findDeliveryById(context.tenantId(), command.deliveryId())
                .orElseThrow(() -> notFound("delivery not found: " + command.deliveryId()));
        MessageRequest request = requestOf(context, delivery.requestId());
        if (delivery.channel()==MessageChannel.HTTP_CALLBACK) return new DeliveryDispatchOutcome(dispatchPort.dispatchHttp(command), false);
        var fenced = recoverProviderEffectFence(context, delivery);
        if (fenced.isPresent()) return new DeliveryDispatchOutcome(fenced.get(), true);
        if (NotificationSecretCodec.isErased(delivery.channelPayloadSnapshot())) {
            return dispatchWithoutProvider(delivery);
        }
        if (delivery.status() == MessageDeliveryStatus.SENT
                || delivery.status() == MessageDeliveryStatus.DELIVERED
                || delivery.status() == MessageDeliveryStatus.SUPPRESSED
                || delivery.status() == MessageDeliveryStatus.UNKNOWN) {
            logDeliveryDispatchSkipped(context, delivery);
            return dispatchWithoutProvider(delivery);
        }
        Instant hold = managedProviderDispatchHoldUntil(context, delivery);
        if (hold != null && clock.instant().isBefore(hold)) return dispatchWithoutProvider(delivery);
        Optional<MessageDelivery> sending = claimForDispatch(context, delivery);
        if (sending.isEmpty()) {
            return dispatchWithoutProvider(repository.findDeliveryById(context.tenantId(), delivery.id())
                    .orElseThrow(() -> notFound("delivery was removed during dispatch")));
        }
        return dispatchSendingDelivery(context, request, sending.get(), command.providerSignNameOverride(), command.providerAttempt(), false);
    }

    private Optional<MessageDelivery> claimForDispatch(SecurityContext context, MessageDelivery delivery) {
        MessageDelivery sending = delivery.markSending(clock.instant());
        boolean claimed = NotificationSecretCodec.isSecret(delivery.channelPayloadSnapshot())
                ? repository.compareAndSetSecretDelivery(context.appId(), delivery.versionNo(), sending)
                : repository.compareAndSetDelivery(context.appId(), delivery.versionNo(), sending);
        return claimed ? Optional.of(sending) : Optional.empty();
    }

    public SelectedDeliveryDispatchResult dispatchSelectedDeliveries(DispatchSelectedDeliveriesCommand command) {
        SecurityContext context = requireContext(command.context());
        // Reject a stale preview as a whole before attempting any external delivery.
        var ids = command.selections().stream().map(DispatchSelectedDeliveriesCommand.Selection::deliveryId).toList();
        var byId = repository.findDeliveriesByIds(context.tenantId(), context.appId(), ids).stream()
                .collect(Collectors.toMap(MessageDelivery::id, Function.identity()));
        List<MessageDelivery> selected = new ArrayList<>();
        for (var selection : command.selections()) {
            MessageDelivery delivery = byId.get(selection.deliveryId());
            if (delivery == null) throw notFound("Selected delivery is unavailable");
            if (!delivery.versionNo().equals(selection.versionNo()) || !isDispatchableFailure(delivery)
                    || delivery.channel() == MessageChannel.HTTP_CALLBACK) {
                throw new NotificationException(ErrorType.CONFLICT, "NOTIFICATION_SELECTION_CHANGED",
                        "Refresh the delivery list and confirm the selection again");
            }
            selected.add(delivery);
        }
        var requests = deliveryRequests(context, selected);
        if (selected.stream().anyMatch(delivery -> !requests.containsKey(delivery.requestId()))) {
            throw notFound("Selected delivery is unavailable");
        }
        List<SelectedDeliveryDispatchResult.Item> items = new ArrayList<>();
        for (var delivery : selected) {
            SelectedDeliveryDispatchResult.Status status;
            try {
                status = dispatchSelected(context, requests.get(delivery.requestId()), delivery);
            } catch (RuntimeException failure) {
                // An external effect may have happened. Never invite blind replay or expose the exception.
                status = SelectedDeliveryDispatchResult.Status.UNKNOWN;
            }
            items.add(new SelectedDeliveryDispatchResult.Item(delivery.id(), status));
        }
        return new SelectedDeliveryDispatchResult(items);
    }

    private SelectedDeliveryDispatchResult.Status dispatchSelected(
            SecurityContext context, MessageRequest request, MessageDelivery delivery) {
        if (recoverProviderEffectFence(context, delivery).isPresent()
                || NotificationSecretCodec.isErased(delivery.channelPayloadSnapshot())) {
            return SelectedDeliveryDispatchResult.Status.SKIPPED;
        }
        Instant hold = managedProviderDispatchHoldUntil(context, delivery);
        if (hold != null && clock.instant().isBefore(hold)) return SelectedDeliveryDispatchResult.Status.SKIPPED;
        // Claim the exact preview revision. Never substitute a later failure or another candidate.
        var sending = claimForDispatch(context, delivery);
        if (sending.isEmpty()) return SelectedDeliveryDispatchResult.Status.SKIPPED;
        var result = dispatchSendingDelivery(context, request, sending.get(), null, null, false).delivery();
        return switch (result.status()) {
            case SENT, DELIVERED, READ -> SelectedDeliveryDispatchResult.Status.DISPATCHED;
            case FAILED, RETRYING -> SelectedDeliveryDispatchResult.Status.FAILED;
            case SUPPRESSED, CANCELLED -> SelectedDeliveryDispatchResult.Status.SKIPPED;
            case UNKNOWN, PENDING, SENDING -> SelectedDeliveryDispatchResult.Status.UNKNOWN;
        };
    }

    public MessageDeliveryListItem dispatchDeliveryView(DispatchMessageDeliveryCommand command) {
        SecurityContext context = requireContext(command.context());
        return deliveryView(context, dispatchDelivery(command));
    }

    private DeliveryDispatchOutcome dispatchWithoutProvider(MessageDelivery delivery) {
        return new DeliveryDispatchOutcome(delivery, delivery.channel() == MessageChannel.EMAIL && managedProvider(MessageChannel.EMAIL));
    }

    private DeliveryDispatchOutcome dispatchSendingDelivery(
            SecurityContext context,
            MessageRequest request,
            MessageDelivery sending,
            String providerSignNameOverride,
            NotificationProviderExecution.JobAttempt providerAttempt,
            boolean ownedLiveClaim
    ) {
        var fenced = recoverProviderEffectFence(context, sending);
        if (fenced.isPresent()) return new DeliveryDispatchOutcome(fenced.get(), true);
        MessageDelivery protectedSending = sending;
        if (NotificationSecretCodec.isErased(sending.channelPayloadSnapshot())) {
            MessageDelivery unavailable = sending.markFailedPermanently("NOTIFICATION_SECRET_UNAVAILABLE",
                    "notification secret has been erased", null, clock.instant()).withoutSecretProviderDetails();
            repository.saveDelivery(unavailable);
            return dispatchWithoutProvider(unavailable);
        }
        if (NotificationSecretCodec.isSecret(sending.channelPayloadSnapshot())) {
            Instant deadline = NotificationSecretCodec.deadline(sending.channelPayloadSnapshot());
            if (!clock.instant().isBefore(deadline)) {
                MessageDelivery expired = sending.markFailedPermanently("NOTIFICATION_SECRET_EXPIRED",
                        "notification secret has expired", null, clock.instant()).withSnapshots(null, "[REDACTED]", NotificationSecretCodec.ERASED);
                return dispatchWithoutProvider(saveDispatchedDelivery(context, protectedSending, expired));
            }
            var content = JSON.readTree(secretCodec.open(context.tenantId(), context.appId(), sending.id(),
                    sending.channelPayloadSnapshot(), clock.instant()));
            sending = sending.withSnapshots(content.path("subject").isNull() ? null : content.path("subject").asString(),
                    content.path("body").asString(), content.path("payload").asString());
        }
        if (sending.channel() == MessageChannel.INBOX) {
            InboxMessage inbox = InboxMessage.unread(
                    idSupplier.get(),
                    context.tenantId(),
                    sending.id(),
                    sending.recipientType(),
                    sending.recipientId(),
                    NotificationSecretCodec.isSecret(protectedSending.channelPayloadSnapshot()) ? "[REDACTED]" : (sending.subjectSnapshot() == null ? "系统消息" : sending.subjectSnapshot()),
                    NotificationSecretCodec.isSecret(protectedSending.channelPayloadSnapshot()) ? "[REDACTED]" : sending.bodySnapshot(),
                    sending.contentFormat(),
                    request.bizType(),
                    request.bizId(),
                    inboxActionPayload(context, sending, request),
                    clock.instant()
            );
            if (!repository.insertInboxIfAbsent(context.appId(), sending.requestId(), sending.versionNo(), inbox)) {
                MessageDelivery current = repository.findDeliveryById(context.tenantId(), sending.id())
                        .orElseThrow(() -> notFound("delivery was removed during inbox admission"));
                if (!current.versionNo().equals(sending.versionNo())) {
                    return dispatchWithoutProvider(current);
                }
            }
        }
        SmsTemplateInputs smsTemplateInputs = sending.channel() == MessageChannel.SMS
                ? smsTemplateInputs(context, sending)
                : null;
        if (sending.channel() == MessageChannel.SMS && smsTemplateInputs == null) {
            SendMessageResult result = new SendMessageResult(
                    false,
                    null,
                    "REJECTED",
                    SMS_TEMPLATE_PARAMETERS_INVALID,
                    SMS_TEMPLATE_PARAMETERS_INVALID_MESSAGE
            );
            MessageDelivery failed = sending.markFailed(
                    result.errorCode(),
                    result.errorMessage(),
                    null,
                    clock.instant()
            );
            failed = saveDispatchedDelivery(context, protectedSending, failed);
            logDeliveryDispatched(context, failed, null);
            return dispatchWithoutProvider(failed);
        }
        EmailSendOptions emailSendOptions = null;
        if (sending.channel() == MessageChannel.EMAIL) {
            try {
                emailSendOptions = emailSendOptions(sending.channelPayloadSnapshot());
            } catch (RuntimeException exception) {
                MessageDelivery failed = sending.markFailedPermanently(
                        exception instanceof NotificationException notificationException
                                ? notificationException.errorCode()
                                : "EMAIL_CHANNEL_PAYLOAD_INVALID",
                        "email channel payload is invalid",
                        null,
                        clock.instant()
                );
                failed = saveDispatchedDelivery(context, protectedSending, failed);
                logDeliveryDispatched(context, failed, null);
                return dispatchWithoutProvider(failed);
            }
        }
        MessageChannelPort port = channelPorts.get(sending.channel());
        if (port == null) {
            MessageDelivery failed = sending.markFailed("CHANNEL_DISABLED", "message channel is disabled", null, clock.instant());
            failed = saveDispatchedDelivery(context, protectedSending, failed);
            logDeliveryDispatched(context, failed, null);
            return dispatchWithoutProvider(failed);
        }
        String providerCode = port.providerCode();
        SendMessageCommand providerCommand = providerCommand(context, sending, providerSignNameOverride,
                smsTemplateInputs, emailSendOptions, providerCode);
        SendMessageResult result;
        boolean managed = false;
        try {
            Instant deadline = protectedSending.updatedAt().plusSeconds(60);
            if (NotificationSecretCodec.isSecret(protectedSending.channelPayloadSnapshot())) {
                Instant secretDeadline = NotificationSecretCodec.deadline(protectedSending.channelPayloadSnapshot());
                if (secretDeadline.isBefore(deadline)) deadline = secretDeadline;
            }
            var prepared = prepareProvider(port, providerCommand);
            managed = prepared.managed();
            if (ownedLiveClaim && !managed) return dispatchWithoutProvider(protectedSending);
            boolean attachmentExecution = providerAttempt != null && emailSendOptions != null
                    && (!emailSendOptions.attachments().isEmpty() || !emailSendOptions.inlineImages().isEmpty());
            result = prepared.send(managed || attachmentExecution
                    ? new NotificationProviderExecution(context, sending.versionNo(), providerAttempt, deadline)
                    : null);
        } catch (RuntimeException exception) {
            if (!NotificationSecretCodec.isSecret(protectedSending.channelPayloadSnapshot())) { throw exception; }
            result = new SendMessageResult(false, null, "FAILED", "NOTIFICATION_PROVIDER_ERROR", "secret notification delivery failed");
        }
        var next = applyProviderResult(sending, result, managed, providerCode);
        boolean dingTalkRetryOutcome = managed && sending.channel() == MessageChannel.DINGTALK && !result.accepted()
                && result.failureDisposition() == SendFailureDisposition.RETRYABLE_WITHOUT_ACCEPTANCE;
        var publication = persistDispatchedDelivery(context, protectedSending, next, dingTalkRetryOutcome);
        if (publication.saved()) logDeliveryDispatched(context, publication.delivery(), providerCode);
        return new DeliveryDispatchOutcome(publication.delivery(), managed);
    }

    private MessageChannelPort.PreparedSend prepareProvider(MessageChannelPort port, SendMessageCommand command) {
        if (command.channel() != MessageChannel.SMS) return port.prepare(command);
        return nativeSmsEffects.pinnedProviderRoute(command.tenantId(), command.sourceAppId(), command.deliveryId())
                .map(route -> port.preparePinnedSms(command, route)).orElseGet(() -> port.prepare(command));
    }

    private MessageDelivery applyProviderResult(MessageDelivery sending, SendMessageResult result,
            boolean managed, String providerCode) {
        Instant now = clock.instant();
        if (result.accepted()) {
            return sending.markSent(firstNonBlank(result.actualProviderCode(), providerCode), sending.channelAccountId(),
                    result.providerMessageId(), result.providerStatus(), now);
        }
        if (result.failureDisposition() == SendFailureDisposition.UNKNOWN && (sending.channel() == MessageChannel.EMAIL
                || managed && (sending.channel() == MessageChannel.SMS || sending.channel() == MessageChannel.DINGTALK))) {
            return sending.markProviderAcceptanceUnknown(now);
        }
        if (result.failureDisposition() == SendFailureDisposition.PERMANENT) {
            return sending.markFailedPermanently(result.errorCode(), result.errorMessage(), result.providerStatus(), now);
        }
        return sending.markFailed(result.errorCode(), result.errorMessage(), result.providerStatus(), null, now);
    }

    private static SendMessageCommand providerCommand(SecurityContext context, MessageDelivery sending,
            String providerSignNameOverride, SmsTemplateInputs smsTemplateInputs, EmailSendOptions emailSendOptions,
            String providerCode) {
        return new SendMessageCommand(
                context.tenantId(),
                context.appId(),
                sending.id(),
                sending.channel(),
                sending.contentFormat(),
                providerCode,
                sending.channelAccountId(),
                sending.recipientType(),
                sending.recipientId(),
                sending.recipientAddressHash(),
                sending.recipientAddressMask(),
                sending.recipientAddressDirectAllowed(),
                sending.subjectSnapshot(),
                sending.bodySnapshot(),
                smsTemplateInputs == null ? null : smsTemplateInputs.providerTemplateId(),
                firstNonBlank(
                        providerSignNameOverride,
                        smsTemplateInputs == null ? null : smsTemplateInputs.signName()
                ),
                smsTemplateInputs == null ? Map.of() : smsTemplateInputs.variables(),
                context.traceId(),
                smsTemplateInputs == null ? null : smsTemplateInputs.sendMode(),
                smsTemplateInputs == null ? null : smsTemplateInputs.providerRoute(),
                smsTemplateInputs == null ? Map.of() : smsTemplateInputs.providerOptions(),
                emailSendOptions
        );
    }

    private MessageDelivery protectDelivery(SecurityContext context, MessageDelivery delivery, Instant deadline) {
        if (delivery.status() != MessageDeliveryStatus.PENDING && delivery.status() != MessageDeliveryStatus.SENDING
                && delivery.status() != MessageDeliveryStatus.RETRYING) {
            return delivery.withoutSecretProviderDetails().withSnapshots(null, "[REDACTED]", NotificationSecretCodec.ERASED);
        }
        Map<String, Object> content = new LinkedHashMap<>();
        content.put("subject", delivery.subjectSnapshot());
        content.put("body", delivery.bodySnapshot());
        content.put("payload", delivery.channelPayloadSnapshot());
        return delivery.withSnapshots(null, "[REDACTED]", secretCodec.seal(context.tenantId(), context.appId(),
                delivery.id(), deadline, mapToJson(content)));
    }

    private MessageDelivery saveDispatchedDelivery(SecurityContext context, MessageDelivery original, MessageDelivery next) {
        return persistDispatchedDelivery(context, original, next, false).delivery();
    }

    private record DeliveryPublication(MessageDelivery delivery, boolean saved) { }

    private DeliveryPublication persistDispatchedDelivery(SecurityContext context, MessageDelivery original, MessageDelivery next,
            boolean dingTalkRetryOutcome) {
        boolean secret = NotificationSecretCodec.isSecret(original.channelPayloadSnapshot());
        if (secret) {
            if (!clock.instant().isBefore(NotificationSecretCodec.deadline(original.channelPayloadSnapshot()))) {
                boolean accepted = next.status() == MessageDeliveryStatus.SENT
                        || next.status() == MessageDeliveryStatus.DELIVERED
                        || next.status() == MessageDeliveryStatus.UNKNOWN;
                next = (accepted ? next.withoutSecretProviderDetails()
                        : original.markFailedPermanently("NOTIFICATION_SECRET_EXPIRED",
                                "notification secret has expired", null, clock.instant()))
                        .withSnapshots(null, "[REDACTED]", NotificationSecretCodec.ERASED);
            } else {
                next = next.withoutSecretProviderDetails();
                // Retry retains only ciphertext; terminal outcomes erase the recoverable copy.
                next = next.status() == MessageDeliveryStatus.RETRYING
                        ? next.withSnapshots(null, "[REDACTED]", original.channelPayloadSnapshot())
                        : next.withSnapshots(null, "[REDACTED]", NotificationSecretCodec.ERASED);
            }
        }
        // No lock spans provider I/O. Expiry and recovery still win against a stale outcome.
        boolean persisted = dingTalkRetryOutcome
                ? repository.compareAndSetDingTalkRetryOutcome(context.appId(), original.versionNo(), next, secret)
                : secret ? repository.compareAndSetSecretDelivery(context.appId(), original.versionNo(), next)
                        : repository.compareAndSetDelivery(context.appId(), original.versionNo(), next);
        if (!persisted) {
            return new DeliveryPublication(repository.findDeliveryById(context.tenantId(), original.id())
                    .orElseThrow(() -> notFound("delivery was removed during dispatch")), false);
        }
        // Secret requests seal every delivery when the request is created.
        if (secret) eraseCompletedSecret(context, next.requestId());
        return new DeliveryPublication(next, true);
    }

    private void eraseCompletedSecret(SecurityContext context, Long requestId) {
        MessageRequest request = requestOf(context, requestId);
        if (NotificationSecretCodec.isSecret(request.variableSnapshot())
                && repository.findDeliveriesByRequestId(context.tenantId(), requestId).stream().noneMatch(delivery ->
                    delivery.status() == MessageDeliveryStatus.PENDING || delivery.status() == MessageDeliveryStatus.SENDING
                    || delivery.status() == MessageDeliveryStatus.RETRYING)) {
            repository.saveRequest(request.withVariableSnapshot(NotificationSecretCodec.ERASED));
        }
    }

    private static void logDeliveryDispatchSkipped(SecurityContext context, MessageDelivery delivery) {
        log.info(
                "notificationDeliveryDispatchSkipped tenantId={} requestId={} deliveryId={} channel={} templateCode={} recipientType={} status={} traceId={}",
                delivery.tenantId(),
                delivery.requestId(),
                delivery.id(),
                delivery.channel(),
                delivery.templateCode(),
                delivery.recipientType(),
                delivery.status(),
                context.traceId()
        );
    }

    private static void logDeliveryDispatched(
            SecurityContext context,
            MessageDelivery delivery,
            String selectedProviderCode
    ) {
        String providerCode = firstNonBlank(delivery.providerCode(), selectedProviderCode);
        log.info(
                "notificationDeliveryDispatched tenantId={} requestId={} deliveryId={} channel={} templateCode={} recipientType={} status={} providerCode={} errorCode={} traceId={}",
                delivery.tenantId(),
                delivery.requestId(),
                delivery.id(),
                delivery.channel(),
                delivery.templateCode(),
                delivery.recipientType(),
                delivery.status(),
                providerCode,
                delivery.providerErrorCode(),
                context.traceId()
        );
    }

    public BatchDispatchMessageDeliveriesResult batchDispatchDeliveries(BatchDispatchMessageDeliveriesCommand command) {
        SecurityContext context = requireContext(command.context());
        if (command.status() != null
                && command.status() != MessageDeliveryStatus.FAILED
                && command.status() != MessageDeliveryStatus.RETRYING) {
            throw new NotificationException(
                    ErrorType.BAD_REQUEST,
                    "NOTIFICATION_BATCH_DISPATCH_STATUS_INVALID",
                    "batch dispatch only supports FAILED or RETRYING deliveries"
            );
        }
        List<MessageDelivery> candidates = repository.findDispatchableDeliveries(
                context.tenantId(),
                context.appId(),
                command.status(),
                command.channel(),
                command.templateCode(),
                command.createdFrom(),
                command.createdTo(),
                command.limit()
        );
        List<BatchDispatchMessageDeliveriesResult.Item> items = new ArrayList<>();
        int dispatchedCount = 0;
        int skippedCount = 0;
        var requests = deliveryRequests(context, candidates);
        for (MessageDelivery delivery : candidates) {
            MessageRequest request = requests.get(delivery.requestId());
            if (request == null) continue;
            if (!isDispatchableFailure(delivery)) {
                skippedCount++;
                items.add(new BatchDispatchMessageDeliveriesResult.Item(
                        delivery.id(),
                        "SKIPPED",
                        "delivery status is not dispatchable"
                ));
                continue;
            }
            try {
                if (recoverProviderEffectFence(context, delivery).isPresent()) {
                    skippedCount++;
                    items.add(new BatchDispatchMessageDeliveriesResult.Item(delivery.id(), "SKIPPED", "Provider dispatch was already admitted"));
                    continue;
                }
                if (delivery.channel()==MessageChannel.HTTP_CALLBACK) {
                    dispatchPort.dispatchHttp(new DispatchMessageDeliveryCommand(context,delivery.id()));
                    items.add(new BatchDispatchMessageDeliveriesResult.Item(delivery.id(),"ACCEPTED","existing HTTP delivery job returned; terminal deliveries are not reopened"));
                    dispatchedCount++;
                    continue;
                }
                Optional<MessageDelivery> sending = claimForDispatch(context, delivery);
                if (sending.isEmpty()) {
                    skippedCount++;
                    items.add(new BatchDispatchMessageDeliveriesResult.Item(
                            delivery.id(),
                            "SKIPPED",
                            "delivery status is not dispatchable"
                    ));
                    continue;
                }
                MessageDelivery dispatched = dispatchSendingDelivery(context, request, sending.get(), null, null, false).delivery();
                dispatchedCount++;
                items.add(new BatchDispatchMessageDeliveriesResult.Item(
                        dispatched.id(),
                        "DISPATCHED",
                        dispatched.status().name()
                ));
            } catch (RuntimeException exception) {
                skippedCount++;
                items.add(new BatchDispatchMessageDeliveriesResult.Item(
                        delivery.id(),
                        "FAILED",
                        "Delivery dispatch could not be confirmed"
                ));
            }
        }
        return new BatchDispatchMessageDeliveriesResult(items.size(), dispatchedCount, skippedCount, items);
    }

    private EmailSendOptions emailSendOptions(String channelPayloadSnapshot) {
        EmailChannelPayloadSnapshot snapshot = new EmailChannelPayloadCodec().decode(channelPayloadSnapshot);
        List<EmailSendInlineImage> inlineImages = snapshot.inlineImages()
                .stream()
                .map(inlineImage -> new EmailSendInlineImage(
                        inlineImage.cid(),
                        inlineImage.fileCode(),
                        inlineImage.filename(),
                        inlineImage.contentType(),
                        inlineImage.sizeBytes(),
                        inlineImage.checksumSha256(),
                        inlineImage.bizType(),
                        inlineImage.bizId(),
                        inlineImage.bizRole()
                ))
                .toList();
        List<EmailSendAttachment> attachments = snapshot.attachments()
                .stream()
                .filter(attachment -> isResolvedAttachment(attachment.resolutionStatus()))
                .map(attachment -> new EmailSendAttachment(
                        attachment.fileCode(),
                        attachment.filename(),
                        attachment.contentType(),
                        attachment.sizeBytes(),
                        attachment.checksumSha256(),
                        attachment.bizType(),
                        attachment.bizId(),
                        attachment.bizRole()
                ))
                .toList();
        if (snapshot.contentType() == null && inlineImages.isEmpty() && attachments.isEmpty()) {
            return null;
        }
        return new EmailSendOptions(snapshot.contentType(), inlineImages, attachments);
    }

    private static boolean isResolvedAttachment(String resolutionStatus) {
        return "RESOLVED".equalsIgnoreCase(resolutionStatus);
    }

    /** Internal provider authority reads the claimed SMS projection while holding the owning delivery locks. */
    public Optional<SendMessageCommand> ownedSmsCommand(SecurityContext context, Long deliveryId, long deliveryVersion) {
        var port = channelPorts.get(MessageChannel.SMS);
        if (port == null) return Optional.empty();
        return repository.findDeliveryById(context.tenantId(), deliveryId)
                .filter(delivery -> delivery.channel() == MessageChannel.SMS
                        && delivery.status() == MessageDeliveryStatus.SENDING && delivery.versionNo() == deliveryVersion)
                .flatMap(delivery -> Optional.ofNullable(smsTemplateInputs(context, delivery))
                        .map(inputs -> providerCommand(context, delivery, null, inputs, null, port.providerCode())));
    }

    private SmsTemplateInputs smsTemplateInputs(SecurityContext context, MessageDelivery delivery) {
        try {
            MessageTemplate template = repository.findRuntimeTemplateById(
                    context.appId(),
                    context.tenantId(),
                    delivery.templateId()
            ).orElse(null);
            MessageRequest request = repository.findRequestById(
                    context.tenantId(),
                    context.appId(),
                    delivery.requestId()
            ).orElse(null);
            if (template == null || request == null) {
                return null;
            }
            Map<String, Object> variableSnapshot = JSON.readValue(secretCodec.open(context.tenantId(), context.appId(), request.id(),
                    request.variableSnapshot(), clock.instant()), JSON_OBJECT);
            return SmsTemplateInputResolver.resolve(
                    template,
                    smsTemplateVariables(template, variableSnapshot)
            ).orElse(null);
        } catch (JacksonException | IllegalArgumentException ex) {
            return null;
        }
    }

    public MessageDelivery recordReceipt(RecordMessageReceiptCommand command) {
        SecurityContext context = requireContext(command.context());
        MessageDelivery delivery = repository.findDeliveryByProviderMessageId(
                        context.tenantId(),
                        command.providerCode(),
                        command.providerMessageId())
                .orElseThrow(() -> notFound("delivery receipt target not found: " + command.providerMessageId()));
        requestOf(context, delivery.requestId());
        if (delivery.channel()==MessageChannel.HTTP_CALLBACK) throw new NotificationException(ErrorType.FORBIDDEN,
                "NOTIFICATION_HTTP_RECEIPT_FORBIDDEN","HTTP results require owner reconciliation");
        MessageDelivery next = command.delivered()
                ? delivery.markDelivered(command.providerStatus(), clock.instant())
                : delivery.markFailed(command.errorCode(), command.errorMessage(), null, clock.instant());
        if (NotificationSecretCodec.isSecret(delivery.channelPayloadSnapshot())
                || NotificationSecretCodec.isErased(delivery.channelPayloadSnapshot())) {
            next = next.withoutSecretProviderDetails();
        }
        repository.saveDelivery(next);
        log.info(
                "notificationReceiptRecorded tenantId={} deliveryId={} channel={} fromStatus={} toStatus={} providerCode={} traceId={}",
                next.tenantId(),
                next.id(),
                next.channel(),
                delivery.status(),
                next.status(),
                next.providerCode(),
                context.traceId()
        );
        return next;
    }

    public List<InboxMessage> listInbox(ListInboxQuery query) {
        return listInboxPage(new ListInboxPageQuery(query.context(), 1, 100)).items();
    }

    public InboxMessagePage listInboxPage(ListInboxPageQuery query) {
        SecurityContext context = requireContext(query.context());
        RecipientType type = recipientType(context);
        String id = actorId(context);
        long total = repository.countInboxByRecipient(context.tenantId(), type, id);
        List<InboxMessage> items = total == 0
                ? List.of()
                : repository.findInboxByRecipient(context.tenantId(), type, id, query.pageNo(), query.pageSize());
        return new InboxMessagePage(items, total);
    }

    public long countUnreadInbox(SecurityContext context) {
        SecurityContext required = requireContext(context);
        return repository.countUnreadInboxByRecipient(
                required.tenantId(),
                recipientType(required),
                actorId(required)
        );
    }

    public List<InboxMessage> markAllInboxRead(MarkAllInboxReadCommand command) {
        SecurityContext context = requireContext(command.context());
        List<InboxMessage> unread = repository.findUnreadInboxByRecipient(
                context.tenantId(),
                recipientType(context),
                actorId(context)
        );
        Instant now = clock.instant();
        List<InboxMessage> updated = unread.stream()
                .map(message -> message.markRead(now))
                .toList();
        updated.forEach(repository::saveInbox);
        return updated;
    }

    public InboxMessage markInboxRead(MarkInboxReadCommand command) {
        SecurityContext context = requireContext(command.context());
        InboxMessage inbox = repository.findInboxById(context.tenantId(), command.inboxId())
                .filter(value -> value.recipientType() == recipientType(context))
                .filter(value -> value.recipientId().equals(actorId(context)))
                .orElseThrow(() -> notFound("inbox message not found: " + command.inboxId()));
        InboxMessage read = inbox.markRead(clock.instant());
        repository.saveInbox(read);
        return read;
    }

    public List<MessageDelivery> listDeliveries(SecurityContext context, Long requestId) {
        SecurityContext required = requireContext(context);
        requestOf(required, requestId);
        return repository.findDeliveriesByRequestId(required.tenantId(), requestId).stream().map(this::redactedDeliveryView).toList();
    }

    public MessageDelivery getDelivery(SecurityContext context, Long deliveryId) {
        SecurityContext required = requireContext(context);
        MessageDelivery delivery = repository.findDeliveryById(required.tenantId(), deliveryId)
                .orElseThrow(() -> notFound("delivery not found: " + deliveryId));
        requestOf(required, delivery.requestId());
        return redactedDeliveryView(delivery);
    }

    private MessageDelivery redactedDeliveryView(MessageDelivery delivery) {
        return NotificationSecretCodec.isSecret(delivery.channelPayloadSnapshot())
                ? delivery.withSnapshots(null, "[REDACTED]", "{}") : delivery;
    }

    public MessageDeliveryListItem getDeliveryView(SecurityContext context, Long deliveryId) {
        SecurityContext required = requireContext(context);
        return deliveryView(required, getDelivery(required, deliveryId));
    }

    public MessageDeliveryPage listDeliveries(ListMessageDeliveriesQuery query) {
        SecurityContext context = requireContext(query.context());
        long total = repository.countDeliveries(
                context.tenantId(),
                context.appId(),
                query.keyword(),
                query.channel(),
                query.messageType(),
                query.status(),
                query.requestId()
        );
        if (total == 0) {
            return new MessageDeliveryPage(List.of(), 0L);
        }
        List<MessageDelivery> deliveries = repository.findDeliveries(
                context.tenantId(),
                context.appId(),
                query.keyword(),
                query.channel(),
                query.messageType(),
                query.status(),
                query.requestId(),
                query.pageNo(),
                query.pageSize()
        );
        var requestsById = deliveryRequests(context, deliveries);
        var httpIds = deliveries.stream().filter(item -> item.channel() == MessageChannel.HTTP_CALLBACK)
                .map(MessageDelivery::id).toList();
        Map<Long, Long> httpJobs = httpIds.isEmpty() ? Map.of() : dispatchPort.httpJobIds(context, httpIds);
        List<MessageDeliveryListItem> items = deliveries.stream()
                .map(delivery -> {
                    MessageRequest request = requestsById.get(delivery.requestId());
                    if (request == null) {
                        throw notFound("message request not found: " + delivery.requestId());
                    }
                    return new MessageDeliveryListItem(redactedDeliveryView(delivery), request.messageType(),
                            httpJobs.get(delivery.id()));
                })
                .toList();
        return new MessageDeliveryPage(items, total);
    }

    public MessageEventRuleValidationResult validateEventRule(ValidateMessageEventRuleCommand command) {
        SecurityContext context = requireContext(command.context());
        requireTemplatePermission(context, "notification:message:manage");
        try {
            ruleValidator.requireTarget(context, command.mqBindingCode());
            ruleValidator.validateOwned(
                    context, command.ownerScope(),
                    command.triggerKey(),
                    command.bizType(),
                    command.bizId(),
                    command.templateBindings(),
                    command.recipientStrategies(),
                    command.contextEnrichments()
            );
            return MessageEventRuleValidationResult.ok();
        } catch (NotificationException exception) {
            return MessageEventRuleValidationResult.invalid(new MessageEventRuleValidationResult.Issue(
                    validationField(exception.errorCode()),
                    exception.errorCode(),
                    exception.getMessage()
            ));
        } catch (RuntimeException exception) {
            return MessageEventRuleValidationResult.invalid(new MessageEventRuleValidationResult.Issue(
                    "rule",
                    "NOTIFICATION_RULE_VALIDATION_FAILED",
                    exception.getMessage() == null ? "rule validation failed" : exception.getMessage()
            ));
        }
    }

    private RequestCreation createRequest(
            SecurityContext context,
            MessageRequestSource source,
            String sourceEventId,
            String sourceEventType,
            Long ruleId,
            io.saasforge.notification.domain.MessageType messageType,
            String bizType,
            String bizId,
            String idempotencyKey,
            Map<String, String> variables,
            Map<String, String> recipientVariables,
            List<TemplateBinding> bindings,
            List<RecipientStrategyBinding> recipientStrategies,
            int rateLimitSeconds,
            boolean enforceTemplateSchema,
            MessageTriggerKey triggerKey
    ) {
        return createRequest(
                context,
                source,
                sourceEventId,
                sourceEventType,
                ruleId,
                messageType,
                bizType,
                bizId,
                idempotencyKey,
                variables,
                recipientVariables,
                bindings,
                recipientStrategies,
                rateLimitSeconds,
                enforceTemplateSchema,
                triggerKey,
                Map.of()
        );
    }

    private RequestCreation createRequest(
            SecurityContext context,
            MessageRequestSource source,
            String sourceEventId,
            String sourceEventType,
            Long ruleId,
            io.saasforge.notification.domain.MessageType messageType,
            String bizType,
            String bizId,
            String idempotencyKey,
            Map<String, String> variables,
            Map<String, String> recipientVariables,
            List<TemplateBinding> bindings,
            List<RecipientStrategyBinding> recipientStrategies,
            int rateLimitSeconds,
            boolean enforceTemplateSchema,
            MessageTriggerKey triggerKey,
            Map<MessageChannel, MessageTemplate> exactTemplates
    ) {
        return createRequest(context, source, sourceEventId, sourceEventType, ruleId, messageType, bizType, bizId,
                idempotencyKey, variables, recipientVariables, bindings, recipientStrategies, rateLimitSeconds,
                enforceTemplateSchema, triggerKey, exactTemplates, null);
    }

    private RequestCreation createRequest(
            SecurityContext context,
            MessageRequestSource source,
            String sourceEventId,
            String sourceEventType,
            Long ruleId,
            io.saasforge.notification.domain.MessageType messageType,
            String bizType,
            String bizId,
            String idempotencyKey,
            Map<String, String> variables,
            Map<String, String> recipientVariables,
            List<TemplateBinding> bindings,
            List<RecipientStrategyBinding> recipientStrategies,
            int rateLimitSeconds,
            boolean enforceTemplateSchema,
            MessageTriggerKey triggerKey,
            Map<MessageChannel, MessageTemplate> exactTemplates,
            Instant secretExpiresAt
    ) {
        return createRequest(context, source, sourceEventId, sourceEventType, ruleId, messageType, bizType, bizId, idempotencyKey, variables, recipientVariables, bindings, recipientStrategies, rateLimitSeconds, enforceTemplateSchema, triggerKey, exactTemplates, secretExpiresAt,null);
    }

    private RequestCreation createRequest(
            SecurityContext context,
            MessageRequestSource source,
            String sourceEventId,
            String sourceEventType,
            Long ruleId,
            io.saasforge.notification.domain.MessageType messageType,
            String bizType,
            String bizId,
            String idempotencyKey,
            Map<String, String> variables,
            Map<String, String> recipientVariables,
            List<TemplateBinding> bindings,
            List<RecipientStrategyBinding> recipientStrategies,
            int rateLimitSeconds,
            boolean enforceTemplateSchema,
            MessageTriggerKey triggerKey,
            Map<MessageChannel, MessageTemplate> exactTemplates,
            Instant secretExpiresAt
    ,
            String mqBindingCode) {
        return createRequest(context, source, sourceEventId, sourceEventType, ruleId, messageType, bizType, bizId,
                idempotencyKey, variables, recipientVariables, bindings, recipientStrategies, rateLimitSeconds,
                enforceTemplateSchema, triggerKey, exactTemplates, secretExpiresAt, mqBindingCode, null);
    }

    private RequestCreation createRequest(SecurityContext context, MessageRequestSource source, String sourceEventId,
            String sourceEventType, Long ruleId, io.saasforge.notification.domain.MessageType messageType,
            String bizType, String bizId, String idempotencyKey, Map<String, String> variables,
            Map<String, String> recipientVariables, List<TemplateBinding> bindings, List<RecipientStrategyBinding> recipientStrategies,
            int rateLimitSeconds, boolean enforceTemplateSchema, MessageTriggerKey triggerKey,
            Map<MessageChannel, MessageTemplate> exactTemplates, Instant secretExpiresAt, String mqBindingCode, Long ruleRevisionId) {
        Instant now = clock.instant();
        Long requestId = idSupplier.get();
        String normalizedIdempotencyKey = normalizeIdempotencyKey(source, idempotencyKey, requestId);
        MessageRequest existing = repository.findRequestByIdempotencyKey(
                context.tenantId(),
                context.appId(),
                normalizedIdempotencyKey
        ).orElse(null);
        if (existing != null) {
            logRequestDuplicate(context, existing, source, sourceEventId, sourceEventType, bizType, bizId);
            return duplicateRequest(context, existing);
        }
        dispatchPort.validateSelection(context, mqBindingCode);
        List<TemplateBinding> templateBindings = bindings == null ? List.of() : List.copyOf(bindings);
        List<RecipientStrategyBinding> strategyBindings = recipientStrategies == null
                ? List.of()
                : List.copyOf(recipientStrategies);
        List<RecipientStrategyResolution> resolutions = recipientStrategyCatalog.resolve(
                new ResolveMessageRecipientsCommand(
                        context,
                        sourceEventId,
                        triggerKey,
                        bizType,
                        bizId,
                        recipientVariables,
                        List.copyOf(templateBindings.stream().map(TemplateBinding::channel).toList()),
                        Map.of()
                ),
                strategyBindings,
                templateBindings.stream().map(TemplateBinding::channel).toList()
        );
        List<ResolvedMessageRecipient> resolvedRecipients = resolutions.stream()
                .map(RecipientStrategyResolution::resolvedRecipients)
                .flatMap(List::stream)
                .toList();
        List<PlannedRecipientDelivery> plannedDeliveries = distinctPlannedDeliveries(
                recipientChannelPlanner.plan(strategyBindings, resolvedRecipients)
        );
        List<ResolvedMessageRecipient> eligibleRecipients = distinctRecipients(plannedDeliveries);
        RecipientResolutionSnapshot recipientSnapshot = new RecipientResolutionSnapshot(
                eligibleRecipients,
                resolutions.stream().map(RecipientStrategyResolution::summary).toList()
        );
        boolean requiredStrategyFailed = hasRequiredStrategyFailure(strategyBindings, resolutions);
        MessageRequest request = (requiredStrategyFailed || eligibleRecipients.isEmpty()
                ? MessageRequest.failed(
                requestId,
                context.tenantId(),
                context.appId(),
                source,
                sourceEventId,
                sourceEventType,
                ruleId,
                messageType,
                bizType,
                bizId,
                normalizedIdempotencyKey,
                mapToJson(variables),
                recipientSnapshot.toJson(),
                context.traceId(),
                actorType(context),
                context.actor().actorId(),
                context.executionReference(),
                now
        ) : MessageRequest.create(
                requestId,
                context.tenantId(),
                context.appId(),
                source,
                sourceEventId,
                sourceEventType,
                ruleId,
                messageType,
                bizType,
                bizId,
                normalizedIdempotencyKey,
                mapToJson(variables),
                recipientSnapshot.toJson(),
                context.traceId(),
                actorType(context),
                context.actor().actorId(),
                context.executionReference(),
                now
        ));
        request = request.withRoutingSource(ruleRevisionId, mqBindingCode);
        if (secretExpiresAt != null) {
            if (!now.isBefore(secretExpiresAt)) {
                throw new IllegalArgumentException("notification secret has expired");
            }
            request = request.withVariableSnapshot(request.status() == io.saasforge.notification.domain.MessageRequestStatus.FAILED
                    ? NotificationSecretCodec.ERASED
                    : secretCodec.seal(context.tenantId(), context.appId(), request.id(), secretExpiresAt, request.variableSnapshot()));
        }
        if (!repository.saveRequestIfAbsent(request)) {
            MessageRequest concurrent = repository.findRequestByIdempotencyKey(
                            context.tenantId(),
                            context.appId(),
                            normalizedIdempotencyKey
                    )
                    .orElseThrow(() -> new IllegalStateException(
                            "idempotent message request was not found after insert conflict"
                    ));
            logRequestDuplicate(context, concurrent, source, sourceEventId, sourceEventType, bizType, bizId);
            return duplicateRequest(context, concurrent);
        }
        if (request.status() != io.saasforge.notification.domain.MessageRequestStatus.CREATED) {
            logRequestCreated(context, request, 0, 0);
            return new RequestCreation(new MessageRequestResult(request, List.of()), false);
        }
        List<MessageDelivery> deliveries = new ArrayList<>();
        for (PlannedRecipientDelivery planned : plannedDeliveries) {
            for (TemplateBinding binding : templateBindings) {
                if (binding.channel() != planned.channel()) {
                    continue;
                }
                createDeliverySafely(
                        context,
                        sourceEventId,
                        triggerKey,
                        bizType,
                        bizId,
                        request,
                        binding,
                        exactTemplates.get(binding.channel()),
                        planned.recipient(),
                        variables,
                        enforceTemplateSchema,
                        rateLimitSeconds,
                        now
                ).ifPresent(deliveries::add);
            }
        }
        if (secretExpiresAt != null) {
            deliveries = deliveries.stream().map(delivery -> protectDelivery(context, delivery, secretExpiresAt)).toList();
        }
        for (MessageDelivery delivery : deliveries) {
            repository.saveDelivery(delivery);
            var provider = channelPorts.get(delivery.channel());
            if (delivery.status() == MessageDeliveryStatus.PENDING && provider != null && provider.requiresProviderExecution()) {
                if (delivery.channel() == MessageChannel.SMS && provider.requiresSmsRoutePin()) {
                    var inputs = smsTemplateInputs(context, delivery);
                    if (inputs != null) {
                        provider.freezeProvider(providerCommand(context, delivery, null, inputs, null, provider.providerCode()));
                    }
                } else {
                    provider.freezeProvider(context.appId(), context.tenantId(), delivery.id());
                }
            }
        }
        if (secretExpiresAt != null) { eraseCompletedSecret(context, request.id()); }
        deliveries.stream()
                .filter(delivery -> delivery.status() == MessageDeliveryStatus.PENDING)
                .forEach(delivery -> {
                    if (mqBindingCode==null) dispatchPort.schedule(context,delivery);
                    else dispatchPort.schedule(context,delivery,mqBindingCode);
                });
        logRequestCreated(
                context,
                request,
                deliveries.size(),
                (int) deliveries.stream().filter(delivery -> delivery.status() == MessageDeliveryStatus.PENDING).count()
        );
        return new RequestCreation(new MessageRequestResult(request, deliveries), false);
    }

    private TemplateBinding resolveTemplateBinding(
            SecurityContext context,
            String triggerId,
            MessageTriggerKey triggerKey,
            String bizType,
            String bizId,
            MessageRequest request,
            TemplateBinding binding,
            ResolvedMessageRecipient recipient,
            Map<String, String> variables
    ) {
        if (binding.routeStrategy() == null) {
            return binding;
        }
        MessageTemplateRouteResolution resolution = templateRouteStrategyCatalog.resolve(
                new ResolveMessageTemplateRouteCommand(
                        context,
                        triggerId,
                        triggerKey,
                        bizType,
                        bizId,
                        binding,
                        recipient,
                        variables,
                        routeConfigPayload(binding)
                )
        );
        if (resolution.status() == MessageTemplateRouteResolutionStatus.RESOLVED) {
            return selectResolvedTemplateRoute(binding, resolution.routeKey())
                    .map(binding::withTemplateCode)
                    .orElseGet(() -> fallbackOrFail(binding, request, resolution));
        }
        return fallbackOrFail(binding, request, resolution);
    }

    private Optional<String> selectResolvedTemplateRoute(TemplateBinding binding, String routeKey) {
        if (routeKey == null || routeKey.isBlank()) {
            return Optional.empty();
        }
        return binding.templateRoutes().stream()
                .filter(route -> route.routeKey().equals(routeKey))
                .map(TemplateRouteBinding::templateCode)
                .findFirst();
    }

    private TemplateBinding fallbackOrFail(
            TemplateBinding binding,
            MessageRequest request,
            MessageTemplateRouteResolution resolution
    ) {
        if (!binding.routeStrategy().required()
                || binding.fallbackPolicy() == TemplateRouteFallbackPolicy.DEFAULT_TEMPLATE) {
            return binding.withTemplateCode(binding.templateCode());
        }
        throw new NotificationException(
                ErrorType.BAD_REQUEST,
                "NOTIFICATION_TEMPLATE_ROUTE_UNRESOLVED",
                "message template route cannot be resolved for request " + request.id()
                        + ": " + routeResolutionErrorCode(resolution)
        );
    }

    private static String routeResolutionErrorCode(MessageTemplateRouteResolution resolution) {
        if (resolution == null || resolution.errorCode() == null || resolution.errorCode().isBlank()) {
            return "UNRESOLVED";
        }
        return resolution.errorCode();
    }

    private static Map<String, Object> routeConfigPayload(TemplateBinding binding) {
        if (binding.routeStrategy() == null
                || binding.routeStrategy().configPayload() == null
                || binding.routeStrategy().configPayload().isEmpty()) {
            return Map.of();
        }
        return Map.copyOf(binding.routeStrategy().configPayload());
    }

    private Optional<MessageDelivery> createDeliverySafely(
            SecurityContext context,
            String triggerId,
            MessageTriggerKey triggerKey,
            String bizType,
            String bizId,
            MessageRequest request,
            TemplateBinding binding,
            MessageTemplate exactTemplate,
            ResolvedMessageRecipient recipient,
            Map<String, String> variables,
            boolean enforceTemplateSchema,
            int rateLimitSeconds,
            Instant now
    ) {
        try {
            TemplateBinding effectiveBinding = resolveTemplateBinding(
                    context,
                    triggerId,
                    triggerKey,
                    bizType,
                    bizId,
                    request,
                    binding,
                    recipient,
                    variables
            );
            if (exactTemplate != null && exactTemplate.templateCode().equals(effectiveBinding.templateCode())) {
                return Optional.of(createDeliveryForTemplate(
                        context,
                        request,
                        effectiveBinding,
                        exactTemplate,
                        recipient,
                        variables,
                        enforceTemplateSchema,
                        rateLimitSeconds,
                        now
                ));
            }
            return Optional.of(createDelivery(
                    context,
                    request,
                    effectiveBinding,
                    recipient,
                    variables,
                    enforceTemplateSchema,
                    rateLimitSeconds,
                    now
            ));
        } catch (RuntimeException exception) {
            MessageTemplate template = exactTemplate == null
                    ? repository.findPublishedTemplate(
                            context.appId(),
                            context.tenantId(),
                            binding.templateCode(),
                            binding.channel()
                    ).orElse(null)
                    : exactTemplate;
            logDeliveryCreationFailed(context, request, binding, recipient, exception);
            if (template == null) {
                return Optional.empty();
            }
            return Optional.of(failedDeliveryForCreationError(
                    context,
                    request,
                    binding,
                    template,
                    recipient,
                    variables,
                    exception,
                    now
            ));
        }
    }

    private MessageDelivery failedDeliveryForCreationError(
            SecurityContext context,
            MessageRequest request,
            TemplateBinding binding,
            MessageTemplate template,
            ResolvedMessageRecipient recipient,
            Map<String, String> variables,
            RuntimeException exception,
            Instant now
    ) {
        RenderedMessage rendered = fallbackRenderedMessage(template, variables);
        String errorCode = exception instanceof NotificationException notificationException
                ? notificationException.errorCode()
                : "NOTIFICATION_DELIVERY_CREATION_FAILED";
        MessageDelivery delivery = MessageDelivery.pending(
                idSupplier.get(),
                context.tenantId(),
                request.id(),
                binding.channel(),
                template.id(),
                template.templateCode(),
                template.version(),
                template.contentFormat(),
                recipient.recipientType(),
                recipient.recipientId(),
                recipient.addressHash(),
                recipient.addressMask(),
                recipient.directAddressAllowed(),
                firstNonBlank(rendered.subject(), "通知生成失败"),
                firstNonBlank(rendered.body(), "通知内容生成失败"),
                "{}",
                null,
                0,
                now
        );
        return delivery.markFailedPermanently(errorCode, "message delivery creation failed", null, now);
    }

    private RenderedMessage fallbackRenderedMessage(MessageTemplate template, Map<String, String> variables) {
        try {
            return renderer.render(template, variables == null ? Map.of() : variables);
        } catch (RuntimeException exception) {
            return new RenderedMessage("通知生成失败", "通知内容生成失败");
        }
    }

    private static void logDeliveryCreationFailed(
            SecurityContext context,
            MessageRequest request,
            TemplateBinding binding,
            ResolvedMessageRecipient recipient,
            RuntimeException exception
    ) {
        String errorCode = exception instanceof NotificationException notificationException
                ? notificationException.errorCode()
                : exception.getClass().getSimpleName();
        log.warn(
                "notificationDeliveryCreationFailed tenantId={} requestId={} sourceEventType={} bizType={} bizId={} channel={} templateCode={} recipientType={} errorCode={} traceId={}",
                request.tenantId(),
                request.id(),
                request.sourceEventType(),
                request.bizType(),
                request.bizId(),
                binding.channel(),
                binding.templateCode(),
                recipient.recipientType(),
                errorCode,
                context.traceId()
        );
    }

    private static void logRequestDuplicate(
            SecurityContext context,
            MessageRequest request,
            MessageRequestSource source,
            String sourceEventId,
            String sourceEventType,
            String bizType,
            String bizId
    ) {
        log.info(
                "notificationRequestDuplicate tenantId={} requestId={} source={} sourceEventId={} sourceEventType={} bizType={} bizId={} traceId={}",
                context.tenantId(),
                request.id(),
                source,
                sourceEventId,
                sourceEventType,
                bizType,
                bizId,
                context.traceId()
        );
    }

    private static void logRequestCreated(
            SecurityContext context,
            MessageRequest request,
            int deliveryCount,
            int pendingDeliveryCount
    ) {
        log.info(
                "notificationRequestCreated tenantId={} requestId={} source={} sourceEventId={} sourceEventType={} ruleId={} bizType={} bizId={} status={} deliveryCount={} pendingDeliveryCount={} traceId={}",
                request.tenantId(),
                request.id(),
                request.requestSource(),
                request.sourceEventId(),
                request.sourceEventType(),
                request.ruleId(),
                request.bizType(),
                request.bizId(),
                request.status(),
                deliveryCount,
                pendingDeliveryCount,
                context.traceId()
        );
    }

    private boolean hasRequiredStrategyFailure(
            List<RecipientStrategyBinding> bindings,
            List<RecipientStrategyResolution> resolutions
    ) {
        for (int index = 0; index < bindings.size(); index++) {
            RecipientStrategyBinding binding = bindings.get(index);
            if (!binding.requiredOrDefault()) {
                continue;
            }
            if (index >= resolutions.size()) {
                return true;
            }
            RecipientStrategyResolution resolution = resolutions.get(index);
            if (resolution.summary().status() != RecipientStrategyResolutionStatus.RESOLVED) {
                return true;
            }
            if (recipientChannelPlanner.plan(List.of(binding), resolution.resolvedRecipients()).isEmpty()) {
                return true;
            }
        }
        return false;
    }

    private static List<PlannedRecipientDelivery> distinctPlannedDeliveries(
            List<PlannedRecipientDelivery> plannedDeliveries
    ) {
        Map<String, PlannedRecipientDelivery> distinct = new LinkedHashMap<>();
        for (PlannedRecipientDelivery plannedDelivery : plannedDeliveries) {
            ResolvedMessageRecipient recipient = plannedDelivery.recipient();
            distinct.putIfAbsent(
                    plannedDelivery.channel().name() + ":" + recipient.recipientType().name() + ":" + recipient.recipientKey(),
                    plannedDelivery
            );
        }
        return List.copyOf(distinct.values());
    }

    private static List<ResolvedMessageRecipient> distinctRecipients(
            List<PlannedRecipientDelivery> plannedDeliveries
    ) {
        Map<String, ResolvedMessageRecipient> distinct = new LinkedHashMap<>();
        for (PlannedRecipientDelivery plannedDelivery : plannedDeliveries) {
            ResolvedMessageRecipient recipient = plannedDelivery.recipient();
            distinct.putIfAbsent(recipient.recipientType().name() + ":" + recipient.recipientKey(), recipient);
        }
        return List.copyOf(distinct.values());
    }

    private RequestCreation duplicateRequest(SecurityContext context, MessageRequest request) {
        return new RequestCreation(
                new MessageRequestResult(request, repository.findDeliveriesByRequestId(context.tenantId(), request.id())),
                true
        );
    }

    private MessageDelivery createDelivery(
            SecurityContext context,
            MessageRequest request,
            TemplateBinding binding,
            ResolvedMessageRecipient recipient,
            Map<String, String> variables,
            boolean enforceTemplateSchema,
            int rateLimitSeconds,
            Instant now
    ) {
        MessageTemplate template = repository.findPublishedTemplate(
                        context.appId(),
                        context.tenantId(),
                        binding.templateCode(),
                        binding.channel()
                )
                .orElseThrow(() -> notFound("published template not found: " + binding.templateCode()));
        if (template.status() != MessageTemplateStatus.PUBLISHED) {
            throw notFound("published template not found: " + binding.templateCode());
        }
        return createDeliveryForTemplate(
                context,
                request,
                binding,
                template,
                recipient,
                variables,
                enforceTemplateSchema,
                rateLimitSeconds,
                now
        );
    }

    private MessageDelivery createDeliveryForTemplate(
            SecurityContext context,
            MessageRequest request,
            TemplateBinding binding,
            MessageTemplate template,
            ResolvedMessageRecipient recipient,
            Map<String, String> variables,
            boolean enforceTemplateSchema,
            int rateLimitSeconds,
            Instant now
    ) {
        if (!template.supportsChannel(binding.channel())
                || !template.templateCode().equals(binding.templateCode())) {
            throw new IllegalArgumentException("exact template does not match binding");
        }
        Map<String, String> templateVariables = enforceTemplateSchema
                ? filterTemplateVariables(template, variables, false)
                : variables;
        RenderedMessage rendered = renderer.render(template, templateVariables);
        ResolvedEmailTemplateInputs emailInputs = binding.channel() == MessageChannel.EMAIL
                ? emailTemplateInputResolver.resolve(
                        new io.saasforge.notification.port.EmailAttachmentAccess.AcceptedRequest(context.appId(), context.tenantId(), request.id(), template.id()),
                        template,
                        providerCodeFor(binding.channel()),
                        templateVariables,
                        rendered
                )
                : null;
        MessageDelivery delivery = binding.channel() == MessageChannel.DINGTALK
                ? createDingTalkDelivery(context, request, binding, template, recipient, rendered, now)
                : binding.channel()==MessageChannel.HTTP_CALLBACK
                    ? createHttpDelivery(context,request,binding,template,recipient,rendered,now)
                : MessageDelivery.pending(
                        idSupplier.get(),
                        context.tenantId(),
                        request.id(),
                        binding.channel(),
                        template.id(),
                        template.templateCode(),
                        template.version(),
                        template.contentFormat(),
                        recipient.recipientType(),
                        recipient.recipientId(),
                        recipient.addressHash(),
                        recipient.addressMask(),
                        recipient.directAddressAllowed(),
                        emailInputs == null ? rendered.subject() : emailInputs.subject(),
                        emailInputs == null ? rendered.body() : emailInputs.body(),
                        emailInputs == null ? "{}" : emailInputs.channelPayloadSnapshot(),
                        emailInputs == null ? null : emailInputs.channelAccountId(),
                        0,
                        now
                );
        if (delivery.status() != MessageDeliveryStatus.PENDING) {
            return delivery;
        }
        if (rateLimitSeconds <= 0) {
            return delivery;
        }
        Instant since = now.minusSeconds(rateLimitSeconds);
        if (!repository.findRecentDeliveries(
                context.tenantId(),
                context.appId(),
                binding.channel(),
                template.templateCode(),
                recipient.recipientType(),
                recipient.recipientKey(),
                since).isEmpty()) {
            return delivery.markSuppressed(SuppressionReason.RATE_LIMITED, Map.of("scope", "template-recipient"), now);
        }
        return delivery;
    }

    private MessageDelivery createHttpDelivery(SecurityContext context,MessageRequest request,TemplateBinding binding,
            MessageTemplate template,ResolvedMessageRecipient recipient,RenderedMessage rendered,Instant now) {
        Long accountId;
        try {
            accountId=io.saasforge.common.json.LongValueContract.positiveString(recipient.recipientId(),"channelAccountId");
            if (recipient.recipientType()!=RecipientType.HTTP_CALLBACK_TARGET || !accountId.toString().equals(recipient.recipientId())) {
                throw new IllegalArgumentException("HTTP target must be a canonical registered account ID");
            }
        } catch (IllegalArgumentException invalid) { throw new NotificationException(ErrorType.BAD_REQUEST,"NOTIFICATION_HTTP_TARGET_INVALID","HTTP target must be a registered account ID"); }
        repository.findEnabledChannelAccountById(context.appId(),context.tenantId(),MessageChannel.HTTP_CALLBACK,accountId)
                .orElseThrow(() -> new NotificationException(ErrorType.BAD_REQUEST,"NOTIFICATION_HTTP_TARGET_UNAVAILABLE","HTTP target is unavailable"));
        return MessageDelivery.pending(idSupplier.get(),context.tenantId(),request.id(),binding.channel(),template.id(),
                template.templateCode(),template.version(),template.contentFormat(),recipient.recipientType(),accountId.toString(),
                null,null,false,rendered.subject(),rendered.body(),"{}",accountId,0,now);
    }

    private MessageDelivery createDingTalkDelivery(
            SecurityContext context,
            MessageRequest request,
            TemplateBinding binding,
            MessageTemplate template,
            ResolvedMessageRecipient recipient,
            RenderedMessage rendered,
            Instant now
    ) {
        MessageDelivery delivery = MessageDelivery.pending(
                idSupplier.get(),
                context.tenantId(),
                request.id(),
                binding.channel(),
                template.id(),
                template.templateCode(),
                template.version(),
                template.contentFormat(),
                recipient.recipientType(),
                recipient.recipientId(),
                recipient.addressHash(),
                recipient.addressMask(),
                recipient.directAddressAllowed(),
                rendered.subject(),
                rendered.body(),
                "{}",
                null,
                0,
                now
        );
        if (recipient.recipientType() != RecipientType.DINGTALK_GROUP) {
            return delivery.markFailedPermanently(
                    "DINGTALK_RECIPIENT_TYPE_INVALID",
                    "DingTalk channel requires DINGTALK_GROUP recipient",
                    null,
                    now
            );
        }
        Optional<MessageChannelAccount> account = findEnabledDingTalkGroupAccount(context, recipient.recipientId());
        if (account.isEmpty()) {
            return delivery.markFailedPermanently(
                    "DINGTALK_GROUP_ACCOUNT_NOT_FOUND",
                    "DingTalk group account is not enabled",
                    null,
                    now
            );
        }
        DingTalkChannelPayloadSnapshot snapshot = DingTalkChannelPayloadSnapshot.fromAccount(account.get());
        return MessageDelivery.pending(
                delivery.id(),
                delivery.tenantId(),
                delivery.requestId(),
                delivery.channel(),
                delivery.templateId(),
                delivery.templateCode(),
                delivery.templateVersion(),
                delivery.contentFormat(),
                delivery.recipientType(),
                account.get().providerCode(),
                delivery.recipientAddressHash(),
                delivery.recipientAddressMask(),
                delivery.recipientAddressDirectAllowed(),
                delivery.subjectSnapshot(),
                delivery.bodySnapshot(),
                snapshot.toJson(),
                account.get().id(),
                delivery.priority(),
                now
        );
    }

    private Optional<MessageChannelAccount> findEnabledDingTalkGroupAccount(SecurityContext context, String recipientId) {
        return repository.findEnabledChannelAccount(
                context.appId(),
                context.tenantId(),
                MessageChannel.DINGTALK,
                recipientId
        );
    }

    private String providerCodeFor(MessageChannel channel) {
        MessageChannelPort port = channelPorts.get(channel);
        return port == null ? channel.name().toLowerCase(java.util.Locale.ROOT) : port.providerCode();
    }

    private Map<String, String> filterTriggerVariables(
            SecurityContext context,
            List<TemplateBinding> bindings,
            Map<String, String> variables
    ) {
        Map<String, String> filtered = new LinkedHashMap<>();
        for (TemplateBinding binding : bindings) {
            for (String templateCode : binding.candidateTemplateCodes()) {
                MessageTemplate template = repository.findPublishedTemplate(
                                context.appId(),
                                context.tenantId(),
                                templateCode,
                                binding.channel()
                        )
                        .orElseThrow(() -> notFound("published template not found: " + templateCode));
                filtered.putAll(filterTemplateVariables(template, variables, true));
            }
        }
        return Map.copyOf(filtered);
    }

    private Map<String, String> filterManualVariables(
            SecurityContext context,
            List<TemplateBinding> bindings,
            Map<String, String> variables
    ) {
        Map<String, String> filtered = new LinkedHashMap<>();
        Map<String, String> source = variables == null ? Map.of() : variables;
        for (TemplateBinding binding : bindings == null ? List.<TemplateBinding>of() : bindings) {
            for (String templateCode : binding.candidateTemplateCodes()) {
                MessageTemplate template = repository.findPublishedTemplate(
                                context.appId(),
                                context.tenantId(),
                                templateCode,
                                binding.channel()
                        )
                        .orElseThrow(() -> notFound("published template not found: " + templateCode));
                Map<String, String> templateVariables = filterTemplateVariables(template, source, false);
                templateVariables.keySet().forEach(NotificationApplicationService::rejectSensitiveManualVariableName);
                filtered.putAll(templateVariables);
                if (binding.channel() == MessageChannel.SMS) {
                    filtered.putAll(filterSmsProviderVariables(template, source));
                }
            }
        }
        return Map.copyOf(filtered);
    }

    private Map<String, String> filterSmsProviderVariables(MessageTemplate template, Map<String, String> variables) {
        return filterSmsProviderVariables(template, variables, true);
    }

    private Map<String, String> filterSmsProviderVariables(
            MessageTemplate template,
            Map<String, String> variables,
            boolean rejectSensitiveVariableName
    ) {
        try {
            Map<String, Object> configPayload = JSON.readValue(template.configPayload(), JSON_OBJECT);
            if (!(configPayload.get("providerParameterKeys") instanceof List<?> parameterKeys)) {
                return Map.of();
            }
            Map<String, String> filtered = new LinkedHashMap<>();
            for (Object parameterKey : parameterKeys) {
                if (!(parameterKey instanceof String key) || key.isBlank()) {
                    continue;
                }
                if (rejectSensitiveVariableName) {
                    rejectSensitiveManualVariableName(key);
                }
                String value = variables.get(key);
                if (value != null) {
                    filtered.put(key, value);
                }
            }
            return Map.copyOf(filtered);
        } catch (JacksonException exception) {
            return Map.of();
        }
    }

    private Map<String, String> smsTemplateVariables(
            MessageTemplate template,
            Map<String, Object> variableSnapshot
    ) {
        Map<String, String> source = stringifyVariables(variableSnapshot);
        Map<String, String> filtered = new LinkedHashMap<>(filterTemplateVariables(template, source, false));
        filtered.putAll(filterSmsProviderVariables(template, source, false));
        return Map.copyOf(filtered);
    }

    private static Map<String, String> stringifyVariables(Map<String, Object> variables) {
        if (variables == null || variables.isEmpty()) {
            return Map.of();
        }
        Map<String, String> result = new LinkedHashMap<>();
        variables.forEach((key, value) -> {
            if (key != null && value != null) {
                result.put(key, String.valueOf(value));
            }
        });
        return Map.copyOf(result);
    }

    private static void rejectSensitiveManualVariableName(String variableName) {
        String normalized = variableName.replaceAll("[^A-Za-z0-9]", "").toLowerCase(java.util.Locale.ROOT);
        if (normalized.contains("email")
                || normalized.contains("phone")
                || normalized.contains("mobile")
                || normalized.contains("code")
                || normalized.contains("account")
                || normalized.contains("providerkey")
                || normalized.contains("apikey")
                || normalized.contains("secret")
                || normalized.contains("token")) {
            throw new NotificationException(
                    ErrorType.BAD_REQUEST,
                    "NOTIFICATION_MANUAL_VARIABLE_SENSITIVE",
                    "manual notification variable is sensitive: " + variableName
            );
        }
    }

    private Map<String, String> filterTemplateVariables(
            MessageTemplate template,
            Map<String, String> variables,
            boolean validateRequired
    ) {
        Map<String, String> source = variables == null ? Map.of() : variables;
        Map<String, String> filtered = new LinkedHashMap<>();
        for (TemplateVariableDefinition definition : templateSchemaParser.parse(template.variablesSchema()).values()) {
            String value = source.get(definition.variableName());
            if (validateRequired && definition.required() && (value == null || value.isBlank())) {
                throw new NotificationException(
                        ErrorType.BAD_REQUEST,
                        "NOTIFICATION_TEMPLATE_VARIABLE_MISSING",
                        "required template variable is missing: " + definition.variableName()
                );
            }
            if (value != null) {
                filtered.put(definition.variableName(), value);
            }
        }
        return Map.copyOf(filtered);
    }

    private Map<String, String> validateTemplateTestVariables(
            MessageTemplate template,
            Map<String, String> variables
    ) {
        Map<String, TemplateVariableDefinition> definitions = templateSchemaParser.parse(template.variablesSchema());
        Map<String, String> source = variables == null ? Map.of() : variables;
        for (String variableName : source.keySet()) {
            if (!definitions.containsKey(variableName)) {
                throw templateTestError(
                        "NOTIFICATION_TEMPLATE_TEST_VARIABLE_UNKNOWN",
                        "unknown template variable: " + variableName
                );
            }
        }
        Map<String, String> validated = new LinkedHashMap<>();
        for (TemplateVariableDefinition definition : definitions.values()) {
            String value = source.get(definition.variableName());
            if (definition.required() && (value == null || value.isBlank())) {
                throw new NotificationException(
                        ErrorType.BAD_REQUEST,
                        "NOTIFICATION_TEMPLATE_VARIABLE_MISSING",
                        "required template variable is missing: " + definition.variableName()
                );
            }
            if (value != null) {
                validated.put(definition.variableName(), normalizeTemplateTestVariable(definition, value));
            }
        }
        return Map.copyOf(validated);
    }

    private static String normalizeTemplateTestVariable(
            TemplateVariableDefinition definition,
            String value
    ) {
        try {
            return switch (definition.fieldType()) {
                case STRING, ENUM -> value;
                case LONG_ID -> Long.toString(Long.parseLong(value));
                case DECIMAL -> new BigDecimal(value).toPlainString();
                case BOOLEAN -> {
                    if (!value.equalsIgnoreCase("true") && !value.equalsIgnoreCase("false")) {
                        throw new IllegalArgumentException("not a boolean literal");
                    }
                    yield Boolean.toString(Boolean.parseBoolean(value));
                }
                case DATE -> LocalDate.parse(value).toString();
                case DATETIME -> OffsetDateTime.parse(value).toString();
            };
        } catch (RuntimeException exception) {
            throw templateTestError(
                    "NOTIFICATION_TEMPLATE_TEST_VARIABLE_TYPE_INVALID",
                    "template variable has invalid type: " + definition.variableName()
            );
        }
    }

    private MessageRequest requestOf(SecurityContext context, Long requestId) {
        return repository.findRequestById(context.tenantId(), context.appId(), requestId)
                .orElseThrow(() -> notFound("message request not found: " + requestId));
    }

    private Map<Long, MessageRequest> deliveryRequests(SecurityContext context, List<MessageDelivery> deliveries) {
        if (deliveries.isEmpty()) return Map.of();
        var ids = deliveries.stream().map(MessageDelivery::requestId).distinct().toList();
        return repository.findRequestsByIds(context.tenantId(), context.appId(), ids).stream()
                .collect(Collectors.toMap(MessageRequest::id, Function.identity()));
    }

    private MessageDeliveryListItem deliveryView(SecurityContext context, MessageDelivery delivery) {
        MessageRequest request = requestOf(context, delivery.requestId());
        return new MessageDeliveryListItem(redactedDeliveryView(delivery), request.messageType(),
                delivery.channel()==MessageChannel.HTTP_CALLBACK?dispatchPort.httpJobId(context,delivery.id()):null);
    }

    private String inboxActionPayload(SecurityContext context, MessageDelivery delivery, MessageRequest request) {
        try {
            MessageTemplate template = repository.findRuntimeTemplateById(
                    context.appId(),
                    context.tenantId(),
                    delivery.templateId()
            ).orElse(null);
            if (template == null) {
                return "{}";
            }
            Map<String, Object> configPayload = JSON.readValue(template.configPayload(), JSON_OBJECT);
            if (!(configPayload.get("actionPayload") instanceof Map<?, ?> configuredActionPayload)) {
                return "{}";
            }
            Map<String, Object> actionPayload = new LinkedHashMap<>();
            configuredActionPayload.forEach((key, value) -> {
                if (key instanceof String actionKey) {
                    actionPayload.put(actionKey, value);
                }
            });
            actionPayload.remove("id");
            String idParam = actionPayload.get("idParam") instanceof String value && !value.isBlank() ? value : null;
            if (idParam != null && actionPayload.get("path") instanceof String path) {
                actionPayload.put("path", withoutActionId(path, idParam));
            }
            if (actionPayload.get("idField") instanceof String idField && !idField.isBlank()) {
                Object id = JSON.readValue(request.variableSnapshot(), JSON_OBJECT).get(idField);
                if (id != null && !id.toString().isBlank()) {
                    String resolvedId = id.toString();
                    actionPayload.put("id", resolvedId);
                    if (actionPayload.get("path") instanceof String path && idParam != null) {
                        actionPayload.put("path", withActionId(path, idParam, resolvedId));
                    }
                }
            }
            return JSON.writeValueAsString(actionPayload);
        } catch (JacksonException exception) {
            return "{}";
        }
    }

    private static String withActionId(String path, String idParam, String id) {
        return replaceActionId(path, idParam, id);
    }

    private static String withoutActionId(String path, String idParam) {
        return replaceActionId(path, idParam, null);
    }

    private static String replaceActionId(String path, String idParam, String id) {
        int fragmentIndex = path.indexOf('#');
        String fragment = fragmentIndex < 0 ? "" : path.substring(fragmentIndex);
        String route = fragmentIndex < 0 ? path : path.substring(0, fragmentIndex);
        String encodedName = URLEncoder.encode(idParam, StandardCharsets.UTF_8);
        String replacement = id == null ? null : encodedName + "=" + URLEncoder.encode(id, StandardCharsets.UTF_8);
        int queryIndex = route.indexOf('?');
        if (queryIndex < 0) {
            return replacement == null ? route + fragment : route + "?" + replacement + fragment;
        }
        String query = route.substring(queryIndex + 1);
        List<String> parameters = new ArrayList<>();
        boolean replaced = false;
        for (String parameter : query.split("&", -1)) {
            int separatorIndex = parameter.indexOf('=');
            String name = separatorIndex < 0 ? parameter : parameter.substring(0, separatorIndex);
            if (name.equals(idParam) || name.equals(encodedName)) {
                if (!replaced && replacement != null) {
                    parameters.add(replacement);
                    replaced = true;
                }
                continue;
            }
            if (!parameter.isEmpty()) {
                parameters.add(parameter);
            }
        }
        if (!replaced && replacement != null) {
            parameters.add(replacement);
        }
        String basePath = route.substring(0, queryIndex);
        return parameters.isEmpty() ? basePath + fragment : basePath + "?" + String.join("&", parameters) + fragment;
    }

    private io.saasforge.notification.domain.MessageType messageTypeFromBindings(
            SecurityContext context,
            List<TemplateBinding> bindings
    ) {
        if (bindings.isEmpty()) {
            return io.saasforge.notification.domain.MessageType.TRANSACTIONAL;
        }
        TemplateBinding binding = bindings.getFirst();
        return repository.findPublishedTemplate(
                        context.appId(),
                        context.tenantId(),
                        binding.templateCode(),
                        binding.channel()
                )
                .map(MessageTemplate::messageType)
                .orElse(io.saasforge.notification.domain.MessageType.TRANSACTIONAL);
    }

    private static SecurityContext requireContext(SecurityContext context) {
        return Objects.requireNonNull(context, "context must not be null");
    }

    private static void requireTemplatePermission(SecurityContext context, String permission) {
        configurationActorId(context);
        if (context.authMethod() != io.saasforge.security.AuthenticationMethod.BEARER || !context.hasPermission(permission)
                || !context.hasDataScope("notification:message", io.saasforge.security.DataScopeType.ALL)) {
            throw new NotificationException(ErrorType.FORBIDDEN, "NOTIFICATION_PERMISSION_DENIED", "Template permission denied");
        }
    }

    private static Long configurationActorId(SecurityContext context) {
        if (context.actor().actorType() != PrincipalType.SYS_USER) {
            throw new NotificationException(ErrorType.FORBIDDEN, "NOTIFICATION_CONFIG_ACTOR_DENIED",
                    "notification configuration requires a registered system user");
        }
        return context.actor().actorId();
    }

    private static String actorId(SecurityContext context) {
        Long principalId = context.actor().actorId();
        if (principalId != null) {
            return principalId.toString();
        }
        return null;
    }

    private static String actorType(SecurityContext context) {
        return context.actor().actorType().name();
    }

    private static RecipientType recipientType(SecurityContext context) {
        PrincipalType principalType = context.actor().actorType();
        if (principalType == PrincipalType.CUSTOMER) {
            return RecipientType.CUSTOMER;
        }
        return RecipientType.SYS_USER;
    }

    private static NotificationException notFound(String message) {
        return new NotificationException(ErrorType.NOT_FOUND, "NOTIFICATION_NOT_FOUND", message);
    }

    private static int normalizeEventRulePriority(Integer priority) {
        int value = priority == null ? 0 : priority;
        if (value < 0) {
            throw new NotificationException(
                    ErrorType.BAD_REQUEST,
                    "NOTIFICATION_RULE_PRIORITY_INVALID",
                    "rule priority must be greater than or equal to 0"
            );
        }
        return value;
    }

    private static List<MessageChannel> selectedTemplateTestChannels(
            MessageTemplate template,
            MessageChannel selectedChannel
    ) {
        if (selectedChannel == null) {
            return template.channels();
        }
        if (!template.supportsChannel(selectedChannel)) {
            throw templateTestError(
                    "NOTIFICATION_TEMPLATE_TEST_CHANNEL_NOT_SUPPORTED",
                    "selected channel is not supported by template: " + selectedChannel
            );
        }
        return List.of(selectedChannel);
    }

    private MessageTemplateTestResult.RenderedTemplatePreview renderTemplateTestPreview(
            SecurityContext original,
            MessageTemplate template,
            MessageChannel channel,
            Map<String, String> variables
    ) {
        RenderedMessage rendered = renderer.render(template, variables);
        if (channel == MessageChannel.EMAIL) {
            ResolvedEmailTemplateInputs emailInputs = emailTemplateInputResolver.resolve(
                    new io.saasforge.notification.port.EmailAttachmentAccess.Preview(original),
                    template,
                    providerCodeFor(channel),
                    variables,
                    rendered
            );
            EmailChannelPayloadSnapshot payload = new EmailChannelPayloadCodec().decode(
                    emailInputs.channelPayloadSnapshot()
            );
            return new MessageTemplateTestResult.RenderedTemplatePreview(
                    channel,
                    payload.contentType() == EmailContentType.TEXT
                            ? MessageContentFormat.PLAIN_TEXT
                            : MessageContentFormat.HTML,
                    emailInputs.subject(),
                    emailInputs.body(),
                    payload.signatureMode().name(),
                    payload.inlineImages().stream()
                            .map(image -> new MessageTemplateTestResult.EmailInlineImageSummary(
                                    image.cid(),
                                    image.filename(),
                                    image.contentType(),
                                    image.sizeBytes()
                            ))
                            .toList(),
                    payload.attachments().stream()
                            .map(attachment -> new MessageTemplateTestResult.EmailAttachmentSummary(
                                    firstNonBlank(
                                            attachment.filename(),
                                            firstNonBlank(attachment.fileCode(), "未命名附件")
                                    ),
                                    attachment.contentType(),
                                    attachment.sizeBytes(),
                                    attachment.resolutionStatus(),
                                    attachment.errorCode()
                            ))
                            .toList()
            );
        }
        return new MessageTemplateTestResult.RenderedTemplatePreview(
                channel,
                template.contentFormat(),
                rendered.subject(),
                rendered.body(),
                null,
                List.of(),
                List.of()
        );
    }

    private static NotificationException templateTestError(String code, String message) {
        return new NotificationException(ErrorType.BAD_REQUEST, code, message);
    }

    private static boolean isDispatchableFailure(MessageDelivery delivery) {
        return delivery.status() == MessageDeliveryStatus.FAILED
                || delivery.status() == MessageDeliveryStatus.RETRYING;
    }

    private static String validationField(String errorCode) {
        if (errorCode == null || errorCode.isBlank()) {
            return "rule";
        }
        if (errorCode.contains("TEMPLATE")) {
            return "templateBindings";
        }
        if (errorCode.contains("RECIPIENT")) {
            return "recipientStrategies";
        }
        if (errorCode.contains("TRIGGER")) {
            return "trigger";
        }
        if (errorCode.contains("CONTEXT")) {
            return "contextEnrichments";
        }
        return "rule";
    }

    private List<MessageEventRuleTestResult.RenderedBindingPreview> renderBindingPreviews(
            SecurityContext context,
            List<TemplateBinding> bindings,
            Map<String, String> variables
    ) {
        List<MessageEventRuleTestResult.RenderedBindingPreview> previews = new ArrayList<>();
        for (TemplateBinding binding : bindings) {
            MessageTemplate template = repository.findPublishedTemplate(
                            context.appId(),
                            context.tenantId(),
                            binding.templateCode(),
                            binding.channel()
                    )
                    .orElseThrow(() -> notFound("published template not found: " + binding.templateCode()));
            Map<String, String> templateVariables = filterTemplateVariables(template, variables, true);
            RenderedMessage rendered = renderer.render(template, templateVariables);
            previews.add(new MessageEventRuleTestResult.RenderedBindingPreview(
                    binding.channel(),
                    template.templateCode(),
                    template.version(),
                    template.contentFormat(),
                    rendered.subject(),
                    rendered.body()
            ));
        }
        return List.copyOf(previews);
    }

    private List<MessageEventRuleTestResult.RecipientStrategyDiagnostic> diagnoseRecipientStrategies(
            SecurityContext context,
            MessageTriggerKey triggerKey,
            String bizType,
            String bizId,
            Map<String, String> variables,
            List<TemplateBinding> bindings,
            List<RecipientStrategyBinding> strategyBindings
    ) {
        List<MessageChannel> templateChannels = bindings.stream().map(TemplateBinding::channel).toList();
        List<RecipientStrategyResolution> resolutions = recipientStrategyCatalog.resolve(
                new ResolveMessageRecipientsCommand(
                        context,
                        DEBUG_TRIGGER_ID,
                        triggerKey,
                        bizType,
                        bizId,
                        variables,
                        templateChannels,
                        Map.of()
                ),
                strategyBindings,
                templateChannels
        );
        List<MessageEventRuleTestResult.RecipientStrategyDiagnostic> diagnostics = new ArrayList<>();
        for (int index = 0; index < strategyBindings.size(); index++) {
            RecipientStrategyBinding binding = strategyBindings.get(index);
            RecipientStrategyResolution resolution = index < resolutions.size() ? resolutions.get(index) : null;
            if (resolution == null) {
                diagnostics.add(new MessageEventRuleTestResult.RecipientStrategyDiagnostic(
                        binding.strategyType(),
                        "MISSING",
                        0,
                        "recipient strategy resolution missing"
                ));
                continue;
            }
            String detail = switch (resolution.summary().status()) {
                case RESOLVED -> "resolved " + resolution.summary().resolvedCount() + " recipient(s)";
                case EMPTY -> "干跑未解析到收件人（如验证码策略需要真实 challengeId）";
                case FAILED, INVALID_CONFIG -> resolution.summary().errorMessage() == null
                        ? resolution.summary().errorCode()
                        : resolution.summary().errorCode() + ": " + resolution.summary().errorMessage();
                case SKIPPED -> "skipped for current template channels";
            };
            diagnostics.add(new MessageEventRuleTestResult.RecipientStrategyDiagnostic(
                    binding.strategyType(),
                    resolution.summary().status().name(),
                    resolution.summary().resolvedCount(),
                    detail
            ));
        }
        return List.copyOf(diagnostics);
    }

    private static List<TemplateBinding> selectedLiveBindings(
            List<TemplateBinding> bindings,
            MessageChannel testChannel
    ) {
        if (testChannel == null) {
            throw testError(
                    "NOTIFICATION_RULE_TEST_CHANNEL_REQUIRED",
                    "testChannel is required for live send"
            );
        }
        List<TemplateBinding> selected = bindings.stream()
                .filter(binding -> binding.channel() == testChannel)
                .toList();
        if (selected.size() != 1) {
            throw testError(
                    "NOTIFICATION_RULE_TEST_CHANNEL_NOT_BOUND",
                    "selected channel must have exactly one template binding: " + testChannel
            );
        }
        return selected;
    }

    private static NotificationException testError(String code, String message) {
        return new NotificationException(ErrorType.BAD_REQUEST, code, message);
    }

    private boolean httpTestAccepted(SecurityContext context, List<MessageDelivery> deliveries) {
        return !deliveries.isEmpty() && deliveries.stream().allMatch(delivery ->
                delivery.channel() == MessageChannel.HTTP_CALLBACK
                        && (delivery.status() == MessageDeliveryStatus.PENDING
                                || delivery.status() == MessageDeliveryStatus.SENDING
                                || delivery.status() == MessageDeliveryStatus.RETRYING)
                        && dispatchPort.httpJobId(context, delivery.id()) != null);
    }

    private static String liveSendMessage(
            List<MessageDelivery> deliveries,
            MessageChannel channel,
            String targetDescription,
            boolean accepted
    ) {
        if (deliveries == null || deliveries.isEmpty()) {
            return "已创建测试发送请求，但未生成投递（收件人临时覆盖为 " + targetDescription + "）";
        }
        MessageDelivery first = deliveries.getFirst();
        if (first.status() == MessageDeliveryStatus.SUPPRESSED) {
            return "测试请求已创建，但投递被抑制（"
                    + (first.providerErrorCode() == null ? "SUPPRESSED" : first.providerErrorCode())
                    + "），目标不会收到通知。收件人：" + targetDescription;
        }
        if (first.status() == MessageDeliveryStatus.FAILED
                || first.status() == MessageDeliveryStatus.RETRYING) {
            String detail = first.providerErrorCode() == null
                    ? first.status().name()
                    : first.providerErrorCode();
            return channel + " 通道已调用但失败：" + detail + "。收件人：" + targetDescription;
        }
        if (first.status() == MessageDeliveryStatus.SENT || first.status() == MessageDeliveryStatus.DELIVERED) {
            String provider = first.providerCode() == null ? "unknown" : first.providerCode();
            if (provider.startsWith("local-")) {
                return "投递成功，但通道为 " + provider + "（本地模拟）。收件人：" + targetDescription;
            }
            return "投递成功（通道=" + provider + "），收件人：" + targetDescription;
        }
        if (accepted) {
            return "HTTP 回调已受理并提交异步任务，请查看投递详情确认结果。收件人：" + targetDescription;
        }
        return "测试请求已处理，当前投递状态=" + first.status() + "，收件人：" + targetDescription;
    }

    private static String firstNonBlank(String primary, String fallback) {
        if (primary != null && !primary.isBlank()) {
            return primary.trim();
        }
        if (fallback != null && !fallback.isBlank()) {
            return fallback;
        }
        return null;
    }

    private static String normalizeIdempotencyKey(
            MessageRequestSource source,
            String idempotencyKey,
            Long requestId
    ) {
        if (idempotencyKey != null && !idempotencyKey.isBlank()) {
            return idempotencyKey;
        }
        return source.name().toLowerCase() + ":" + requestId;
    }

    private static String triggerIdempotencyKey(CreateNotificationFromTriggerCommand command) {
        if (command.idempotencyKey() != null) {
            return command.idempotencyKey();
        }
        return command.triggerKey().code() + ":" + command.triggerId();
    }

    private Map<String, String> enrichVariables(
            SecurityContext context,
            String triggerId,
            MessageTriggerKey triggerKey,
            String bizType,
            String bizId,
            Map<String, String> variables,
            List<NotificationContextEnrichmentBinding> contextEnrichments
    ) {
        return contextEnricherCatalog.enrich(
                context,
                triggerId,
                triggerKey,
                bizType,
                bizId,
                variables,
                contextEnrichments
        );
    }

    private static String mapToJson(Object values) {
        if (values == null) {
            return "{}";
        }
        if (values instanceof Map<?, ?> map && map.isEmpty()) {
            return "{}";
        }
        if (values instanceof List<?> list && list.isEmpty()) {
            return "[]";
        }
        try {
            return JSON.writeValueAsString(values);
        } catch (JacksonException ex) {
            throw new IllegalArgumentException("failed to serialize message JSON payload", ex);
        }
    }

    private static Map<String, Object> linkedMapOf(Object... values) {
        if (values.length % 2 != 0) {
            throw new IllegalArgumentException("linkedMapOf requires key/value pairs");
        }
        Map<String, Object> result = new LinkedHashMap<>();
        for (int i = 0; i < values.length; i += 2) {
            result.put(String.valueOf(values[i]), values[i + 1]);
        }
        return result;
    }

    private record RequestCreation(MessageRequestResult result, boolean duplicate) {
    }
}
