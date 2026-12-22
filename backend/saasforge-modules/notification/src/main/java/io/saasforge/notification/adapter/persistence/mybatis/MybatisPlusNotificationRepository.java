package io.saasforge.notification.adapter.persistence.mybatis;

import io.saasforge.notification.domain.NotificationDeliveryRecoveryReference;

import io.saasforge.metadata.MetadataScope;


import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import io.saasforge.common.persistence.mybatis.MybatisPlusRepositorySupport;
import io.saasforge.notification.adapter.MessageTemplateListAggregator;
import io.saasforge.notification.domain.InboxMessage;
import io.saasforge.notification.domain.MessageChannel;
import io.saasforge.notification.domain.MessageChannelAccount;
import io.saasforge.notification.domain.MessageChannelAccountStatus;
import io.saasforge.notification.domain.MessageDelivery;
import io.saasforge.notification.domain.MessageDeliveryStatus;
import io.saasforge.notification.domain.MessageEventRule;
import io.saasforge.notification.domain.MessageEventRuleStatus;
import io.saasforge.notification.domain.MessageRequest;
import io.saasforge.notification.domain.MessageTemplate;
import java.util.function.Supplier;
import io.saasforge.cache.adapter.metadata.NativeMetadataContentCache;
import io.saasforge.cache.core.CacheDataScope;
import io.saasforge.notification.domain.MessageTemplateStatus;
import io.saasforge.notification.domain.MessageTriggerKey;
import io.saasforge.notification.domain.MessageTriggerKind;
import io.saasforge.notification.domain.MessageType;
import io.saasforge.notification.domain.RecipientType;
import io.saasforge.notification.port.NotificationRepository;

import java.time.Instant;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

public class MybatisPlusNotificationRepository implements NotificationRepository {
    @Override
    public List<NotificationDeliveryRecoveryReference> findDeliveryRecoveryCandidates(
            Long afterDeliveryId, int limit) {
        return deliveryMapper.findDeliveryRecoveryCandidates(afterDeliveryId, Math.min(limit, 100));
    }
    @Override
    public Optional<TemplateIdentity> findTemplateIdentity(Long appId, Long templateId) {
        if (appId == null || appId <= 0 || templateId == null || templateId <= 0)
            throw new IllegalArgumentException("Exact App and template id required");
        return Optional.ofNullable(templateMapper.selectIdentity(appId, templateId))
                .map(row -> new TemplateIdentity(new io.saasforge.metadata.installation.NativeMetadataOwner(
                        row.tenantId == null ? MetadataScope.APP : MetadataScope.TENANT, row.appId, row.tenantId), row.templateCode));
    }

    @Override public List<MessageTemplate> pageExactTemplates(Long appId, Long ownerTenantId, String code, int offset, int limit) {
        if (offset < 0 || limit < 1 || limit > 100) throw new IllegalArgumentException("Invalid history page");
        return templateMapper.selectList(exactTemplateQuery(appId, ownerTenantId, code).orderByDesc("version", "id")
                .last("limit " + limit + " offset " + offset)).stream().map(converter::toTemplateDomain).toList();
    }
    @Override public long countExactTemplates(Long appId, Long ownerTenantId, String code) {
        return templateMapper.selectCount(exactTemplateQuery(appId, ownerTenantId, code));
    }
    @Override public Optional<MessageTemplate> findExactTemplate(Long appId, Long ownerTenantId, String code, Long id) {
        if (id == null || id <= 0) throw new IllegalArgumentException("Positive template id required");
        return Optional.ofNullable(templateMapper.selectOne(exactTemplateQuery(appId, ownerTenantId, code).eq("id", id)))
                .map(converter::toTemplateDomain);
    }
    @Override public Optional<MessageTemplate> findExactLatestTemplate(Long appId, Long ownerTenantId, String code) {
        return Optional.ofNullable(templateMapper.selectOne(exactTemplateQuery(appId, ownerTenantId, code)
                .orderByDesc("version", "id").last("limit 1"))).map(converter::toTemplateDomain);
    }
    @Override public Optional<MessageTemplate> findExactPublishedTemplate(Long appId, Long ownerTenantId, String code, MessageChannel channel) {
        Objects.requireNonNull(channel, "channel");
        return Optional.ofNullable(templateMapper.selectOne(exactTemplateQuery(appId, ownerTenantId, code)
                .eq("status", "PUBLISHED").apply("channels @> {0}::jsonb", jsonArrayOf(channel))
                .orderByDesc("version", "id").last("limit 1"))).map(converter::toTemplateDomain);
    }
    private static QueryWrapper<MessageTemplateEntity> exactTemplateQuery(Long appId, Long ownerTenantId, String code) {
        if (appId == null || appId <= 0 || ownerTenantId != null && ownerTenantId <= 0 || code == null || code.isBlank()) {
            throw new IllegalArgumentException("Exact template owner and code required");
        }
        var query = Wrappers.<MessageTemplateEntity>query().eq("app_id", appId).eq("template_code", code);
        if (ownerTenantId == null) query.isNull("tenant_id"); else query.eq("tenant_id", ownerTenantId);
        return query;
    }
    @Override public List<io.saasforge.notification.domain.MessageTemplatePublicationState.Row> findExactTemplateRows(Long appId, Long ownerTenantId, String code) {
        return templateMapper.selectList(exactTemplateQuery(appId, ownerTenantId, code).select("id", "version", "version_no", "status")
                .orderByAsc("version", "id")).stream().map(value -> new io.saasforge.notification.domain.MessageTemplatePublicationState.Row(
                        value.id, value.version, value.versionNo, MessageTemplateStatus.valueOf(value.status))).toList();
    }
    @Override public void lockExactTemplateRows(Long appId, Long ownerTenantId, String code) {
        io.saasforge.metadatachange.application.MetadataWriteTransaction.requireWriteTransaction();
        templateMapper.selectList(exactTemplateQuery(appId, ownerTenantId, code).select("id").orderByAsc("id").last("FOR UPDATE"));
    }
    @Override public void insertInstalledTemplatePublication(MessageTemplate published) {
        io.saasforge.metadatachange.application.MetadataWriteTransaction.requireWriteTransaction();
        if (published.status() != MessageTemplateStatus.PUBLISHED || published.versionNo() != 0
                || !published.createdBy().equals(published.updatedBy()) || !published.createdBy().equals(published.publishedBy())
                || !published.createdAt().equals(published.updatedAt()) || !published.createdAt().equals(published.publishedAt())
                || templateMapper.insert(converter.toTemplateEntity(published)) != 1)
            throw new org.springframework.dao.OptimisticLockingFailureException("Invalid owned template publication");
    }


    private final NativeMetadataContentCache contentCache;
    private final MessageTemplateMapper templateMapper;
    private final MessageEventRuleMapper eventRuleMapper;
    private final MessageRequestMapper requestMapper;
    private final MessageDeliveryMapper deliveryMapper;
    private final InboxMessageMapper inboxMapper;
    private final MessageChannelAccountMapper channelAccountMapper;
    private final NotificationEntityConverter converter;

    public MybatisPlusNotificationRepository(
            MessageTemplateMapper templateMapper,
            MessageEventRuleMapper eventRuleMapper,
            MessageRequestMapper requestMapper,
            MessageDeliveryMapper deliveryMapper,
            InboxMessageMapper inboxMapper,
            MessageChannelAccountMapper channelAccountMapper
    ) {
        this(
                templateMapper,
                eventRuleMapper,
                requestMapper,
                deliveryMapper,
                inboxMapper,
                channelAccountMapper,
                new NotificationEntityConverter()
        );
    }

    public MybatisPlusNotificationRepository(
            MessageTemplateMapper templateMapper,
            MessageEventRuleMapper eventRuleMapper,
            MessageRequestMapper requestMapper,
            MessageDeliveryMapper deliveryMapper,
            InboxMessageMapper inboxMapper,
            MessageChannelAccountMapper channelAccountMapper,
            NotificationEntityConverter converter
    ) {
        this(templateMapper, eventRuleMapper, requestMapper, deliveryMapper, inboxMapper, channelAccountMapper, converter, null);
    }

    public MybatisPlusNotificationRepository(MessageTemplateMapper templateMapper, MessageEventRuleMapper eventRuleMapper,
            MessageRequestMapper requestMapper, MessageDeliveryMapper deliveryMapper, InboxMessageMapper inboxMapper,
            MessageChannelAccountMapper channelAccountMapper, NotificationEntityConverter converter, NativeMetadataContentCache contentCache) {
        this.contentCache = contentCache;
        this.templateMapper = Objects.requireNonNull(templateMapper, "templateMapper must not be null");
        this.eventRuleMapper = Objects.requireNonNull(eventRuleMapper, "eventRuleMapper must not be null");
        this.requestMapper = Objects.requireNonNull(requestMapper, "requestMapper must not be null");
        this.deliveryMapper = Objects.requireNonNull(deliveryMapper, "deliveryMapper must not be null");
        this.inboxMapper = Objects.requireNonNull(inboxMapper, "inboxMapper must not be null");
        this.channelAccountMapper = Objects.requireNonNull(channelAccountMapper, "channelAccountMapper must not be null");
        this.converter = Objects.requireNonNull(converter, "converter must not be null");
    }

    @Override
    public void saveTemplate(MessageTemplate template) {
        Objects.requireNonNull(template, "template");
        var entity = converter.toTemplateEntity(template);
        if (template.versionNo() == 0) {
            if (template.status() != MessageTemplateStatus.DRAFT || !template.createdBy().equals(template.updatedBy())
                    || !template.createdAt().equals(template.updatedAt()) || templateMapper.insert(entity) != 1) {
                throw new org.springframework.dao.OptimisticLockingFailureException("Template creation conflict");
            }
            return;
        }
        var previous = findExactTemplate(template.appId(), template.tenantId(), template.templateCode(), template.id())
                .orElseThrow(() -> new org.springframework.dao.OptimisticLockingFailureException("Template scope or identity changed"));
        if (previous.versionNo() != template.versionNo() - 1 || !previous.version().equals(template.version())
                || !previous.createdBy().equals(template.createdBy()) || !previous.createdAt().equals(template.createdAt())) {
            throw new org.springframework.dao.OptimisticLockingFailureException("Template version or creation audit changed");
        }
        boolean publishing = previous.status() == MessageTemplateStatus.DRAFT && template.status() == MessageTemplateStatus.PUBLISHED;
        if (publishing && (!template.publishedBy().equals(template.updatedBy()) || !template.publishedAt().equals(template.updatedAt()))
                || (!publishing && (!Objects.equals(previous.publishedBy(), template.publishedBy())
                || !Objects.equals(previous.publishedAt(), template.publishedAt())))
                || previous.status() == MessageTemplateStatus.ARCHIVED
                || previous.status() == MessageTemplateStatus.PUBLISHED && template.status() != MessageTemplateStatus.ARCHIVED
                || previous.status() != MessageTemplateStatus.DRAFT && !sameTemplateContent(previous, template)) {
            throw new IllegalArgumentException("Published content and publication facts are immutable");
        }
        var update = new com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper<MessageTemplateEntity>()
                .eq("id", template.id()).eq("app_id", template.appId()).eq("template_code", template.templateCode())
                .eq("version", template.version()).eq("version_no", template.versionNo() - 1)
                .eq("created_by", template.createdBy()).eq("created_at", template.createdAt()).eq("status", previous.status().name());
        if (template.tenantId() == null) update.isNull("tenant_id"); else update.eq("tenant_id", template.tenantId());
        update.set("template_name", entity.templateName).set("channels", entity.channels, "typeHandler=io.saasforge.common.persistence.mybatis.JsonbStringTypeHandler")
                .set("message_type", entity.messageType).set("content_format", entity.contentFormat).set("language_tag", entity.languageTag)
                .set("subject_template", entity.subjectTemplate).set("body_template", entity.bodyTemplate).set("provider_template_id", entity.providerTemplateId)
                .set("variables_schema", entity.variablesSchema, "typeHandler=io.saasforge.common.persistence.mybatis.JsonbStringTypeHandler")
                .set("config_payload", entity.configPayload, "typeHandler=io.saasforge.common.persistence.mybatis.JsonbStringTypeHandler")
                .set("status", entity.status).set("published_at", entity.publishedAt).set("published_by", entity.publishedBy)
                .set("updated_by", entity.updatedBy).set("updated_at", entity.updatedAt).set("version_no", entity.versionNo);
        if (templateMapper.update(null, update) != 1) {
            throw new org.springframework.dao.OptimisticLockingFailureException("Template was modified concurrently");
        }
    }

    private static boolean sameTemplateContent(MessageTemplate a, MessageTemplate b) {
        return Objects.equals(a.templateName(), b.templateName()) && a.channels().equals(b.channels())
                && a.messageType() == b.messageType() && a.contentFormat() == b.contentFormat()
                && a.languageTag().equals(b.languageTag()) && Objects.equals(a.subjectTemplate(), b.subjectTemplate())
                && a.bodyTemplate().equals(b.bodyTemplate()) && Objects.equals(a.providerTemplateId(), b.providerTemplateId())
                && a.variablesSchema().equals(b.variablesSchema()) && a.configPayload().equals(b.configPayload());
    }

    @Override
    public Optional<MessageTemplate> findTemplateById(Long appId, Long tenantId, Long templateId) {
        if (appId == null || templateId == null) {
            return Optional.empty();
        }
        return Optional.ofNullable(templateMapper.selectOne(Wrappers.<MessageTemplateEntity>query()
                        .eq("app_id", appId)
                        .eq(tenantId != null, "tenant_id", tenantId).isNull(tenantId == null, "tenant_id")
                        .eq("id", templateId)))
                .map(converter::toTemplateDomain);
    }

    @Override
    public Optional<MessageTemplate> findRuntimeTemplateById(Long appId, Long tenantId, Long templateId) {
        if (appId == null || tenantId == null || templateId == null) {
            return Optional.empty();
        }
        Supplier<QueryWrapper<MessageTemplateEntity>> query = () -> Wrappers.<MessageTemplateEntity>query()
                .eq("app_id", appId).and(wrapper -> wrapper.isNull("tenant_id").or().eq("tenant_id", tenantId)).eq("id", templateId);
        return readTemplate(appId, query);
    }

    @Override
    public Optional<MessageTemplate> findPublishedTemplate(
            Long appId,
            Long tenantId,
            String templateCode,
            MessageChannel channel
    ) {
        if (appId == null || tenantId == null || templateCode == null || channel == null) {
            return Optional.empty();
        }
        Supplier<QueryWrapper<MessageTemplateEntity>> query = () -> Wrappers.<MessageTemplateEntity>query().eq("app_id", appId)
                .and(wrapper -> wrapper.isNull("tenant_id").or().eq("tenant_id", tenantId))
                .eq("template_code", templateCode).apply("channels @> {0}::jsonb", jsonArrayOf(channel)).eq("status", "PUBLISHED");
        return readTemplate(appId, () -> query.get().last("ORDER BY (tenant_id IS NOT NULL) DESC, version DESC, id DESC LIMIT 1"));
    }

    private Optional<MessageTemplate> readTemplate(Long appId, Supplier<QueryWrapper<MessageTemplateEntity>> query) {
        var row = contentCache == null ? templateMapper.selectRuntimeRow(query.get()) : contentCache.read(
                NotificationRuntimeContents.TEMPLATE, CacheDataScope.app(appId),
                () -> templateMapper.selectRuntimeRow(query.get()),
                () -> templateMapper.selectRuntimeRow(query.get().select(MessageTemplateEntity.class,
                        field -> !NotificationRuntimeContents.TEMPLATE.columns().contains(field.getColumn()))),
                templateMapper::selectExactContent);
        return Optional.ofNullable(row).map(converter::toTemplateDomain);
    }

    @Override
    public List<MessageTemplate> findTemplates(
            Long appId,
            Long tenantId,
            String keyword,
            MessageChannel channel,
            MessageTemplateStatus status,
            int pageNo,
            int pageSize
    ) {
        if (appId == null) {
            return List.of();
        }
        return MessageTemplateListAggregator.page(
                loadOwnedTemplates(appId, tenantId),
                keyword,
                channel,
                status,
                pageNo,
                pageSize
        );
    }

    @Override
    public long countTemplates(
            Long appId,
            Long tenantId,
            String keyword,
            MessageChannel channel,
            MessageTemplateStatus status
    ) {
        if (appId == null) {
            return 0L;
        }
        return MessageTemplateListAggregator.count(loadOwnedTemplates(appId, tenantId), keyword, channel, status);
    }

    @Override
    public List<MessageTemplate> findTemplatesByCode(Long appId, Long tenantId, String templateCode) {
        if (appId == null || templateCode == null || templateCode.isBlank()) {
            return List.of();
        }
        return MessageTemplateListAggregator.effectiveVersions(loadOwnedTemplateVersions(
                        appId,
                        tenantId,
                        templateCode.trim()
                ));
    }

    @Override
    public Optional<Integer> findLivePublishedVersion(Long appId, Long tenantId, String templateCode) {
        if (appId == null || templateCode == null || templateCode.isBlank()) {
            return Optional.empty();
        }
        return MessageTemplateListAggregator.effectivePublishedVersions(loadOwnedTemplateVersions(
                        appId,
                        tenantId,
                        templateCode.trim()
                ))
                .stream()
                .map(MessageTemplate::version)
                .filter(Objects::nonNull)
                .max(Integer::compareTo);
    }

    @Override
    public Optional<Integer> findLatestVersion(Long appId, Long tenantId, String templateCode) {
        if (appId == null || templateCode == null || templateCode.isBlank()) {
            return Optional.empty();
        }
        return MessageTemplateListAggregator.effectiveVersions(loadOwnedTemplateVersions(
                        appId,
                        tenantId,
                        templateCode.trim()
                ))
                .stream()
                .map(MessageTemplate::version)
                .filter(Objects::nonNull)
                .max(Integer::compareTo);
    }

    @Override
    public int countTemplateVersions(Long appId, Long tenantId, String templateCode) {
        if (appId == null || templateCode == null || templateCode.isBlank()) {
            return 0;
        }
        return MessageTemplateListAggregator.effectiveVersions(loadOwnedTemplateVersions(
                        appId,
                        tenantId,
                        templateCode.trim()
                ))
                .size();
    }

    private List<MessageTemplate> loadOwnedTemplates(Long appId, Long tenantId) {
        return templateMapper.selectList(Wrappers.<MessageTemplateEntity>query()
                        .eq("app_id", appId)
                        .eq(tenantId != null, "tenant_id", tenantId).isNull(tenantId == null, "tenant_id"))
                .stream()
                .map(converter::toTemplateDomain)
                .toList();
    }

    private List<MessageTemplate> loadOwnedTemplateVersions(Long appId, Long tenantId, String templateCode) {
        return templateMapper.selectList(Wrappers.<MessageTemplateEntity>query()
                        .eq("app_id", appId)
                        .eq(tenantId != null, "tenant_id", tenantId).isNull(tenantId == null, "tenant_id")
                        .eq("template_code", templateCode)
                        .orderByDesc("version")
                        .orderByDesc("id"))
                .stream()
                .map(converter::toTemplateDomain)
                .toList();
    }

    @Override
    public void saveChannelAccount(MessageChannelAccount account) {
        MybatisPlusRepositorySupport.upsertById(channelAccountMapper, converter.toChannelAccountEntity(account));
    }

    @Override
    public Optional<MessageChannelAccount> findChannelAccountById(Long appId, Long tenantId, Long accountId) {
        if (appId == null || tenantId == null || accountId == null) {
            return Optional.empty();
        }
        return Optional.ofNullable(channelAccountMapper.selectOne(Wrappers.<MessageChannelAccountEntity>query()
                        .eq("app_id", appId)
                        .eq("tenant_id", tenantId)
                        .eq("id", accountId)))
                .map(converter::toChannelAccountDomain);
    }

    @Override
    public Optional<MessageChannelAccount> findChannelAccountByIdForUpdate(Long appId,Long tenantId,Long accountId) {
        if (!org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("HTTP_ACCOUNT_LOCK_TRANSACTION_REQUIRED");
        }
        if (appId==null || tenantId==null || accountId==null) return Optional.empty();
        return Optional.ofNullable(channelAccountMapper.selectOne(Wrappers.<MessageChannelAccountEntity>query()
                .eq("app_id",appId).eq("tenant_id",tenantId).eq("id",accountId).last("FOR UPDATE"))).map(converter::toChannelAccountDomain);
    }

    @Override
    public Optional<MessageChannelAccount> findChannelAccountByProviderCode(
            Long appId,
            Long tenantId,
            MessageChannel channel,
            String providerCode
    ) {
        if (appId == null || tenantId == null || channel == null || providerCode == null || providerCode.isBlank()) {
            return Optional.empty();
        }
        return Optional.ofNullable(channelAccountMapper.selectOne(Wrappers.<MessageChannelAccountEntity>query()
                        .eq("app_id", appId)
                        .eq("tenant_id", tenantId)
                        .eq("channel", channel.name())
                        .eq("provider_code", providerCode.trim())))
                .map(converter::toChannelAccountDomain);
    }

    @Override
    public Optional<MessageChannelAccount> findEnabledChannelAccount(
            Long appId,
            Long tenantId,
            MessageChannel channel,
            String providerCode
    ) {
        if (appId == null || tenantId == null || channel == null || providerCode == null || providerCode.isBlank()) {
            return Optional.empty();
        }
        return channelAccountMapper.selectList(Wrappers.<MessageChannelAccountEntity>query()
                        .eq("app_id", appId)
                        .eq("tenant_id", tenantId)
                        .eq("channel", channel.name())
                        .eq("provider_code", providerCode)
                        .eq("status", MessageChannelAccountStatus.ENABLED.name())
                        .orderByDesc("priority")
                        .orderByAsc("id"))
                .stream()
                .findFirst()
                .map(converter::toChannelAccountDomain);
    }

    @Override
    public Optional<MessageChannelAccount> findEnabledChannelAccountById(
            Long appId,
            Long tenantId,
            MessageChannel channel,
            Long accountId
    ) {
        if (appId == null || tenantId == null || channel == null || accountId == null) {
            return Optional.empty();
        }
        return Optional.ofNullable(channelAccountMapper.selectOne(Wrappers.<MessageChannelAccountEntity>query()
                        .eq("app_id", appId)
                        .eq("tenant_id", tenantId)
                        .eq("channel", channel.name())
                        .eq("id", accountId)
                        .eq("status", MessageChannelAccountStatus.ENABLED.name())))
                .map(converter::toChannelAccountDomain);
    }

    @Override
    public List<MessageChannelAccount> listEnabledChannelAccounts(
            Long appId,
            Long tenantId,
            MessageChannel channel,
            String keyword,
            int limit
    ) {
        if (appId == null || tenantId == null || channel == null || limit <= 0) {
            return List.of();
        }
        QueryWrapper<MessageChannelAccountEntity> query = Wrappers.<MessageChannelAccountEntity>query()
                .eq("app_id", appId)
                .eq("tenant_id", tenantId)
                .eq("channel", channel.name())
                .eq("status", MessageChannelAccountStatus.ENABLED.name());
        if (hasText(keyword)) {
            String normalizedKeyword = keyword.trim();
            query.and(wrapper -> wrapper
                    .like("provider_code", normalizedKeyword)
                    .or()
                    .like("account_name", normalizedKeyword));
        }
        query.orderByDesc("priority")
                .orderByAsc("id")
                .last("limit " + boundedLimit(limit));
        return channelAccountMapper.selectList(query)
                .stream()
                .map(converter::toChannelAccountDomain)
                .toList();
    }

    @Override
    public List<MessageChannelAccount> findChannelAccounts(
            Long appId,
            Long tenantId,
            MessageChannel channel,
            String keyword,
            MessageChannelAccountStatus status,
            int pageNo,
            int pageSize
    ) {
        if (appId == null || tenantId == null) {
            return List.of();
        }
        Page<MessageChannelAccountEntity> page = new Page<>(
                Math.max(1, pageNo),
                boundedLimit(pageSize),
                false
        );
        return channelAccountMapper.selectPage(
                        page,
                        channelAccountQuery(appId, tenantId, channel, keyword, status)
                                .orderByDesc("priority")
                                .orderByDesc("updated_at")
                                .orderByAsc("id")
                )
                .getRecords()
                .stream()
                .map(converter::toChannelAccountDomain)
                .toList();
    }

    @Override
    public long countChannelAccounts(
            Long appId,
            Long tenantId,
            MessageChannel channel,
            String keyword,
            MessageChannelAccountStatus status
    ) {
        if (appId == null || tenantId == null) {
            return 0L;
        }
        return channelAccountMapper.selectCount(channelAccountQuery(appId, tenantId, channel, keyword, status));
    }

    @Override
    public void saveEventRule(MessageEventRule rule) {
        MybatisPlusRepositorySupport.upsertById(eventRuleMapper, converter.toEventRuleEntity(rule));
    }

    @Override
    public Optional<MessageEventRule> findExactEventRule(Long appId, Long ownerTenantId, Long ruleId) {
        return Optional.ofNullable(eventRuleMapper.selectOne(exactRuleQuery(appId, ownerTenantId, ruleId))).map(converter::toEventRuleDomain);
    }

    @Override public Optional<MessageEventRule> findExactEventRuleByCode(Long appId, Long ownerTenantId, String ruleCode) {
        if (appId == null || appId <= 0 || ownerTenantId != null && ownerTenantId <= 0
                || ruleCode == null || ruleCode.isBlank() || ruleCode.length() > 100) throw new IllegalArgumentException("Exact event rule code and owner required");
        var query = Wrappers.<MessageEventRuleEntity>query().eq("app_id", appId).eq("rule_code", ruleCode);
        if (ownerTenantId == null) query.isNull("tenant_id"); else query.eq("tenant_id", ownerTenantId);
        return Optional.ofNullable(eventRuleMapper.selectOne(query)).map(converter::toEventRuleDomain);
    }

    @Override
    public Optional<MessageEventRule> lockExactEventRule(Long appId, Long ownerTenantId, Long ruleId) {
        io.saasforge.metadatachange.application.MetadataWriteTransaction.requireWriteTransaction();
        return Optional.ofNullable(eventRuleMapper.selectOne(exactRuleQuery(appId, ownerTenantId, ruleId).last("for update"))).map(converter::toEventRuleDomain);
    }

    private static QueryWrapper<MessageEventRuleEntity> exactRuleQuery(Long appId, Long tenantId, Long ruleId) {
        if (appId == null || appId <= 0 || ruleId == null || ruleId <= 0 || tenantId != null && tenantId <= 0) throw new IllegalArgumentException("Exact event rule identity required");
        var query = Wrappers.<MessageEventRuleEntity>query().eq("app_id", appId).eq("id", ruleId);
        if (tenantId == null) query.isNull("tenant_id"); else query.eq("tenant_id", tenantId);
        return query;
    }

    @Override public void verifyEventRuleStatusTransition(MessageEventRule before, MessageEventRule after, Long publishedRevisionId,
            io.saasforge.security.SecurityContext context, java.time.Instant at) {
        io.saasforge.metadatachange.application.MetadataWriteTransaction.requireWriteTransaction();
        if (context.actor().actorType() != io.saasforge.security.PrincipalType.SYS_USER
                || !Objects.equals(context.appId(), after.appId()) || !Objects.equals(context.actor().actorId(), after.updatedBy())
                || !Objects.equals(before.id(), after.id()) || !Objects.equals(before.appId(), after.appId())
                || !Objects.equals(before.tenantId(), after.tenantId()) || after.versionNo() != before.versionNo() + 1
                || before.status() == after.status() || !after.updatedAt().equals(at)
                || !eventRuleMapper.isPublishedStatusTarget(after.id(), after.appId(), after.tenantId(), publishedRevisionId,
                        after.status().name(), after.versionNo(), context.actor().actorId()))
            throw new IllegalArgumentException("Message event rule status action identity or publication mismatch");

    }

    @Override
    public Optional<MessageEventRule> findEventRuleById(Long appId, Long tenantId, Long ruleId) {
        if (appId == null || ruleId == null) {
            return Optional.empty();
        }
        return Optional.ofNullable(eventRuleMapper.selectOne(Wrappers.<MessageEventRuleEntity>query()
                        .eq("app_id", appId)
                        .eq(tenantId != null, "tenant_id", tenantId).isNull(tenantId == null, "tenant_id")
                        .eq("id", ruleId)))
                .map(converter::toEventRuleDomain);
    }

    @Override
    public List<MessageEventRule> findEventRules(
            Long appId,
            Long tenantId,
            String keyword,
            MessageEventRuleStatus status,
            int pageNo,
            int pageSize
    ) {
        if (appId == null) {
            return List.of();
        }
        if (pageNo < 1 || pageSize < 1 || pageSize > 100) throw new IllegalArgumentException("Invalid event rule page");
        long offset = (long) (pageNo - 1) * pageSize;
        return eventRuleMapper.pageEditable(appId, tenantId, keyword, status == null ? null : status.name(), offset, pageSize)
                .stream().map(converter::toEventRuleDomain).toList();
    }

    @Override
    public long countEventRules(Long appId, Long tenantId, String keyword, MessageEventRuleStatus status) {
        if (appId == null) return 0L;
        return eventRuleMapper.countEditable(appId, tenantId, keyword, status == null ? null : status.name());
    }

    @Override
    public List<MessageEventRule> findEnabledEventRules(Long appId, Long tenantId, MessageTriggerKey triggerKey) {
        if (appId == null || tenantId == null || triggerKey == null) {
            return List.of();
        }
        Supplier<QueryWrapper<MessageEventRuleEntity>> query = () -> {
            var selector = Wrappers.<MessageEventRuleEntity>query().eq("app_id", appId)
                    .and(wrapper -> wrapper.isNull("tenant_id").or().eq("tenant_id", tenantId))
                    .eq("trigger_kind", triggerKey.kind().name()).eq("trigger_code", triggerKey.code())
                    .eq("trigger_schema_version", triggerKey.schemaVersion());
            if (triggerKey.kind() == MessageTriggerKind.EVENT) selector.isNull("trigger_outcome");
            else selector.eq("trigger_outcome", triggerKey.outcome());
            return selector.in("status", MessageEventRuleStatus.ENABLED.name(), MessageEventRuleStatus.DISABLED.name())
                    .orderByDesc("priority");
        };
        var rows = contentCache == null ? effectiveRules(eventRuleMapper.selectRuntimeRows(query.get())) : contentCache.readAll(
                NotificationRuntimeContents.RULE, CacheDataScope.app(appId),
                () -> effectiveRules(eventRuleMapper.selectRuntimeRows(query.get())),
                () -> effectiveRules(eventRuleMapper.selectRuntimeRows(query.get().select(MessageEventRuleEntity.class,
                        field -> !NotificationRuntimeContents.RULE.columns().contains(field.getColumn())))),
                eventRuleMapper::selectExactContent);
        return rows.stream().map(converter::toEventRuleDomain).toList();
    }

    private static List<MessageEventRuleEntity> effectiveRules(List<MessageEventRuleEntity> rows) {
        Map<String, MessageEventRuleEntity> effective = new LinkedHashMap<>();
        rows.stream().sorted(Comparator.comparing((MessageEventRuleEntity row) -> row.tenantId != null)
                .thenComparing(row -> row.ruleCode)).forEach(row -> effective.put(row.ruleCode, row));
        return effective.values().stream().filter(row -> MessageEventRuleStatus.ENABLED.name().equals(row.status))
                .sorted(Comparator.comparing((MessageEventRuleEntity row) -> row.priority).reversed().thenComparing(row -> row.id)).toList();
    }

    @Override
    public void saveRequest(MessageRequest request) {
        MybatisPlusRepositorySupport.upsertById(requestMapper, converter.toRequestEntity(request));
    }

    @Override
    public boolean saveRequestIfAbsent(MessageRequest request) {
        return requestMapper.insertIfAbsent(converter.toRequestEntity(request)) == 1;
    }

    @Override
    public Optional<MessageRequest> findRequestById(Long tenantId, Long sourceAppId, Long requestId) {
        if (tenantId == null || sourceAppId == null || requestId == null) {
            return Optional.empty();
        }
        return Optional.ofNullable(requestMapper.selectOne(Wrappers.<MessageRequestEntity>query()
                        .eq("tenant_id", tenantId)
                        .eq("source_app_id", sourceAppId)
                        .eq("id", requestId)))
                .map(converter::toRequestDomain);
    }

    @Override
    public Optional<MessageRequest> findRequestByIdForRetention(Long tenantId, Long requestId) {
        if (tenantId == null || requestId == null) {
            return Optional.empty();
        }
        return Optional.ofNullable(requestMapper.selectOne(Wrappers.<MessageRequestEntity>query()
                        .eq("tenant_id", tenantId)
                        .eq("id", requestId)))
                .map(converter::toRequestDomain);
    }

    @Override
    public boolean lockRequestForDeliveryRecovery(Long tenantId, Long sourceAppId, Long requestId) {
        return requestMapper.lockRequestForDeliveryRecovery(tenantId, sourceAppId, requestId) != null;
    }

    @Override
    public Optional<MessageRequest> findRequestByIdempotencyKey(Long tenantId, Long sourceAppId, String idempotencyKey) {
        if (tenantId == null || sourceAppId == null || idempotencyKey == null || idempotencyKey.isBlank()) {
            return Optional.empty();
        }
        return Optional.ofNullable(requestMapper.selectOne(Wrappers.<MessageRequestEntity>query()
                        .eq("tenant_id", tenantId)
                        .eq("source_app_id", sourceAppId)
                        .eq("idempotency_key", idempotencyKey)))
                .map(converter::toRequestDomain);
    }

    @Override
    public List<MessageRequest> findRequestsByIds(Long tenantId, Long sourceAppId, List<Long> requestIds) {
        if (tenantId == null || sourceAppId == null || requestIds == null || requestIds.isEmpty()) {
            return List.of();
        }
        Collection<Long> ids = requestIds.stream().filter(Objects::nonNull).distinct().toList();
        if (ids.isEmpty()) {
            return List.of();
        }
        return requestMapper.selectList(Wrappers.<MessageRequestEntity>query()
                        .eq("tenant_id", tenantId)
                        .eq("source_app_id", sourceAppId)
                        .in("id", ids))
                .stream()
                .map(converter::toRequestDomain)
                .toList();
    }

    @Override
    public void saveDelivery(MessageDelivery delivery) {
        MybatisPlusRepositorySupport.upsertById(deliveryMapper, converter.toDeliveryEntity(delivery));
    }

    @Override
    public boolean compareAndSetDelivery(Long sourceAppId, Long expectedVersion, MessageDelivery delivery) {
        return deliveryMapper.compareAndSetDelivery(sourceAppId, expectedVersion,
                converter.toDeliveryEntity(delivery)) == 1;
    }

    @Override
    public boolean compareAndSetSecretDelivery(Long sourceAppId, Long expectedVersion, MessageDelivery delivery) {
        return deliveryMapper.compareAndSetSecretDelivery(sourceAppId, expectedVersion,
                converter.toDeliveryEntity(delivery)) == 1;
    }

    @Override
    public boolean compareAndSetDingTalkRetryOutcome(Long sourceAppId, Long expectedVersion,
            MessageDelivery delivery, boolean secret) {
        return deliveryMapper.compareAndSetDingTalkRetryOutcome(sourceAppId, expectedVersion,
                converter.toDeliveryEntity(delivery), secret) == 1;
    }

    @Override
    public Optional<Instant> dingTalkEffectAdmittedAt(Long tenantId, Long sourceAppId, Long deliveryId) {
        return Optional.ofNullable(deliveryMapper.dingTalkEffectAdmittedAt(tenantId, sourceAppId, deliveryId));
    }

    @Override
    public Optional<Instant> wrappedSmsEffectAdmittedAt(Long tenantId, Long sourceAppId, Long deliveryId) {
        return Optional.ofNullable(deliveryMapper.wrappedSmsEffectAdmittedAt(tenantId, sourceAppId, deliveryId));
    }

    @Override
    public boolean hasSmtpDataFence(Long tenantId, Long sourceAppId, Long deliveryId) {
        return deliveryMapper.hasSmtpDataFence(tenantId, sourceAppId, deliveryId);
    }

    @Override
    public Optional<MessageDelivery> findDeliveryById(Long tenantId, Long deliveryId) {
        if (tenantId == null || deliveryId == null) {
            return Optional.empty();
        }
        return Optional.ofNullable(deliveryMapper.selectOne(Wrappers.<MessageDeliveryEntity>query()
                        .eq("tenant_id", tenantId)
                        .eq("id", deliveryId)))
                .map(converter::toDeliveryDomain);
    }

    @Override
    public Optional<MessageDelivery> lockNativeSmsDeliveryForConfirmation(Long tenantId, Long sourceAppId,
            Long requestId, Long deliveryId) {
        return Optional.ofNullable(deliveryMapper.selectOne(Wrappers.<MessageDeliveryEntity>query()
                        .eq("tenant_id", Objects.requireNonNull(tenantId, "tenantId"))
                        .eq("request_id", Objects.requireNonNull(requestId, "requestId"))
                        .eq("id", Objects.requireNonNull(deliveryId, "deliveryId"))
                        .eq("channel", MessageChannel.SMS.name())
                        .isNull("wrapped_sms_effect_version")
                        .apply("""
                                exists (select 1 from message_request request
                                    where request.id=message_delivery.request_id and request.tenant_id=message_delivery.tenant_id
                                      and request.source_app_id={0})
                                """, Objects.requireNonNull(sourceAppId, "sourceAppId"))
                        .last("FOR UPDATE")))
                .map(converter::toDeliveryDomain);
    }

    @Override
    public Optional<MessageDelivery> findSendingEmailForAttachment(Long tenantId, Long sourceAppId,
            Long deliveryId, long deliveryVersion, boolean lock) {
        var query = Wrappers.<MessageDeliveryEntity>query()
                .eq("tenant_id", Objects.requireNonNull(tenantId, "tenantId"))
                .eq("id", Objects.requireNonNull(deliveryId, "deliveryId"))
                .eq("channel", MessageChannel.EMAIL.name())
                .eq("status", MessageDeliveryStatus.SENDING.name())
                .eq("version_no", deliveryVersion)
                .isNull("smtp_data_version")
                .apply("""
                        exists (select 1 from message_request request
                            where request.id=message_delivery.request_id and request.tenant_id=message_delivery.tenant_id
                              and request.source_app_id={0})
                        """, Objects.requireNonNull(sourceAppId, "sourceAppId"));
        if (lock) query.last("FOR UPDATE");
        return Optional.ofNullable(deliveryMapper.selectOne(query)).map(converter::toDeliveryDomain);
    }

    @Override
    public List<MessageDelivery> findDeliveriesByRequestId(Long tenantId, Long requestId) {
        if (tenantId == null || requestId == null) {
            return List.of();
        }
        return deliveryMapper.selectList(Wrappers.<MessageDeliveryEntity>query()
                        .eq("tenant_id", tenantId)
                        .eq("request_id", requestId)
                        .orderByAsc("created_at"))
                .stream()
                .map(converter::toDeliveryDomain)
                .toList();
    }

    @Override
    public List<MessageDelivery> findDeliveries(
            Long tenantId,
            Long sourceAppId,
            String keyword,
            MessageChannel channel,
            MessageType messageType,
            MessageDeliveryStatus status,
            Long requestId,
            int pageNo,
            int pageSize
    ) {
        if (tenantId == null || sourceAppId == null) {
            return List.of();
        }
        Page<MessageDeliveryEntity> page = new Page<>(pageNo, pageSize, false);
        QueryWrapper<MessageDeliveryEntity> query = deliveryQuery(
                        tenantId,
                        sourceAppId,
                        keyword,
                        channel,
                        messageType,
                        status,
                        requestId
                )
                .orderByDesc("created_at")
                .orderByDesc("id");
        return deliveryMapper.selectPage(page, query)
                .getRecords()
                .stream()
                .map(converter::toDeliveryDomain)
                .toList();
    }

    @Override
    public long countDeliveries(
            Long tenantId,
            Long sourceAppId,
            String keyword,
            MessageChannel channel,
            MessageType messageType,
            MessageDeliveryStatus status,
            Long requestId
    ) {
        if (tenantId == null || sourceAppId == null) {
            return 0L;
        }
        return deliveryMapper.selectCount(deliveryQuery(
                tenantId,
                sourceAppId,
                keyword,
                channel,
                messageType,
                status,
                requestId
        ));
    }

    @Override
    public List<MessageDelivery> findRecentDeliveries(
            Long tenantId,
            Long sourceAppId,
            MessageChannel channel,
            String templateCode,
            RecipientType recipientType,
            String recipientKey,
            Instant since
    ) {
        if (tenantId == null
                || sourceAppId == null
                || channel == null
                || templateCode == null
                || recipientType == null
                || recipientKey == null) {
            return List.of();
        }
        return deliveryMapper.selectList(Wrappers.<MessageDeliveryEntity>query()
                        .eq("tenant_id", tenantId)
                        .apply(
                                "exists (select 1 from message_request r where r.id = message_delivery.request_id"
                                        + " and r.tenant_id = {0} and r.source_app_id = {1})",
                                tenantId,
                                sourceAppId
                        )
                        .eq("channel", channel.name())
                        .eq("template_code", templateCode)
                        .eq("recipient_type", recipientType.name())
                        .and(wrapper -> wrapper.eq("recipient_id", recipientKey).or().eq("recipient_address_hash", recipientKey))
                        .ne("status", "SUPPRESSED")
                        .ge("created_at", since))
                .stream()
                .map(converter::toDeliveryDomain)
                .toList();
    }

    @Override
    public List<MessageDelivery> findDeliveriesByIds(Long tenantId, Long sourceAppId, List<Long> deliveryIds) {
        if (tenantId == null || sourceAppId == null || deliveryIds == null || deliveryIds.isEmpty()) {
            return List.of();
        }
        var query = deliveryQuery(tenantId, sourceAppId, null, null, null, null, null);
        return deliveryMapper.selectList(query.in("id", deliveryIds)).stream()
                .map(converter::toDeliveryDomain)
                .toList();
    }

    @Override
    public List<MessageDelivery> findDispatchableDeliveries(
            Long tenantId,
            Long sourceAppId,
            MessageDeliveryStatus status,
            MessageChannel channel,
            String templateCode,
            Instant createdFrom,
            Instant createdTo,
            int limit
    ) {
        if (tenantId == null || sourceAppId == null || limit <= 0) {
            return List.of();
        }
        var query = deliveryQuery(tenantId, sourceAppId, null, channel, null, status, null);
        if (status == null) {
            query.in("status", MessageDeliveryStatus.FAILED.name(), MessageDeliveryStatus.RETRYING.name());
        }
        if (templateCode != null && !templateCode.isBlank()) {
            query.eq("template_code", templateCode.trim());
        }
        if (createdFrom != null) {
            query.ge("created_at", createdFrom);
        }
        if (createdTo != null) {
            query.le("created_at", createdTo);
        }
        query.orderByDesc("created_at").orderByDesc("id").last("limit " + Math.max(1, Math.min(limit, 100)));
        return deliveryMapper.selectList(query)
                .stream()
                .map(converter::toDeliveryDomain)
                .toList();
    }

    @Override
    public Optional<MessageDelivery> findDeliveryByProviderMessageId(Long tenantId, String providerCode, String providerMessageId) {
        if (tenantId == null || providerCode == null || providerMessageId == null) {
            return Optional.empty();
        }
        return Optional.ofNullable(deliveryMapper.selectOne(Wrappers.<MessageDeliveryEntity>query()
                        .eq("tenant_id", tenantId)
                        .eq("provider_code", providerCode)
                        .eq("provider_message_id", providerMessageId)))
                .map(converter::toDeliveryDomain);
    }

    @Override
    public void saveInbox(InboxMessage inboxMessage) {
        MybatisPlusRepositorySupport.upsertById(inboxMapper, converter.toInboxEntity(inboxMessage));
    }

    @Override
    public boolean insertInboxIfAbsent(Long sourceAppId, Long requestId, Long expectedDeliveryVersion, InboxMessage inbox) {
        return inboxMapper.insertIfAbsent(sourceAppId, requestId, expectedDeliveryVersion,
                converter.toInboxEntity(inbox)) == 1;
    }

    @Override
    public Optional<InboxMessage> findInboxById(Long tenantId, Long inboxId) {
        if (tenantId == null || inboxId == null) {
            return Optional.empty();
        }
        return Optional.ofNullable(inboxMapper.selectOne(Wrappers.<InboxMessageEntity>query()
                        .eq("tenant_id", tenantId)
                        .eq("id", inboxId)))
                .map(converter::toInboxDomain);
    }

    @Override
    public List<InboxMessage> findInboxByRecipient(Long tenantId, RecipientType recipientType, String recipientId) {
        if (tenantId == null || recipientType == null || recipientId == null || recipientId.isBlank()) {
            return List.of();
        }
        return inboxMapper.selectList(Wrappers.<InboxMessageEntity>query()
                        .eq("tenant_id", tenantId)
                        .eq("recipient_type", recipientType.name())
                        .eq("recipient_id", recipientId)
                        .orderByDesc("created_at"))
                .stream()
                .map(converter::toInboxDomain)
                .toList();
    }

    @Override
    public long countInboxByRecipient(Long tenantId, RecipientType recipientType, String recipientId) {
        if (tenantId == null || recipientType == null || recipientId == null || recipientId.isBlank()) {
            return 0L;
        }
        return inboxMapper.selectCount(Wrappers.<InboxMessageEntity>query()
                .eq("tenant_id", tenantId)
                .eq("recipient_type", recipientType.name())
                .eq("recipient_id", recipientId));
    }

    @Override
    public long countUnreadInboxByRecipient(Long tenantId, RecipientType recipientType, String recipientId) {
        if (tenantId == null || recipientType == null || recipientId == null || recipientId.isBlank()) {
            return 0L;
        }
        return inboxMapper.selectCount(Wrappers.<InboxMessageEntity>query()
                .eq("tenant_id", tenantId)
                .eq("recipient_type", recipientType.name())
                .eq("recipient_id", recipientId)
                .eq("status", "UNREAD"));
    }

    @Override
    public List<InboxMessage> findInboxByRecipient(
            Long tenantId,
            RecipientType recipientType,
            String recipientId,
            int pageNo,
            int pageSize
    ) {
        if (tenantId == null || recipientType == null || recipientId == null || recipientId.isBlank()) {
            return List.of();
        }
        Page<InboxMessageEntity> page = new Page<>(pageNo, pageSize, false);
        return inboxMapper.selectPage(page, Wrappers.<InboxMessageEntity>query()
                        .eq("tenant_id", tenantId)
                        .eq("recipient_type", recipientType.name())
                        .eq("recipient_id", recipientId)
                        .orderByDesc("created_at")
                        .orderByDesc("id"))
                .getRecords()
                .stream()
                .map(converter::toInboxDomain)
                .toList();
    }

    @Override
    public List<InboxMessage> findUnreadInboxByRecipient(Long tenantId, RecipientType recipientType, String recipientId) {
        if (tenantId == null || recipientType == null || recipientId == null || recipientId.isBlank()) {
            return List.of();
        }
        return inboxMapper.selectList(Wrappers.<InboxMessageEntity>query()
                        .eq("tenant_id", tenantId)
                        .eq("recipient_type", recipientType.name())
                        .eq("recipient_id", recipientId)
                        .eq("status", "UNREAD")
                        .orderByDesc("created_at")
                        .orderByDesc("id"))
                .stream()
                .map(converter::toInboxDomain)
                .toList();
    }


    private static boolean containsIgnoreCase(String value, String normalizedKeyword) {
        return value != null && value.toLowerCase(Locale.ROOT).contains(normalizedKeyword);
    }

    private static QueryWrapper<MessageChannelAccountEntity> channelAccountQuery(
            Long appId,
            Long tenantId,
            MessageChannel channel,
            String keyword,
            MessageChannelAccountStatus status
    ) {
        QueryWrapper<MessageChannelAccountEntity> query = Wrappers.<MessageChannelAccountEntity>query()
                .eq("app_id", appId)
                .eq("tenant_id", tenantId);
        if (channel != null) {
            query.eq("channel", channel.name());
        }
        if (status != null) {
            query.eq("status", status.name());
        }
        if (hasText(keyword)) {
            String normalizedKeyword = keyword.trim();
            query.and(wrapper -> wrapper
                    .like("provider_code", normalizedKeyword)
                    .or()
                    .like("account_name", normalizedKeyword)
                    .or()
                    .like("sender_name", normalizedKeyword)
                    .or()
                    .like("sender_address", normalizedKeyword));
        }
        return query;
    }

    private static QueryWrapper<MessageDeliveryEntity> deliveryQuery(
            Long tenantId,
            Long sourceAppId,
            String keyword,
            MessageChannel channel,
            MessageType messageType,
            MessageDeliveryStatus status,
            Long requestId
    ) {
        QueryWrapper<MessageDeliveryEntity> query = Wrappers.<MessageDeliveryEntity>query()
                .eq("tenant_id", tenantId);
        query.apply(
                "exists (select 1 from message_request r where r.id = message_delivery.request_id"
                        + " and r.tenant_id = {0} and r.source_app_id = {1})",
                tenantId,
                sourceAppId
        );
        if (keyword != null && !keyword.isBlank()) {
            String normalizedKeyword = keyword.trim();
            query.and(wrapper -> wrapper
                    .like("template_code", normalizedKeyword)
                    .or()
                    .like("recipient_address_mask", normalizedKeyword)
                    .or()
                    .like("recipient_id", normalizedKeyword)
                    .or()
                    .like("provider_message_id", normalizedKeyword));
        }
        if (channel != null) {
            query.eq("channel", channel.name());
        }
        if (messageType != null) {
            query.apply(
                    "exists (select 1 from message_request r where r.id = message_delivery.request_id"
                            + " and r.tenant_id = {0} and r.message_type = {1})",
                    tenantId,
                    messageType.name()
            );
        }
        if (status != null) {
            query.eq("status", status.name());
        }
        if (requestId != null) {
            query.eq("request_id", requestId);
        }
        return query;
    }

    private static String jsonArrayOf(MessageChannel channel) {
        return "[\"" + channel.name() + "\"]";
    }

    private static int boundedLimit(int limit) {
        return Math.max(1, Math.min(limit, 100));
    }

    private static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }
}
