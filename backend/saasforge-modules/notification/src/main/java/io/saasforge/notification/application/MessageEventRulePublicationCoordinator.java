package io.saasforge.notification.application;

import io.saasforge.common.id.MybatisPlusIdGenerator;
import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;
import io.saasforge.metadatachange.core.MetadataChangeCommand;
import io.saasforge.metadatachange.core.MetadataIdentity;
import io.saasforge.metadatachange.core.MetadataOperation;
import io.saasforge.metadatachange.core.MetadataRevision;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.metadatachange.port.MetadataChangeRecorder;
import io.saasforge.metadatachange.port.MetadataRevisionRepository;
import io.saasforge.metadatarelease.core.publication.MetadataPublicationHead;
import io.saasforge.metadatarelease.port.publication.MetadataPublicationHeadRepository;
import io.saasforge.notification.adapter.metadata.MessageEventRuleMetadataAccessPolicy;
import io.saasforge.notification.adapter.metadata.MessageEventRuleMetadataSchema;
import io.saasforge.notification.domain.MessageEventRule;
import io.saasforge.notification.domain.MessageEventRuleStatus;
import io.saasforge.notification.port.NotificationRepository;
import io.saasforge.security.SecurityContext;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.LinkedHashMap;
import java.util.Objects;
import java.util.function.Consumer;

/** Coordinates one content history with the native event-routing projection. Caller owns the transaction. */
public class MessageEventRulePublicationCoordinator {
    private final NotificationRepository runtime;
    private final MetadataPublicationHeadRepository heads;
    private final MetadataRevisionRepository history;
    private final MetadataChangeRecorder recorder;
    private final MessageEventRuleMetadataSchema schema;
    private final MessageEventRuleMetadataAccessPolicy access;
    private final Clock clock;
    public MessageEventRulePublicationCoordinator(NotificationRepository runtime, MetadataPublicationHeadRepository heads,
            MetadataRevisionRepository history, MetadataChangeRecorder recorder, MessageEventRuleMetadataSchema schema,
            MessageEventRuleMetadataAccessPolicy access, Clock clock) {
        this.runtime = runtime; this.heads = heads; this.history = history; this.recorder = recorder; this.schema = schema;
        this.access = access; this.clock = clock;
    }
    public MessageEventRule create(SecurityContext context, MessageEventRule rule) {
        access.requireWrite(context, identity(rule));
        var withdrawn = runtime.findExactEventRuleByCode(rule.appId(), rule.tenantId(), rule.ruleCode())
                .filter(existing -> existing.status() == MessageEventRuleStatus.WITHDRAWN).orElse(null);
        if (withdrawn != null) {
            access.requireWrite(context, identity(withdrawn));
            var locked = runtime.lockExactEventRule(withdrawn.appId(), withdrawn.tenantId(), withdrawn.id()).orElseThrow(MessageEventRulePublicationCoordinator::notFound);
            var head = heads.lock(identity(locked)).orElseThrow(MessageEventRulePublicationCoordinator::notFound);
            if (!head.empty() || locked.status() != MessageEventRuleStatus.WITHDRAWN) throw changed();
            var draft = locked.stageAuthorDraft(schema.project(locked, schema.snapshot(rule), context.actor().actorId(), clock.instant()), context.actor().actorId(), clock.instant());
            runtime.saveEventRule(draft);
            stage(context, draft, head, head.versionNo(), MetadataOperation.UPDATE);
            return draft;
        }
        var draft = rule.asDraft();
        runtime.saveEventRule(draft);
        stage(context, draft, null, 0, MetadataOperation.CREATE);
        return draft;
    }
    public MessageEventRule update(SecurityContext context, MessageEventRule draft, long expectedVersion) {
        access.requireWrite(context, identity(draft));
        runtime.lockExactEventRule(draft.appId(), draft.tenantId(), draft.id()).orElseThrow(MessageEventRulePublicationCoordinator::notFound);
        var head = heads.find(identity(draft)).orElseThrow(MessageEventRulePublicationCoordinator::notFound);
        stage(context, draft, head, expectedVersion, MetadataOperation.UPDATE);
        return draft;
    }
    private void stage(SecurityContext context, MessageEventRule draft, MetadataPublicationHead current, long expected, MetadataOperation operation) {
        if (expected < 0 || (current == null ? 0 : current.versionNo()) != expected) throw changed();
        var identity = identity(draft);
        long contentVersion = identity.scope() == MetadataScope.APP ? history.currentAppVersion(identity.appId(), identity.resourceType(), identity.resourceKey())
                : history.currentTenantVersion(identity.appId(), identity.tenantId(), identity.resourceType(), identity.resourceKey());
        var revision = recorder.append(context, new MetadataChangeCommand(identity, contentVersion, operation, schema.snapshot(draft), null));
        heads.stage(new MetadataPublicationHead(current == null ? MybatisPlusIdGenerator.nextId() : current.id(), identity,
                revision.id(), current == null ? null : current.publishedRevisionId(), Math.addExact(expected, 1)), expected);
    }
    public MetadataPublicationHead head(SecurityContext context, MessageEventRule rule) {
        access.requireRead(context, identity(rule));
        return heads.find(identity(rule)).orElseThrow(MessageEventRulePublicationCoordinator::notFound);
    }
    public MessageEventRule editable(SecurityContext context, MessageEventRule rule) {
        return editable(rule, head(context, rule));
    }
    private MessageEventRule editable(MessageEventRule rule, MetadataPublicationHead head) {
        var revision = revision(head.identity(), head.latestRevisionId());
        return schema.project(rule, revision.snapshot(), revision.changedBy(), revision.changedAt());
    }
    public record RuntimeSelection(MessageEventRule rule, Long revisionId) { }
    /** Caller holds the notification admission transaction; publication uses this same native rule lock. */
    @org.springframework.transaction.annotation.Transactional(propagation = org.springframework.transaction.annotation.Propagation.NESTED)
    public RuntimeSelection runtimeSelection(SecurityContext context, MessageEventRule observed) {
        if (!context.appId().equals(observed.appId()) || observed.tenantId() != null && !context.tenantId().equals(observed.tenantId())) throw changed();
        var current = runtime.lockExactEventRule(observed.appId(), observed.tenantId(), observed.id()).orElseThrow(StaleSelection::new);
        if (current.status() != MessageEventRuleStatus.ENABLED || !Objects.equals(current.versionNo(), observed.versionNo())) throw new StaleSelection();
        var head = heads.find(identity(current)).orElseThrow(MessageEventRulePublicationCoordinator::changed);
        if (head.publishedRevisionId() == null) throw changed();
        var revision = revision(identity(current), head.publishedRevisionId());
        if (!schema.content(schema.snapshot(current)).equals(schema.content(revision.snapshot()))) throw changed();
        return new RuntimeSelection(current, revision.id());
    }

    /** Nested rollback releases the attempted rule lock before the outer admission reselects. */
    static final class StaleSelection extends RuntimeException {
        StaleSelection() { super("Published notification rule changed before admission"); }
    }

    public MessageEventRulePage list(ListMessageEventRulesQuery query) {
        var context = query.context();
        access.requireRead(context, new MetadataIdentity(query.ownerScope() == MetadataScope.APP ? MetadataScope.APP : MetadataScope.TENANT, context.appId(), io.saasforge.notification.application.NotificationMetadataOwners.owner(query.ownerScope(), context).tenantId(), "MESSAGE_EVENT_RULE", "catalog"));
        return new MessageEventRulePage(runtime.findEventRules(context.appId(), io.saasforge.notification.application.NotificationMetadataOwners.owner(query.ownerScope(), context).tenantId(), query.keyword(), query.status(), query.pageNo(), query.pageSize()),
                runtime.countEventRules(context.appId(), io.saasforge.notification.application.NotificationMetadataOwners.owner(query.ownerScope(), context).tenantId(), query.keyword(), query.status()));
    }

    public Map<Long, MetadataPublicationHead> heads(SecurityContext context, List<MessageEventRule> rules) {
        var result = new LinkedHashMap<Long, MetadataPublicationHead>();
        for (boolean appScope : List.of(true, false)) {
            var identities = rules.stream().filter(rule -> (rule.tenantId() == null) == appScope).map(MessageEventRulePublicationCoordinator::identity).toList();
            identities.forEach(identity -> access.requireRead(context, identity));
            for (int offset = 0; offset < identities.size(); offset += 100) {
                for (var head : heads.findAll(identities.subList(offset, Math.min(offset + 100, identities.size())))) result.put(Long.parseLong(head.identity().resourceKey()), head);
            }
        }
        return Map.copyOf(result);
    }
    public MessageEventRule publish(SecurityContext context, Long ruleId, Long ownerTenantId, Long revisionId,
            String expectedContentRevision, Consumer<MessageEventRule> validate) {
        var identity = identity(context.appId(), ownerTenantId, ruleId);
        access.requireWrite(context, identity);
        var current = runtime.lockExactEventRule(context.appId(), ownerTenantId, ruleId).orElseThrow(MessageEventRulePublicationCoordinator::notFound);
        var head = heads.find(identity).orElseThrow(MessageEventRulePublicationCoordinator::notFound);
        if (!Objects.equals(head.draftRevisionId(), revisionId)) throw changed();
        var revision = revision(identity, revisionId);
        if (!Objects.equals(revision.contentRevision(), expectedContentRevision)) throw changed();
        var draft = schema.project(current, revision.snapshot(), revision.changedBy(), revision.changedAt());
        validate.accept(draft);
        var now = clock.instant();
        var published = current.publishContent(draft, context.actor().actorId(), now);
        runtime.saveEventRule(published);
        heads.publish(new MetadataPublicationHead(head.id(), identity, null, revisionId, head.versionNo() + 1), revisionId,
                head.versionNo(), context.actor().actorId(), now);
        return published;
    }
    public MessageEventRule setEnabled(SecurityContext context, MetadataScope ownerScope, Long ruleId, boolean enabled, Consumer<MessageEventRule> validate) {
        var identity = identity(context.appId(), io.saasforge.notification.application.NotificationMetadataOwners.owner(ownerScope, context).tenantId(), ruleId);
        access.requireWrite(context, identity);
        var current = runtime.lockExactEventRule(context.appId(), io.saasforge.notification.application.NotificationMetadataOwners.owner(ownerScope, context).tenantId(), ruleId).orElseThrow(MessageEventRulePublicationCoordinator::notFound);
        var head = heads.find(identity).orElseThrow(MessageEventRulePublicationCoordinator::notFound);
        if (head.publishedRevisionId() == null || current.status() == MessageEventRuleStatus.DRAFT) throw changed();
        if (enabled) validate.accept(current);
        var next = enabled ? current.enable(context.actor().actorId(), clock.instant()) : current.disable(context.actor().actorId(), clock.instant());
        if (next != current) {
            runtime.saveEventRule(next);
            runtime.verifyEventRuleStatusTransition(current, next, head.publishedRevisionId(), context, next.updatedAt());
        }
        return editable(context, next);
    }
    private MetadataRevision revision(MetadataIdentity identity, Long id) {
        return (identity.scope() == MetadataScope.APP ? history.findApp(identity.appId(), identity.resourceType(), identity.resourceKey(), id)
                : history.findTenant(identity.appId(), identity.tenantId(), identity.resourceType(), identity.resourceKey(), id)).orElseThrow(MessageEventRulePublicationCoordinator::notFound);
    }
    public static MetadataIdentity identity(MessageEventRule rule) { return identity(rule.appId(), rule.tenantId(), rule.id()); }
    public static MetadataIdentity identity(Long appId, Long tenantId, Long ruleId) {
        if (ruleId == null || ruleId <= 0) throw new IllegalArgumentException("Positive event rule ID required");
        return new MetadataIdentity(tenantId == null ? MetadataScope.APP : MetadataScope.TENANT, appId, tenantId, "MESSAGE_EVENT_RULE", ruleId.toString());
    }
    private static ApplicationException changed() { return new ApplicationException(ErrorType.CONFLICT, "NOTIFICATION_RULE_PUBLICATION_CONFLICT", "Event rule changed or has no published version"); }
    private static ApplicationException notFound() { return new ApplicationException(ErrorType.NOT_FOUND, "NOTIFICATION_RULE_NOT_FOUND", "Event rule not found"); }
}
