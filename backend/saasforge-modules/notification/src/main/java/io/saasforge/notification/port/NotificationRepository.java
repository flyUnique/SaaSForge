package io.saasforge.notification.port;

import io.saasforge.notification.domain.NotificationDeliveryRecoveryReference;

import io.saasforge.metadata.MetadataScope;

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

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface NotificationRepository {

    List<NotificationDeliveryRecoveryReference> findDeliveryRecoveryCandidates(
            Long afterDeliveryId, int limit);
    /** Minimal exact App/native identity discovery; content reads require subsequent fresh owner authorization. */
    Optional<TemplateIdentity> findTemplateIdentity(Long appId, Long templateId);

    record TemplateIdentity(io.saasforge.metadata.installation.NativeMetadataOwner owner, String templateCode) {
        public TemplateIdentity {
            java.util.Objects.requireNonNull(owner, "owner");
            if (owner.scope().equals(MetadataScope.GLOBAL) || templateCode == null || templateCode.isBlank())
                throw new IllegalArgumentException("Exact message template identity required");
        }
    }

    List<MessageTemplate> pageExactTemplates(Long appId, Long ownerTenantId, String templateCode, int offset, int limit);
    long countExactTemplates(Long appId, Long ownerTenantId, String templateCode);
    Optional<MessageTemplate> findExactTemplate(Long appId, Long ownerTenantId, String templateCode, Long id);
    Optional<MessageTemplate> findExactLatestTemplate(Long appId, Long ownerTenantId, String templateCode);
    Optional<MessageTemplate> findExactPublishedTemplate(Long appId, Long ownerTenantId, String templateCode, MessageChannel channel);
    List<io.saasforge.notification.domain.MessageTemplatePublicationState.Row> findExactTemplateRows(Long appId, Long ownerTenantId, String templateCode);
    void lockExactTemplateRows(Long appId, Long ownerTenantId, String templateCode);
    void insertInstalledTemplatePublication(MessageTemplate published);


    void saveTemplate(MessageTemplate template);

    Optional<MessageTemplate> findTemplateById(Long appId, Long tenantId, Long templateId);

    /**
     * Loads an exact template for runtime delivery reconstruction from either the current tenant or
     * the current App's shared defaults. Mutation paths must continue to use {@link #findTemplateById}.
     */
    Optional<MessageTemplate> findRuntimeTemplateById(Long appId, Long tenantId, Long templateId);

    Optional<MessageTemplate> findPublishedTemplate(Long appId, Long tenantId, String templateCode, MessageChannel channel);

    /**
     * Lists one row per template_code.
     * <ul>
     *   <li>status null / DRAFT: head = max(version) among non-ARCHIVED (fallback to archived if all archived);
     *       DRAFT filter then applies to that head</li>
     *   <li>status ARCHIVED: head = max(version) among ARCHIVED</li>
     *   <li>status PUBLISHED: row = max(version) among PUBLISHED (live), one per code</li>
     * </ul>
     */
    List<MessageTemplate> findTemplates(
            Long appId,
            Long tenantId,
            String keyword,
            MessageChannel channel,
            MessageTemplateStatus status,
            int pageNo,
            int pageSize
    );

    long countTemplates(Long appId, Long tenantId, String keyword, MessageChannel channel, MessageTemplateStatus status);

    List<MessageTemplate> findTemplatesByCode(Long appId, Long tenantId, String templateCode);

    Optional<Integer> findLivePublishedVersion(Long appId, Long tenantId, String templateCode);

    Optional<Integer> findLatestVersion(Long appId, Long tenantId, String templateCode);

    int countTemplateVersions(Long appId, Long tenantId, String templateCode);

    void saveChannelAccount(MessageChannelAccount account);

    Optional<MessageChannelAccount> findChannelAccountById(Long appId, Long tenantId, Long accountId);

    /** Current HTTP dispatch holds this row until its durable send fence commits. */
    default Optional<MessageChannelAccount> findChannelAccountByIdForUpdate(Long appId,Long tenantId,Long accountId) {
        throw new UnsupportedOperationException("Scoped channel account locking must be implemented");
    }

    Optional<MessageChannelAccount> findChannelAccountByProviderCode(
            Long appId,
            Long tenantId,
            MessageChannel channel,
            String providerCode
    );

    Optional<MessageChannelAccount> findEnabledChannelAccount(
            Long appId,
            Long tenantId,
            MessageChannel channel,
            String providerCode
    );

    Optional<MessageChannelAccount> findEnabledChannelAccountById(
            Long appId,
            Long tenantId,
            MessageChannel channel,
            Long accountId
    );

    List<MessageChannelAccount> listEnabledChannelAccounts(
            Long appId,
            Long tenantId,
            MessageChannel channel,
            String keyword,
            int limit
    );

    List<MessageChannelAccount> findChannelAccounts(
            Long appId,
            Long tenantId,
            MessageChannel channel,
            String keyword,
            MessageChannelAccountStatus status,
            int pageNo,
            int pageSize
    );

    long countChannelAccounts(
            Long appId,
            Long tenantId,
            MessageChannel channel,
            String keyword,
            MessageChannelAccountStatus status
    );

    void saveEventRule(MessageEventRule rule);

    Optional<MessageEventRule> findExactEventRule(Long appId, Long ownerTenantId, Long ruleId);
    Optional<MessageEventRule> findExactEventRuleByCode(Long appId, Long ownerTenantId, String ruleCode);
    Optional<MessageEventRule> lockExactEventRule(Long appId, Long ownerTenantId, Long ruleId);
    void verifyEventRuleStatusTransition(MessageEventRule before, MessageEventRule after, Long publishedRevisionId, io.saasforge.security.SecurityContext context, java.time.Instant at);

    Optional<MessageEventRule> findEventRuleById(Long appId, Long tenantId, Long ruleId);

    List<MessageEventRule> findEventRules(
            Long appId,
            Long tenantId,
            String keyword,
            MessageEventRuleStatus status,
            int pageNo,
            int pageSize
    );

    long countEventRules(Long appId, Long tenantId, String keyword, MessageEventRuleStatus status);

    List<MessageEventRule> findEnabledEventRules(Long appId, Long tenantId, MessageTriggerKey triggerKey);

    void saveRequest(MessageRequest request);

    boolean saveRequestIfAbsent(MessageRequest request);

    Optional<MessageRequest> findRequestById(Long tenantId, Long sourceAppId, Long requestId);

    /** Locks the scoped root before recovery changes a child or erases the last secret. */
    boolean lockRequestForDeliveryRecovery(Long tenantId, Long sourceAppId, Long requestId);

    Optional<MessageRequest> findRequestByIdForRetention(Long tenantId, Long requestId);

    Optional<MessageRequest> findRequestByIdempotencyKey(Long tenantId, Long sourceAppId, String idempotencyKey);

    List<MessageRequest> findRequestsByIds(Long tenantId, Long sourceAppId, List<Long> requestIds);

    void saveDelivery(MessageDelivery delivery);

    /** Persists an ordinary delivery transition only for the same App/tenant and current version. */
    boolean compareAndSetDelivery(Long sourceAppId, Long expectedVersion, MessageDelivery delivery);

    /** Atomically persists a secret dispatch transition only while its original version remains current. */
    boolean compareAndSetSecretDelivery(Long sourceAppId, Long expectedVersion, MessageDelivery delivery);

    /** Commits a proven non-acceptance and releases this claim's DingTalk effect in the same CAS. */
    default boolean compareAndSetDingTalkRetryOutcome(Long sourceAppId, Long expectedVersion,
            MessageDelivery delivery, boolean secret) {
        return secret ? compareAndSetSecretDelivery(sourceAppId, expectedVersion, delivery)
                : compareAndSetDelivery(sourceAppId, expectedVersion, delivery);
    }

    default Optional<Instant> dingTalkEffectAdmittedAt(Long tenantId, Long sourceAppId, Long deliveryId) {
        return Optional.empty();
    }

    default Optional<Instant> wrappedSmsEffectAdmittedAt(Long tenantId, Long sourceAppId, Long deliveryId) {
        return Optional.empty();
    }

    default boolean hasWrappedSmsEffectFence(Long tenantId, Long sourceAppId, Long deliveryId) {
        return wrappedSmsEffectAdmittedAt(tenantId, sourceAppId, deliveryId).isPresent();
    }

    boolean hasSmtpDataFence(Long tenantId, Long sourceAppId, Long deliveryId);

    Optional<MessageDelivery> findDeliveryById(Long tenantId, Long deliveryId);

    /** Locks the scoped native SMS delivery after its request root is locked. */
    default Optional<MessageDelivery> lockNativeSmsDeliveryForConfirmation(Long tenantId, Long sourceAppId,
            Long requestId, Long deliveryId) {
        return Optional.empty();
    }

    /** Exact pre-effect email attempt. When requested, hold its row through storage credential dispatch admission. */
    default Optional<MessageDelivery> findSendingEmailForAttachment(Long tenantId, Long sourceAppId,
            Long deliveryId, long deliveryVersion, boolean lock) {
        return Optional.empty();
    }

    List<MessageDelivery> findDeliveriesByRequestId(Long tenantId, Long requestId);

    List<MessageDelivery> findDeliveries(
            Long tenantId,
            Long sourceAppId,
            String keyword,
            MessageChannel channel,
            MessageType messageType,
            MessageDeliveryStatus status,
            Long requestId,
            int pageNo,
            int pageSize
    );

    long countDeliveries(
            Long tenantId,
            Long sourceAppId,
            String keyword,
            MessageChannel channel,
            MessageType messageType,
            MessageDeliveryStatus status,
            Long requestId
    );

    List<MessageDelivery> findRecentDeliveries(
            Long tenantId,
            Long sourceAppId,
            MessageChannel channel,
            String templateCode,
            RecipientType recipientType,
            String recipientKey,
            Instant since
    );

    List<MessageDelivery> findDispatchableDeliveries(
            Long tenantId,
            Long sourceAppId,
            MessageDeliveryStatus status,
            MessageChannel channel,
            String templateCode,
            Instant createdFrom,
            Instant createdTo,
            int limit
    );

    List<MessageDelivery> findDeliveriesByIds(Long tenantId, Long sourceAppId, List<Long> deliveryIds);

    Optional<MessageDelivery> findDeliveryByProviderMessageId(Long tenantId, String providerCode, String providerMessageId);

    void saveInbox(InboxMessage inboxMessage);

    /** Creates one inbox effect for the current scoped delivery claim; retains any existing read/archive state. */
    boolean insertInboxIfAbsent(Long sourceAppId, Long requestId, Long expectedDeliveryVersion, InboxMessage inboxMessage);

    Optional<InboxMessage> findInboxById(Long tenantId, Long inboxId);

    List<InboxMessage> findInboxByRecipient(Long tenantId, RecipientType recipientType, String recipientId);

    long countInboxByRecipient(Long tenantId, RecipientType recipientType, String recipientId);

    long countUnreadInboxByRecipient(Long tenantId, RecipientType recipientType, String recipientId);

    List<InboxMessage> findInboxByRecipient(
            Long tenantId,
            RecipientType recipientType,
            String recipientId,
            int pageNo,
            int pageSize
    );

    List<InboxMessage> findUnreadInboxByRecipient(Long tenantId, RecipientType recipientType, String recipientId);
}
