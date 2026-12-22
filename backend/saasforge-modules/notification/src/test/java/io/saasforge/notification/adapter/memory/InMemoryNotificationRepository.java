package io.saasforge.notification.adapter.memory;

import io.saasforge.metadata.MetadataScope;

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
import io.saasforge.notification.domain.MessageTemplateStatus;
import io.saasforge.notification.domain.MessageTriggerKey;
import io.saasforge.notification.domain.MessageType;
import io.saasforge.notification.domain.RecipientType;
import io.saasforge.notification.port.NotificationRepository;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Stream;

public class InMemoryNotificationRepository implements NotificationRepository {
    @Override
    public boolean lockRequestForDeliveryRecovery(Long tenantId, Long sourceAppId, Long requestId) {
        return findRequestById(tenantId, sourceAppId, requestId).isPresent();
    }
    @Override
    public List<io.saasforge.notification.domain.NotificationDeliveryRecoveryReference> findDeliveryRecoveryCandidates(
            Long afterDeliveryId, int limit) {
        return deliveries.values().stream().filter(delivery -> delivery.id() > afterDeliveryId)
                .filter(delivery -> delivery.status() == MessageDeliveryStatus.PENDING
                        || delivery.status() == MessageDeliveryStatus.SENDING || delivery.status() == MessageDeliveryStatus.RETRYING)
                .filter(delivery -> requests.containsKey(delivery.requestId()))
                .sorted(Comparator.comparing(MessageDelivery::id)).limit(limit)
                .map(delivery -> new io.saasforge.notification.domain.NotificationDeliveryRecoveryReference(
                        delivery.tenantId(), requests.get(delivery.requestId()).sourceAppId(), delivery.id())).toList();
    }
    @Override public Optional<TemplateIdentity> findTemplateIdentity(Long appId, Long templateId) {
        return Optional.ofNullable(templates.get(templateId)).filter(row -> Objects.equals(row.appId(), appId))
                .map(row -> new TemplateIdentity(new io.saasforge.metadata.installation.NativeMetadataOwner(
                        row.tenantId() == null ? MetadataScope.APP : MetadataScope.TENANT, row.appId(), row.tenantId()), row.templateCode()));
    }

        @Override public java.util.List<MessageTemplate> pageExactTemplates(Long appId, Long tenant, String code, int offset, int limit) { throw new UnsupportedOperationException("History tested in PostgreSQL"); }
        @Override public long countExactTemplates(Long appId, Long tenant, String code) { throw new UnsupportedOperationException("History tested in PostgreSQL"); }
    @Override
    public Optional<MessageTemplate> findExactTemplate(Long appId, Long tenant, String code, Long id) {
        return Optional.ofNullable(templates.get(id))
                .filter(template -> Objects.equals(appId, template.appId()) && Objects.equals(tenant, template.tenantId()))
                .filter(template -> Objects.equals(code, template.templateCode()));
    }
        @Override public java.util.Optional<MessageTemplate> findExactLatestTemplate(Long appId, Long tenant, String code) { throw new UnsupportedOperationException("History tested in PostgreSQL"); }


    private final Map<Long, MessageTemplate> templates = new LinkedHashMap<>();
    private final Map<Long, MessageEventRule> rules = new LinkedHashMap<>();
    private final Map<Long, MessageRequest> requests = new LinkedHashMap<>();
    private final Map<Long, MessageDelivery> deliveries = new LinkedHashMap<>();
    private final Map<Long, InboxMessage> inboxMessages = new LinkedHashMap<>();
    private final Map<Long, MessageChannelAccount> channelAccounts = new LinkedHashMap<>();
    private int enabledRuleLookupCount;
    @Override public Optional<MessageEventRule> findExactEventRuleByCode(Long appId, Long tenantId, String code) {
        return rules.values().stream().filter(rule -> Objects.equals(appId, rule.appId()) && Objects.equals(tenantId, rule.tenantId())
                && Objects.equals(code, rule.ruleCode())).reduce((first, second) -> { throw new IllegalStateException("Ambiguous event rule"); });
    }

    @Override
    public void saveTemplate(MessageTemplate template) {
        templates.put(template.id(), template);
    }

    @Override
    public Optional<MessageTemplate> findTemplateById(Long appId, Long tenantId, Long templateId) {
        return Optional.ofNullable(templates.get(templateId))
                .filter(template -> sameAppAndTenant(appId, tenantId, template.appId(), template.tenantId()));
    }

    @Override
    public Optional<MessageTemplate> findRuntimeTemplateById(Long appId, Long tenantId, Long templateId) {
        return Optional.ofNullable(templates.get(templateId))
                .filter(template -> sameAppAndVisibleTenant(
                        appId,
                        tenantId,
                        template.appId(),
                        template.tenantId()
                ));
    }

    @Override
    public Optional<MessageTemplate> findPublishedTemplate(
            Long appId,
            Long tenantId,
            String templateCode,
            MessageChannel channel
    ) {
        return templates.values()
                .stream()
                .filter(template -> sameAppAndVisibleTenant(
                        appId,
                        tenantId,
                        template.appId(),
                        template.tenantId()
                ))
                .filter(template -> template.templateCode().equals(templateCode))
                .filter(template -> template.supportsChannel(channel))
                .filter(template -> template.status() == MessageTemplateStatus.PUBLISHED)
                .max(Comparator.comparing((MessageTemplate template) -> template.tenantId() != null)
                        .thenComparing(MessageTemplate::version)
                        .thenComparing(MessageTemplate::id));
    }

    @Override public Optional<MessageTemplate> findExactPublishedTemplate(Long appId, Long ownerTenantId, String code, MessageChannel channel) {
        return templates.values().stream().filter(value -> Objects.equals(appId, value.appId()) && Objects.equals(ownerTenantId, value.tenantId()))
                .filter(value -> value.templateCode().equals(code) && value.supportsChannel(channel) && value.status() == MessageTemplateStatus.PUBLISHED)
                .max(Comparator.comparing(MessageTemplate::version).thenComparing(MessageTemplate::id));
    }
    @Override public List<io.saasforge.notification.domain.MessageTemplatePublicationState.Row> findExactTemplateRows(Long appId, Long ownerTenantId, String code) {
        return templates.values().stream().filter(value -> Objects.equals(appId, value.appId()) && Objects.equals(ownerTenantId, value.tenantId()) && code.equals(value.templateCode()))
                .sorted(Comparator.comparing(MessageTemplate::version).thenComparing(MessageTemplate::id))
                .map(io.saasforge.notification.domain.MessageTemplatePublicationState.Row::of).toList();
    }
    @Override public void lockExactTemplateRows(Long appId, Long ownerTenantId, String code) { }
    @Override public void insertInstalledTemplatePublication(MessageTemplate published) { templates.put(published.id(), published); }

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
                visibleTemplates(appId, tenantId),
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
        return MessageTemplateListAggregator.count(visibleTemplates(appId, tenantId), keyword, channel, status);
    }

    @Override
    public List<MessageTemplate> findTemplatesByCode(Long appId, Long tenantId, String templateCode) {
        if (appId == null || templateCode == null || templateCode.isBlank()) {
            return List.of();
        }
        return MessageTemplateListAggregator.effectiveVersions(templates.values()
                        .stream()
                        .filter(template -> sameAppAndTenant(appId, tenantId, template.appId(), template.tenantId()))
                        .filter(template -> template.templateCode().equals(templateCode))
                        .toList())
                .stream()
                .sorted(Comparator.comparing(MessageTemplate::version, Comparator.reverseOrder())
                        .thenComparing(MessageTemplate::id, Comparator.reverseOrder()))
                .toList();
    }

    @Override
    public Optional<Integer> findLivePublishedVersion(Long appId, Long tenantId, String templateCode) {
        if (appId == null || templateCode == null || templateCode.isBlank()) {
            return Optional.empty();
        }
        return MessageTemplateListAggregator.effectivePublishedVersions(templates.values()
                        .stream()
                        .filter(template -> sameAppAndTenant(appId, tenantId, template.appId(), template.tenantId()))
                        .filter(template -> template.templateCode().equals(templateCode))
                        .toList())
                .stream()
                .map(MessageTemplate::version)
                .max(Integer::compareTo);
    }

    @Override
    public Optional<Integer> findLatestVersion(Long appId, Long tenantId, String templateCode) {
        if (appId == null || templateCode == null || templateCode.isBlank()) {
            return Optional.empty();
        }
        return MessageTemplateListAggregator.effectiveVersions(templates.values()
                        .stream()
                        .filter(template -> sameAppAndTenant(appId, tenantId, template.appId(), template.tenantId()))
                        .filter(template -> template.templateCode().equals(templateCode))
                        .toList())
                .stream()
                .map(MessageTemplate::version)
                .max(Integer::compareTo);
    }

    @Override
    public int countTemplateVersions(Long appId, Long tenantId, String templateCode) {
        if (appId == null || templateCode == null || templateCode.isBlank()) {
            return 0;
        }
        return MessageTemplateListAggregator.effectiveVersions(templates.values()
                        .stream()
                        .filter(template -> sameAppAndTenant(appId, tenantId, template.appId(), template.tenantId()))
                        .filter(template -> template.templateCode().equals(templateCode))
                        .toList())
                .size();
    }

    private List<MessageTemplate> visibleTemplates(Long appId, Long tenantId) {
        return templates.values()
                .stream()
                .filter(template -> sameAppAndTenant(appId, tenantId, template.appId(), template.tenantId()))
                .toList();
    }

    @Override
    public void saveChannelAccount(MessageChannelAccount account) {
        channelAccounts.put(account.id(), account);
    }

    @Override public synchronized Optional<MessageChannelAccount> findChannelAccountByIdForUpdate(Long appId,Long tenantId,Long accountId) {
        return findChannelAccountById(appId,tenantId,accountId);
    }

    @Override
    public Optional<MessageChannelAccount> findChannelAccountById(Long appId, Long tenantId, Long accountId) {
        if (appId == null || tenantId == null || accountId == null) {
            return Optional.empty();
        }
        return Optional.ofNullable(channelAccounts.get(accountId))
                .filter(account -> account.appId().equals(appId))
                .filter(account -> account.tenantId().equals(tenantId));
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
        return channelAccounts.values()
                .stream()
                .filter(account -> account.appId().equals(appId))
                .filter(account -> account.tenantId().equals(tenantId))
                .filter(account -> account.channel() == channel)
                .filter(account -> account.providerCode().equals(providerCode.trim()))
                .findFirst();
    }

    @Override
    public Optional<MessageChannelAccount> findEnabledChannelAccount(
            Long appId,
            Long tenantId,
            MessageChannel channel,
            String providerCode
    ) {
        return channelAccounts.values()
                .stream()
                .filter(account -> account.appId().equals(appId))
                .filter(account -> account.tenantId().equals(tenantId))
                .filter(account -> account.channel() == channel)
                .filter(account -> account.providerCode().equals(providerCode))
                .filter(account -> account.status() == MessageChannelAccountStatus.ENABLED)
                .sorted(Comparator.comparing(MessageChannelAccount::priority, Comparator.reverseOrder())
                        .thenComparing(MessageChannelAccount::id))
                .findFirst();
    }

    @Override
    public Optional<MessageChannelAccount> findEnabledChannelAccountById(
            Long appId,
            Long tenantId,
            MessageChannel channel,
            Long accountId
    ) {
        return Optional.ofNullable(channelAccounts.get(accountId))
                .filter(account -> account.appId().equals(appId))
                .filter(account -> account.tenantId().equals(tenantId))
                .filter(account -> account.channel() == channel)
                .filter(account -> account.status() == MessageChannelAccountStatus.ENABLED);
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
        String normalizedKeyword = keyword == null ? null : keyword.trim().toLowerCase();
        return channelAccounts.values()
                .stream()
                .filter(account -> account.appId().equals(appId))
                .filter(account -> account.tenantId().equals(tenantId))
                .filter(account -> account.channel() == channel)
                .filter(account -> account.status() == MessageChannelAccountStatus.ENABLED)
                .filter(account -> matchesChannelAccountKeyword(account, normalizedKeyword))
                .sorted(Comparator.comparing(MessageChannelAccount::priority, Comparator.reverseOrder())
                        .thenComparing(MessageChannelAccount::id))
                .limit(Math.min(limit, 100))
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
        long offset = (long) (Math.max(1, pageNo) - 1) * Math.max(1, pageSize);
        return filteredChannelAccounts(appId, tenantId, channel, keyword, status)
                .skip(offset)
                .limit(Math.max(1, pageSize))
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
        return filteredChannelAccounts(appId, tenantId, channel, keyword, status).count();
    }

    @Override
    public void saveEventRule(MessageEventRule rule) {
        rules.put(rule.id(), rule);
    }

    @Override public Optional<MessageEventRule> findExactEventRule(Long appId, Long ownerTenantId, Long id) {
        return Optional.ofNullable(rules.get(id)).filter(rule -> Objects.equals(appId, rule.appId()) && Objects.equals(ownerTenantId, rule.tenantId()));
    }
    @Override public Optional<MessageEventRule> lockExactEventRule(Long appId, Long ownerTenantId, Long id) { return findExactEventRule(appId, ownerTenantId, id); }
    java.util.function.UnaryOperator<MessageEventRule> editorialProjection = java.util.function.UnaryOperator.identity();
    @Override public void verifyEventRuleStatusTransition(MessageEventRule before, MessageEventRule after, Long publishedRevisionId, io.saasforge.security.SecurityContext context, Instant at) { }

    @Override
    public Optional<MessageEventRule> findEventRuleById(Long appId, Long tenantId, Long ruleId) {
        return Optional.ofNullable(rules.get(ruleId))
                .filter(rule -> sameAppAndTenant(appId, tenantId, rule.appId(), rule.tenantId()));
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
        long offset = (long) (pageNo - 1) * pageSize;
        return rules.values().stream().filter(rule -> sameAppAndTenant(appId, tenantId, rule.appId(), rule.tenantId())).toList()
                .stream()
                .map(editorialProjection)
                .filter(rule -> matchesRuleKeyword(rule, keyword))
                .filter(rule -> status == null || rule.status() == status)
                .sorted(Comparator.comparing(MessageEventRule::updatedAt)
                        .thenComparing(MessageEventRule::id)
                        .reversed())
                .skip(offset)
                .limit(pageSize)
                .toList();
    }

    @Override
    public long countEventRules(Long appId, Long tenantId, String keyword, MessageEventRuleStatus status) {
        if (appId == null) {
            return 0L;
        }
        return rules.values().stream().filter(rule -> sameAppAndTenant(appId, tenantId, rule.appId(), rule.tenantId())).toList()
                .stream()
                .map(editorialProjection)
                .filter(rule -> matchesRuleKeyword(rule, keyword))
                .filter(rule -> status == null || rule.status() == status)
                .count();
    }

    @Override
    public List<MessageEventRule> findEnabledEventRules(Long appId, Long tenantId, MessageTriggerKey triggerKey) {
        enabledRuleLookupCount++;
        Map<String, MessageEventRule> effective = new LinkedHashMap<>();
        rules.values()
                .stream()
                .filter(rule -> sameAppAndVisibleTenant(appId, tenantId, rule.appId(), rule.tenantId()))
                .filter(rule -> rule.triggerKey().equals(triggerKey))
                .filter(rule -> rule.status() != MessageEventRuleStatus.DRAFT)
                .sorted(Comparator.comparing((MessageEventRule rule) -> rule.tenantId() != null)
                        .thenComparing(MessageEventRule::ruleCode))
                .forEach(rule -> effective.put(rule.ruleCode(), rule));
        return effective.values()
                .stream()
                .filter(rule -> rule.status() == MessageEventRuleStatus.ENABLED)
                .sorted(Comparator.comparing(MessageEventRule::priority).reversed()
                        .thenComparing(MessageEventRule::id))
                .toList();
    }

    private List<MessageEventRule> effectiveRules(Long appId, Long tenantId) {
        Map<String, MessageEventRule> effective = new LinkedHashMap<>();
        rules.values()
                .stream()
                .filter(rule -> sameAppAndVisibleTenant(appId, tenantId, rule.appId(), rule.tenantId()))
                .sorted(Comparator.comparing((MessageEventRule rule) -> rule.tenantId() != null)
                        .thenComparing(MessageEventRule::updatedAt)
                        .thenComparing(MessageEventRule::id))
                .forEach(rule -> effective.put(rule.ruleCode(), rule));
        return List.copyOf(effective.values());
    }

    private static boolean sameAppAndVisibleTenant(
            Long appId,
            Long tenantId,
            Long rowAppId,
            Long rowTenantId
    ) {
        return appId != null
                && tenantId != null
                && Objects.equals(rowAppId, appId)
                && (rowTenantId == null || Objects.equals(rowTenantId, tenantId));
    }

    private static boolean sameAppAndTenant(
            Long appId,
            Long tenantId,
            Long rowAppId,
            Long rowTenantId
    ) {
        return appId != null
                && Objects.equals(rowAppId, appId)
                && Objects.equals(rowTenantId, tenantId);
    }

    public int enabledRuleLookupCount() {
        return enabledRuleLookupCount;
    }

    public int requestCount() {
        return requests.size();
    }

    public int deliveryCount() {
        return deliveries.size();
    }

    @Override
    public void saveRequest(MessageRequest request) {
        requests.put(request.id(), request);
    }

    @Override
    public synchronized boolean saveRequestIfAbsent(MessageRequest request) {
        if (findRequestByIdempotencyKey(
                request.tenantId(),
                request.sourceAppId(),
                request.idempotencyKey()
        ).isPresent()) {
            return false;
        }
        requests.put(request.id(), request);
        return true;
    }

    @Override
    public Optional<MessageRequest> findRequestById(Long tenantId, Long sourceAppId, Long requestId) {
        return Optional.ofNullable(requests.get(requestId))
                .filter(request -> request.tenantId().equals(tenantId))
                .filter(request -> request.sourceAppId().equals(sourceAppId));
    }

    @Override
    public Optional<MessageRequest> findRequestByIdForRetention(Long tenantId, Long requestId) {
        return Optional.ofNullable(requests.get(requestId))
                .filter(request -> request.tenantId().equals(tenantId));
    }

    @Override
    public Optional<MessageRequest> findRequestByIdempotencyKey(Long tenantId, Long sourceAppId, String idempotencyKey) {
        return requests.values()
                .stream()
                .filter(request -> request.tenantId().equals(tenantId))
                .filter(request -> request.sourceAppId().equals(sourceAppId))
                .filter(request -> request.idempotencyKey().equals(idempotencyKey))
                .findFirst();
    }

    @Override
    public List<MessageRequest> findRequestsByIds(Long tenantId, Long sourceAppId, List<Long> requestIds) {
        if (tenantId == null || sourceAppId == null || requestIds == null || requestIds.isEmpty()) {
            return List.of();
        }
        return requestIds.stream()
                .filter(Objects::nonNull)
                .distinct()
                .map(requests::get)
                .filter(Objects::nonNull)
                .filter(request -> request.tenantId().equals(tenantId))
                .filter(request -> request.sourceAppId().equals(sourceAppId))
                .toList();
    }

    @Override
    public void saveDelivery(MessageDelivery delivery) {
        deliveries.put(delivery.id(), delivery);
    }

    @Override
    public synchronized boolean compareAndSetDelivery(Long sourceAppId, Long expectedVersion, MessageDelivery next) {
        MessageDelivery current = deliveries.get(next.id());
        var request = requests.get(next.requestId());
        if (current == null || request == null || !request.sourceAppId().equals(sourceAppId)
                || !current.tenantId().equals(next.tenantId()) || !current.requestId().equals(next.requestId())
                || !current.versionNo().equals(expectedVersion)
                || io.saasforge.notification.application.NotificationSecretCodec.isSecret(current.channelPayloadSnapshot())) {
            return false;
        }
        deliveries.put(next.id(), next);
        return true;
    }

    @Override
    public synchronized boolean compareAndSetSecretDelivery(Long sourceAppId, Long expectedVersion, MessageDelivery next) {
        MessageDelivery current=deliveries.get(next.id());
        var request=requests.get(next.requestId());
        if (current==null || request==null || !request.sourceAppId().equals(sourceAppId)
                || !current.tenantId().equals(next.tenantId()) || !current.requestId().equals(next.requestId())
                || !current.versionNo().equals(expectedVersion)
                || !io.saasforge.notification.application.NotificationSecretCodec.isSecret(current.channelPayloadSnapshot())
                || io.saasforge.notification.application.NotificationSecretCodec.isErased(request.variableSnapshot())) {
            return false;
        }
        deliveries.put(next.id(),next);
        return true;
    }

    @Override
    public boolean hasSmtpDataFence(Long tenantId, Long sourceAppId, Long deliveryId) {
        return false;
    }

    @Override
    public Optional<MessageDelivery> findDeliveryById(Long tenantId, Long deliveryId) {
        return Optional.ofNullable(deliveries.get(deliveryId))
                .filter(delivery -> delivery.tenantId().equals(tenantId));
    }

    @Override
    public List<MessageDelivery> findDeliveriesByRequestId(Long tenantId, Long requestId) {
        return deliveries.values()
                .stream()
                .filter(delivery -> delivery.tenantId().equals(tenantId))
                .filter(delivery -> delivery.requestId().equals(requestId))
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
        long offset = (long) (pageNo - 1) * pageSize;
        return filteredDeliveries(tenantId, sourceAppId, keyword, channel, messageType, status, requestId)
                .skip(offset)
                .limit(pageSize)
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
        return filteredDeliveries(tenantId, sourceAppId, keyword, channel, messageType, status, requestId).count();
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
        return deliveries.values()
                .stream()
                .filter(delivery -> delivery.tenantId().equals(tenantId))
                .filter(delivery -> deliveryRequestBelongsToSourceApp(delivery, sourceAppId))
                .filter(delivery -> delivery.channel() == channel)
                .filter(delivery -> delivery.templateCode().equals(templateCode))
                .filter(delivery -> delivery.recipientType() == recipientType)
                .filter(delivery -> recipientKey.equals(delivery.recipientId()) || recipientKey.equals(delivery.recipientAddressHash()))
                .filter(delivery -> delivery.status() != MessageDeliveryStatus.SUPPRESSED)
                .filter(delivery -> !delivery.createdAt().isBefore(since))
                .toList();
    }

    @Override
    public List<MessageDelivery> findDeliveriesByIds(Long tenantId, Long sourceAppId, List<Long> deliveryIds) {
        if (tenantId == null || sourceAppId == null || deliveryIds == null || deliveryIds.isEmpty()) {
            return List.of();
        }
        return filteredDeliveries(tenantId, sourceAppId, null, null, null, null, null)
                .filter(delivery -> deliveryIds.contains(delivery.id()))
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
        return deliveries.values()
                .stream()
                .filter(delivery -> delivery.tenantId().equals(tenantId))
                .filter(delivery -> deliveryRequestBelongsToSourceApp(delivery, sourceAppId))
                .filter(delivery -> status == null
                        ? delivery.status() == MessageDeliveryStatus.FAILED
                        || delivery.status() == MessageDeliveryStatus.RETRYING
                        : delivery.status() == status)
                .filter(delivery -> channel == null || delivery.channel() == channel)
                .filter(delivery -> templateCode == null || templateCode.equals(delivery.templateCode()))
                .filter(delivery -> createdFrom == null || !delivery.createdAt().isBefore(createdFrom))
                .filter(delivery -> createdTo == null || !delivery.createdAt().isAfter(createdTo))
                .sorted(Comparator.comparing(MessageDelivery::createdAt)
                        .thenComparing(MessageDelivery::id)
                        .reversed())
                .limit(limit)
                .toList();
    }

    @Override
    public Optional<MessageDelivery> findDeliveryByProviderMessageId(Long tenantId, String providerCode, String providerMessageId) {
        return deliveries.values()
                .stream()
                .filter(delivery -> delivery.tenantId().equals(tenantId))
                .filter(delivery -> providerCode.equals(delivery.providerCode()))
                .filter(delivery -> providerMessageId.equals(delivery.providerMessageId()))
                .findFirst();
    }

    @Override
    public void saveInbox(InboxMessage inboxMessage) {
        inboxMessages.put(inboxMessage.id(), inboxMessage);
    }

    @Override
    public synchronized boolean insertInboxIfAbsent(Long sourceAppId, Long requestId, Long expectedVersion, InboxMessage inbox) {
        MessageDelivery delivery = deliveries.get(inbox.deliveryId());
        var request = requests.get(requestId);
        if (delivery == null || request == null || !request.sourceAppId().equals(sourceAppId)
                || !request.tenantId().equals(inbox.tenantId()) || !delivery.tenantId().equals(inbox.tenantId())
                || !delivery.requestId().equals(requestId) || !delivery.versionNo().equals(expectedVersion)
                || delivery.status() != MessageDeliveryStatus.SENDING
                || inboxMessages.values().stream().anyMatch(existing -> existing.tenantId().equals(inbox.tenantId())
                    && existing.deliveryId().equals(inbox.deliveryId()))) {
            return false;
        }
        inboxMessages.put(inbox.id(), inbox);
        return true;
    }

    @Override
    public Optional<InboxMessage> findInboxById(Long tenantId, Long inboxId) {
        return Optional.ofNullable(inboxMessages.get(inboxId))
                .filter(inbox -> inbox.tenantId().equals(tenantId));
    }

    @Override
    public List<InboxMessage> findInboxByRecipient(Long tenantId, RecipientType recipientType, String recipientId) {
        return inboxByRecipient(tenantId, recipientType, recipientId)
                .toList();
    }

    @Override
    public long countInboxByRecipient(Long tenantId, RecipientType recipientType, String recipientId) {
        return inboxByRecipient(tenantId, recipientType, recipientId).count();
    }

    @Override
    public long countUnreadInboxByRecipient(Long tenantId, RecipientType recipientType, String recipientId) {
        return unreadInboxByRecipient(tenantId, recipientType, recipientId).count();
    }

    @Override
    public List<InboxMessage> findInboxByRecipient(
            Long tenantId,
            RecipientType recipientType,
            String recipientId,
            int pageNo,
            int pageSize
    ) {
        long offset = (long) (pageNo - 1) * pageSize;
        return inboxByRecipient(tenantId, recipientType, recipientId)
                .skip(offset)
                .limit(pageSize)
                .toList();
    }

    @Override
    public List<InboxMessage> findUnreadInboxByRecipient(Long tenantId, RecipientType recipientType, String recipientId) {
        return unreadInboxByRecipient(tenantId, recipientType, recipientId).toList();
    }

    private Stream<InboxMessage> unreadInboxByRecipient(Long tenantId, RecipientType recipientType, String recipientId) {
        return inboxByRecipient(tenantId, recipientType, recipientId)
                .filter(inbox -> inbox.status() == io.saasforge.notification.domain.InboxMessageStatus.UNREAD);
    }

    private Stream<InboxMessage> inboxByRecipient(Long tenantId, RecipientType recipientType, String recipientId) {
        if (tenantId == null || recipientType == null || recipientId == null || recipientId.isBlank()) {
            return Stream.empty();
        }
        return new ArrayList<>(inboxMessages.values())
                .stream()
                .filter(inbox -> inbox.tenantId().equals(tenantId))
                .filter(inbox -> inbox.recipientType() == recipientType)
                .filter(inbox -> inbox.recipientId().equals(recipientId))
                .sorted(Comparator.comparing(InboxMessage::createdAt)
                        .thenComparing(InboxMessage::id)
                        .reversed());
    }

    private static boolean matchesRuleKeyword(MessageEventRule rule, String keyword) {
        if (keyword == null || keyword.isBlank()) {
            return true;
        }
        String normalizedKeyword = keyword.toLowerCase();
        return rule.ruleCode().toLowerCase().contains(normalizedKeyword)
                || rule.ruleName().toLowerCase().contains(normalizedKeyword)
                || rule.triggerCode().toLowerCase().contains(normalizedKeyword);
    }

    private Stream<MessageDelivery> filteredDeliveries(
            Long tenantId,
            Long sourceAppId,
            String keyword,
            MessageChannel channel,
            MessageType messageType,
            MessageDeliveryStatus status,
            Long requestId
    ) {
        return deliveries.values()
                .stream()
                .filter(delivery -> delivery.tenantId().equals(tenantId))
                .filter(delivery -> deliveryRequestBelongsToSourceApp(delivery, sourceAppId))
                .filter(delivery -> matchesDeliveryKeyword(delivery, keyword))
                .filter(delivery -> channel == null || delivery.channel() == channel)
                .filter(delivery -> messageType == null || matchesDeliveryMessageType(delivery, messageType))
                .filter(delivery -> status == null || delivery.status() == status)
                .filter(delivery -> requestId == null || delivery.requestId().equals(requestId))
                .sorted(Comparator.comparing(MessageDelivery::createdAt)
                        .thenComparing(MessageDelivery::id)
                        .reversed());
    }

    private boolean deliveryRequestBelongsToSourceApp(MessageDelivery delivery, Long sourceAppId) {
        MessageRequest request = requests.get(delivery.requestId());
        return request != null
                && request.tenantId().equals(delivery.tenantId())
                && request.sourceAppId().equals(sourceAppId);
    }

    private boolean matchesDeliveryMessageType(MessageDelivery delivery, MessageType messageType) {
        MessageRequest request = requests.get(delivery.requestId());
        return request != null
                && request.tenantId().equals(delivery.tenantId())
                && request.messageType() == messageType;
    }

    private static boolean matchesDeliveryKeyword(MessageDelivery delivery, String keyword) {
        if (keyword == null || keyword.isBlank()) {
            return true;
        }
        String normalizedKeyword = keyword.toLowerCase();
        return containsIgnoreCase(delivery.templateCode(), normalizedKeyword)
                || containsIgnoreCase(delivery.recipientAddressMask(), normalizedKeyword)
                || containsIgnoreCase(delivery.recipientId(), normalizedKeyword)
                || containsIgnoreCase(delivery.providerMessageId(), normalizedKeyword);
    }

    private static boolean containsIgnoreCase(String value, String keyword) {
        return value != null && value.toLowerCase().contains(keyword);
    }

    private static boolean matchesChannelAccountKeyword(MessageChannelAccount account, String keyword) {
        if (keyword == null || keyword.isBlank()) {
            return true;
        }
        return containsIgnoreCase(account.providerCode(), keyword)
                || containsIgnoreCase(account.accountName(), keyword)
                || containsIgnoreCase(account.senderName(), keyword)
                || containsIgnoreCase(account.senderAddress(), keyword)
                || containsIgnoreCase(account.configPayload(), keyword);
    }

    private Stream<MessageChannelAccount> filteredChannelAccounts(
            Long appId,
            Long tenantId,
            MessageChannel channel,
            String keyword,
            MessageChannelAccountStatus status
    ) {
        String normalizedKeyword = keyword == null ? null : keyword.trim().toLowerCase();
        return channelAccounts.values()
                .stream()
                .filter(account -> account.appId().equals(appId))
                .filter(account -> account.tenantId().equals(tenantId))
                .filter(account -> channel == null || account.channel() == channel)
                .filter(account -> status == null || account.status() == status)
                .filter(account -> matchesChannelAccountKeyword(account, normalizedKeyword))
                .sorted(Comparator.comparing(MessageChannelAccount::priority, Comparator.reverseOrder())
                        .thenComparing(MessageChannelAccount::updatedAt, Comparator.reverseOrder())
                        .thenComparing(MessageChannelAccount::id));
    }
}
