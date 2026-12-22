package io.saasforge.notification.adapter.retention;

import io.saasforge.notification.adapter.persistence.mybatis.InboxMessageMapper;
import io.saasforge.notification.adapter.persistence.mybatis.MessageDeliveryMapper;
import io.saasforge.notification.adapter.persistence.mybatis.MessageRequestMapper;
import io.saasforge.notification.port.NotificationSmsEffectPort;
import io.saasforge.retention.core.RetentionAction;
import io.saasforge.retention.core.RetentionResourceScope;
import io.saasforge.retention.core.RetentionCandidateBatch;
import io.saasforge.retention.core.RetentionClass;
import io.saasforge.retention.core.RetentionCleanupContext;
import io.saasforge.retention.core.RetentionCursor;
import io.saasforge.retention.core.RetentionMutationResult;
import io.saasforge.retention.core.RetentionPolicyView;
import io.saasforge.retention.port.RetentionCleanupContributor;

import java.time.Duration;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;

public final class NotificationDeleteRetentionContributor implements RetentionCleanupContributor {

    private final MessageRequestMapper requestMapper;
    private final MessageDeliveryMapper deliveryMapper;
    private final InboxMessageMapper inboxMapper;
    private final java.util.function.Supplier<io.saasforge.notification.port.NotificationHttpRetentionPort> httpRetention;
    private final Optional<NotificationSmsEffectPort> nativeSmsEffects;
    private final RetentionClass retentionClass;
    private final RetentionPolicyView policy;

    private NotificationDeleteRetentionContributor(
            MessageRequestMapper requestMapper,
            MessageDeliveryMapper deliveryMapper,
            InboxMessageMapper inboxMapper,
            RetentionClass retentionClass,
            int order,
            Duration age,
            java.util.function.Supplier<io.saasforge.notification.port.NotificationHttpRetentionPort> httpRetention,
            Optional<NotificationSmsEffectPort> nativeSmsEffects
    ) {
        this.nativeSmsEffects = Objects.requireNonNull(nativeSmsEffects);
        this.httpRetention=Objects.requireNonNull(httpRetention);
        this.requestMapper = Objects.requireNonNull(requestMapper, "requestMapper must not be null");
        this.deliveryMapper = Objects.requireNonNull(deliveryMapper, "deliveryMapper must not be null");
        this.inboxMapper = Objects.requireNonNull(inboxMapper, "inboxMapper must not be null");
        this.retentionClass = Objects.requireNonNull(retentionClass, "retentionClass must not be null");
        this.policy = new RetentionPolicyView(
                "notification-" + retentionClass.name().toLowerCase(Locale.ROOT),
                order,
                RetentionAction.DELETE,
                age,
                age,
                retentionClass == RetentionClass.REGULATED
        );
    }

    public static NotificationDeleteRetentionContributor operational(MessageRequestMapper requestMapper,MessageDeliveryMapper deliveryMapper,InboxMessageMapper inboxMapper) {
        return operational(requestMapper,deliveryMapper,inboxMapper,io.saasforge.notification.port.NotificationHttpRetentionPort::none);
    }
    public static NotificationDeleteRetentionContributor operational(MessageRequestMapper requestMapper,MessageDeliveryMapper deliveryMapper,InboxMessageMapper inboxMapper,
            java.util.function.Supplier<io.saasforge.notification.port.NotificationHttpRetentionPort> httpRetention) {
        return operational(requestMapper, deliveryMapper, inboxMapper, httpRetention, Optional.empty());
    }

    public static NotificationDeleteRetentionContributor operational(MessageRequestMapper requestMapper,
            MessageDeliveryMapper deliveryMapper, InboxMessageMapper inboxMapper,
            java.util.function.Supplier<io.saasforge.notification.port.NotificationHttpRetentionPort> httpRetention,
            Optional<NotificationSmsEffectPort> nativeSmsEffects) {
        return new NotificationDeleteRetentionContributor(requestMapper, deliveryMapper, inboxMapper, RetentionClass.OPERATIONAL,
                300, Duration.ofDays(180), httpRetention, nativeSmsEffects);
    }

    public static NotificationDeleteRetentionContributor security(MessageRequestMapper requestMapper,MessageDeliveryMapper deliveryMapper,InboxMessageMapper inboxMapper) {
        return security(requestMapper,deliveryMapper,inboxMapper,io.saasforge.notification.port.NotificationHttpRetentionPort::none);
    }
    public static NotificationDeleteRetentionContributor security(MessageRequestMapper requestMapper,MessageDeliveryMapper deliveryMapper,InboxMessageMapper inboxMapper,
            java.util.function.Supplier<io.saasforge.notification.port.NotificationHttpRetentionPort> httpRetention) {
        return security(requestMapper, deliveryMapper, inboxMapper, httpRetention, Optional.empty());
    }

    public static NotificationDeleteRetentionContributor security(MessageRequestMapper requestMapper,
            MessageDeliveryMapper deliveryMapper, InboxMessageMapper inboxMapper,
            java.util.function.Supplier<io.saasforge.notification.port.NotificationHttpRetentionPort> httpRetention,
            Optional<NotificationSmsEffectPort> nativeSmsEffects) {
        return new NotificationDeleteRetentionContributor(requestMapper, deliveryMapper, inboxMapper, RetentionClass.SECURITY,
                301, Duration.ofDays(730), httpRetention, nativeSmsEffects);
    }

    public static NotificationDeleteRetentionContributor regulated(MessageRequestMapper requestMapper,MessageDeliveryMapper deliveryMapper,InboxMessageMapper inboxMapper) {
        return regulated(requestMapper,deliveryMapper,inboxMapper,io.saasforge.notification.port.NotificationHttpRetentionPort::none);
    }
    public static NotificationDeleteRetentionContributor regulated(MessageRequestMapper requestMapper,MessageDeliveryMapper deliveryMapper,InboxMessageMapper inboxMapper,
            java.util.function.Supplier<io.saasforge.notification.port.NotificationHttpRetentionPort> httpRetention) {
        return regulated(requestMapper, deliveryMapper, inboxMapper, httpRetention, Optional.empty());
    }

    public static NotificationDeleteRetentionContributor regulated(MessageRequestMapper requestMapper,
            MessageDeliveryMapper deliveryMapper, InboxMessageMapper inboxMapper,
            java.util.function.Supplier<io.saasforge.notification.port.NotificationHttpRetentionPort> httpRetention,
            Optional<NotificationSmsEffectPort> nativeSmsEffects) {
        return new NotificationDeleteRetentionContributor(requestMapper, deliveryMapper, inboxMapper, RetentionClass.REGULATED,
                302, Duration.ofDays(1825), httpRetention, nativeSmsEffects);
    }

    @Override public String resourceTargetCode() { return "notification"; }
    @Override public RetentionResourceScope resourceScope() { return RetentionResourceScope.APP; }

    @Override
    public String targetCode() {
        return policy.targetCode();
    }

    @Override
    public int order() {
        return policy.order();
    }

    @Override
    public RetentionPolicyView policy() {
        return policy;
    }

    @Override
    public RetentionCandidateBatch findCandidates(
            RetentionCleanupContext context,
            RetentionCursor cursor,
            int limit
    ) {
        RetentionCleanupContext requiredContext = Objects.requireNonNull(context, "context must not be null");
        List<NotificationRetentionCandidateRow> rows = retentionClass == RetentionClass.REGULATED
                ? requestMapper.findDueRegulated(
                        requiredContext.tenantId(), requiredContext.sourceAppId(),
                        requiredContext.now(),
                        cursor == null ? null : cursor.eligibleAt(),
                        cursor == null ? null : cursor.resourceId(),
                        limit
                )
                : requestMapper.findDueByClass(
                        requiredContext.tenantId(), requiredContext.sourceAppId(),
                        retentionClass.name(),
                        requiredContext.cutoff(),
                        cursor == null ? null : cursor.eligibleAt(),
                        cursor == null ? null : cursor.resourceId(),
                        limit
                );
        return NotificationRetentionSupport.batch(rows, RetentionAction.DELETE, limit);
    }

    @Override
    public RetentionMutationResult apply(
            RetentionCleanupContext context,
            RetentionAction action,
            List<Long> resourceIds
    ) {
        RetentionCleanupContext requiredContext = Objects.requireNonNull(context, "context must not be null");
        NotificationRetentionSupport.requireAction(action, RetentionAction.DELETE, resourceIds);
        Instant cutoff = retentionClass == RetentionClass.REGULATED
                ? requiredContext.now()
                : requiredContext.cutoff();
        httpRetention.get().lockJobs(requiredContext.sourceAppId(),requiredContext.tenantId(),resourceIds);
        List<Long> lockedIds = requestMapper.lockDueRequests(
                requiredContext.tenantId(), requiredContext.sourceAppId(),
                retentionClass.name(),
                cutoff,
                retentionClass == RetentionClass.REGULATED,
                resourceIds
        );
        if (!lockedIds.isEmpty() && nativeSmsEffects.isPresent()) {
            lockedIds = withoutUnresolvedSmsEffects(requiredContext, lockedIds, nativeSmsEffects.get());
        }
        if (lockedIds.isEmpty()) {
            return RetentionMutationResult.deleted(0);
        }
        httpRetention.get().deleteKnownFacts(requiredContext.sourceAppId(),requiredContext.tenantId(),lockedIds);
        inboxMapper.deleteByRequestIds(requiredContext.tenantId(), requiredContext.sourceAppId(), lockedIds);
        deliveryMapper.deleteTerminalByRequestIds(requiredContext.tenantId(), requiredContext.sourceAppId(), cutoff, lockedIds);
        return RetentionMutationResult.deleted(requestMapper.deleteTerminalByIds(
                requiredContext.tenantId(), requiredContext.sourceAppId(),
                cutoff,
                lockedIds
        ));
    }

    private List<Long> withoutUnresolvedSmsEffects(RetentionCleanupContext context, List<Long> lockedIds,
            NotificationSmsEffectPort effects) {
        var protectedRequests = new HashSet<Long>();
        for (var claim : deliveryMapper.lockSmsDeliveryClaims(context.tenantId(), context.sourceAppId(), lockedIds, false)) {
            effects.find(context.tenantId(), context.sourceAppId(), claim.deliveryId(), claim.versionNo())
                    .filter(effect -> effect.confirmedResult() == null)
                    .ifPresent(effect -> protectedRequests.add(claim.requestId()));
        }
        return lockedIds.stream().filter(id -> !protectedRequests.contains(id)).toList();
    }

}
