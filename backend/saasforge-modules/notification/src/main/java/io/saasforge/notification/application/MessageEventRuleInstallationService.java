package io.saasforge.notification.application;

import io.saasforge.metadata.MetadataScope;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.common.id.MybatisPlusIdGenerator;
import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;
import io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort;
import io.saasforge.metadata.installation.NativeInstallationReference;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.metadatachange.application.MetadataWriteTransaction;
import io.saasforge.metadatachange.application.OwnedMetadataChangeService;
import io.saasforge.metadatachange.core.MetadataChangeCommand;
import io.saasforge.metadatachange.core.MetadataOperation;
import io.saasforge.metadatachange.core.MetadataRevision;
import io.saasforge.metadatachange.core.MetadataSnapshot;
import io.saasforge.metadatarelease.core.publication.MetadataInstallationSelection;
import io.saasforge.metadatarelease.core.publication.MetadataPublicationHead;
import io.saasforge.metadatarelease.port.publication.MetadataPublicationHeadRepository;
import io.saasforge.notification.adapter.metadata.MessageEventRuleMetadataSchema;
import io.saasforge.notification.adapter.metadata.MessageEventRuleMetadataSchema.Content;
import io.saasforge.notification.application.context.NotificationContextEnrichmentJsonCodec;
import io.saasforge.notification.application.recipient.RecipientStrategyBindingJsonCodec;
import io.saasforge.notification.domain.MessageEventRule;
import io.saasforge.notification.domain.MessageEventRuleStatus;
import io.saasforge.notification.domain.MessageTemplateStatus;
import io.saasforge.notification.port.MessageInstallationRepository;
import io.saasforge.notification.port.NotificationRepository;
import io.saasforge.security.SecurityContext;
import java.time.Clock;
import java.util.Objects;

/** Notification owns full rule validation, runtime projection, withdrawal and qualified selection restoration. */
public final class MessageEventRuleInstallationService {
    public record Prepared(NativeMetadataOwner owner, NativeInstallationReference reference, Content content, boolean enabled,
            Long entryAppId, Long operationTenantId) {
        public Prepared {
            Objects.requireNonNull(owner); Objects.requireNonNull(reference); Objects.requireNonNull(content);
            if (owner.scope().equals(MetadataScope.GLOBAL) || !Objects.equals(owner.appId(), entryAppId) || operationTenantId == null || operationTenantId <= 0)
                throw new IllegalArgumentException("MESSAGE_RULE_INSTALLATION_OWNER_INVALID");
        }
    }
    public record Projection(
            @tools.jackson.databind.annotation.JsonSerialize(using = tools.jackson.databind.ser.std.ToStringSerializer.class) Long ruleId,
            @tools.jackson.databind.annotation.JsonSerialize(using = tools.jackson.databind.ser.std.ToStringSerializer.class) Long headId,
            @tools.jackson.databind.annotation.JsonSerialize(using = tools.jackson.databind.ser.std.ToStringSerializer.class) Long authoredDraftRevisionId,
            @tools.jackson.databind.annotation.JsonSerialize(using = tools.jackson.databind.ser.std.ToStringSerializer.class) Long selectedRevisionId,
            MessageEventRuleStatus status) {
        public Projection {
            if (ruleId == null ? headId != null || authoredDraftRevisionId != null || selectedRevisionId != null || status != null
                    : ruleId <= 0 || headId == null || headId <= 0 || status == null
                        || authoredDraftRevisionId != null && authoredDraftRevisionId <= 0 || selectedRevisionId != null && selectedRevisionId <= 0)
                throw new IllegalArgumentException("Invalid exact rule projection");
        }
    }
    public record State(MetadataPublicationHead publication, MessageEventRule runtime) {
        public Projection projection() {
            return new Projection(runtime == null ? null : runtime.id(), publication == null ? null : publication.id(),
                    publication == null ? null : publication.draftRevisionId(), publication == null ? null : publication.publishedRevisionId(),
                    runtime == null ? null : runtime.status());
        }
    }
    public record Applied(Prepared preparation, State before, State after, Long revisionId) { }
    public record Source(MetadataRevision revision, Content content, boolean enabled) { }
    private final NotificationRepository runtime;
    private final MessageInstallationRepository installations;
    private final MetadataPublicationHeadRepository heads;
    private final OwnedMetadataChangeService history;
    private final MessageEventRuleMetadataSchema schema;
    private final MetadataOwnerAuthorizationPort ownership;
    private final MessageRuleValidator validator;
    private final Clock clock;
    private final ObjectMapper mapper = new tools.jackson.databind.json.JsonMapper();

    public MessageEventRuleInstallationService(NotificationRepository runtime, MessageInstallationRepository installations,
            MetadataPublicationHeadRepository heads, OwnedMetadataChangeService history, MessageEventRuleMetadataSchema schema,
            MetadataOwnerAuthorizationPort ownership, MessageRuleValidator validator, Clock clock) {
        this.runtime = Objects.requireNonNull(runtime); this.installations = Objects.requireNonNull(installations);
        this.heads = Objects.requireNonNull(heads); this.history = Objects.requireNonNull(history); this.schema = Objects.requireNonNull(schema);
        this.ownership = Objects.requireNonNull(ownership); this.validator = Objects.requireNonNull(validator); this.clock = Objects.requireNonNull(clock);
    }

    public Prepared prepare(SecurityContext original, NativeMetadataOwner owner, NativeInstallationReference reference, Content content,
            boolean enabled, MessageRuleTemplateLookup dependencyView) {
        requireOwner(original, owner, "notification:message:manage");
        var prepared = new Prepared(owner, reference, schema.content(snapshot(content)), enabled, original.appId(), original.tenantId());
        validate(original, prepared, dependencyView);
        var current = inspect(original, prepared);
        if (enabled && current.runtime() != null && current.runtime().status() == MessageEventRuleStatus.DISABLED) {
            throw new ApplicationException(ErrorType.CONFLICT, "MESSAGE_RULE_DISABLED", "Enable the rule through its native governance action first");
        }
        return prepared;
    }

    public void validate(SecurityContext original, Prepared prepared, MessageRuleTemplateLookup dependencyView) {
        requireContext(original, prepared, "notification:message:manage");
        var content = schema.content(snapshot(prepared.content()));
        validator.requireTarget(original, content.mqBindingCode());
        MessageRulePolicyCodec.validate(content.conditionPayload(), content.throttlePolicy(), content.idempotencyPolicy(), content.bizType(), content.bizId());
        validator.validateContract(content.triggerKey(), content.bizType(), content.bizId(), new TemplateBindingJsonCodec().parse(content.templateBindings()),
                new RecipientStrategyBindingJsonCodec().parse(content.recipientStrategy()),
                new NotificationContextEnrichmentJsonCodec().parse(content.contextEnrichments()), dependencyView);
    }

    public Source export(SecurityContext original, NativeMetadataOwner owner, String code, Long revisionId) {
        requireOwner(original, owner, "notification:message:read");
        var rule = runtime.findExactEventRuleByCode(owner.appId(), owner.tenantId(), code).orElseThrow(MessageEventRuleInstallationService::changed);
        var identity = MessageEventRulePublicationCoordinator.identity(rule);
        if (!heads.wasPublished(identity, revisionId)) throw new ApplicationException(ErrorType.CONFLICT, "MESSAGE_RULE_NOT_PUBLISHED", "Exact rule revision was never published");
        var revision = history.find(original, owner, identity, revisionId).orElseThrow(MessageEventRuleInstallationService::changed);
        if (revision.snapshot() == null) throw changed();
        var content = schema.content(revision.snapshot());
        if (!content.ruleCode().equals(code)) throw changed();
        return new Source(revision, content, rule.status() == MessageEventRuleStatus.ENABLED);
    }

    public Source exportVersion(SecurityContext original, NativeMetadataOwner owner, String code, long version) {
        requireOwner(original, owner, "notification:message:read");
        var rule = runtime.findExactEventRuleByCode(owner.appId(), owner.tenantId(), code).orElseThrow(MessageEventRuleInstallationService::changed);
        var revision = history.findVersion(original, owner, MessageEventRulePublicationCoordinator.identity(rule), version)
                .orElseThrow(MessageEventRuleInstallationService::changed);
        return export(original, owner, code, revision.id());
    }

    public void validateSource(SecurityContext original, NativeMetadataOwner owner, Source source) {
        requireOwner(original, owner, "notification:message:read");
        var content = source.content();
        MessageRulePolicyCodec.validate(content.conditionPayload(), content.throttlePolicy(), content.idempotencyPolicy(), content.bizType(), content.bizId());
        validator.validateContract(content.triggerKey(), content.bizType(), content.bizId(), new TemplateBindingJsonCodec().parse(content.templateBindings()),
                new RecipientStrategyBindingJsonCodec().parse(content.recipientStrategy()),
                new NotificationContextEnrichmentJsonCodec().parse(content.contextEnrichments()), runtimeTemplates(original, owner));
    }
    public void validateContent(SecurityContext original, NativeMetadataOwner owner, Content content, MessageRuleTemplateLookup dependencies) {
        requireOwner(original, owner, "notification:message:manage");
        content = schema.content(snapshot(content));
        validator.requireTarget(original, content.mqBindingCode());
        validator.validateContract(content.triggerKey(), content.bizType(), content.bizId(), new TemplateBindingJsonCodec().parse(content.templateBindings()),
                new RecipientStrategyBindingJsonCodec().parse(content.recipientStrategy()),
                new NotificationContextEnrichmentJsonCodec().parse(content.contextEnrichments()), dependencies);
    }

    public State inspect(SecurityContext original, Prepared prepared) {
        requireContext(original, prepared, "notification:message:read");
        var rule = runtime.findExactEventRuleByCode(prepared.owner().appId(), prepared.owner().tenantId(), prepared.content().ruleCode()).orElse(null);
        var state = new State(rule == null ? null : heads.find(MessageEventRulePublicationCoordinator.identity(rule)).orElse(null), rule);
        requireConsistent(original, prepared, state);
        return state;
    }

    public State lock(SecurityContext original, Prepared prepared) {
        MetadataWriteTransaction.requireWriteTransaction();
        requireContext(original, prepared, "notification:message:manage");
        installations.lockRuleCode(prepared.owner(), prepared.content().ruleCode());
        var rule = runtime.findExactEventRuleByCode(prepared.owner().appId(), prepared.owner().tenantId(), prepared.content().ruleCode()).orElse(null);
        if (rule != null) {
            runtime.lockExactEventRule(rule.appId(), rule.tenantId(), rule.id()).orElseThrow(MessageEventRuleInstallationService::changed);
            heads.lock(MessageEventRulePublicationCoordinator.identity(rule));
        }
        return inspect(original, prepared);
    }

    public Applied publish(SecurityContext original, Prepared prepared, State expected) {
        var before = lock(original, prepared);
        requireSame(before, expected);
        validate(original, prepared, runtimeTemplates(original, prepared.owner()));
        validator.requirePublishedTarget(original, prepared.content().mqBindingCode());
        if (prepared.enabled() && before.runtime() != null && before.runtime().status() == MessageEventRuleStatus.DISABLED) throw changed();
        var now = clock.instant();
        var seed = before.runtime() == null ? seed(original, prepared, MybatisPlusIdGenerator.nextId()) : before.runtime();
        var identity = MessageEventRulePublicationCoordinator.identity(seed);
        var latest = history.latest(original, prepared.owner(), identity).orElse(null);
        var revision = history.append(original, prepared.owner(), new MetadataChangeCommand(identity, latest == null ? 0 : latest.versionNo(),
                latest == null || latest.operation() == MetadataOperation.DELETE ? MetadataOperation.CREATE : MetadataOperation.UPDATE,
                snapshot(prepared.content()), null));
        var selection = new MetadataInstallationSelection(prepared.reference(), identity,
                before.publication() == null ? MybatisPlusIdGenerator.nextId() : before.publication().id(), before.publication(), revision.id(),
                MetadataInstallationSelection.Kind.INSTALL, original.actor().actorId(), original.appId(), original.tenantId(), now);
        var selected = schema.project(seed, revision.snapshot(), original.actor().actorId(), now);
        var status = prepared.enabled() ? MessageEventRuleStatus.ENABLED : MessageEventRuleStatus.DISABLED;
        if (before.runtime() != null) selected = seed.selectInstallationContent(selected, status, original.actor().actorId(), now);
        else if (!prepared.enabled()) selected = selected.disable(original.actor().actorId(), now);
        runtime.saveEventRule(selected);
        heads.selectInstallation(selection);
        installations.recordRuleSelection(selection, before.runtime(), selected);
        return new Applied(prepared, before, inspect(original, prepared), revision.id());
    }

    public State restore(SecurityContext original, Applied applied, State expected) {
        requireSame(applied.after(), expected);
        var before = applied.before().projection();
        if (expected.runtime() == null || expected.publication() == null) throw changed();
        var desired = new Projection(expected.runtime().id(), expected.publication().id(), before.authoredDraftRevisionId(), before.selectedRevisionId(),
                before.status() == null ? MessageEventRuleStatus.WITHDRAWN : before.status());
        return restore(original, applied.preparation(), expected, desired);
    }

    /** Only the immutable immediately preceding INSTALL action may supply a restoration projection. */
    public Projection restorationProjection(SecurityContext original, Prepared prepared, State current) {
        requireContext(original, prepared, "notification:message:manage");
        requireSame(inspect(original, prepared), current);
        if (current.runtime() == null || current.publication() == null) throw changed();
        var fact = installations.ruleRestoration(prepared.owner(), current.runtime().id(), current.publication(), prepared.reference())
                .orElseThrow(MessageEventRuleInstallationService::changed);
        if (!Objects.equals(current.publication().draftRevisionId(), fact.authoredDraftRevisionId())) throw changed();
        return new Projection(current.runtime().id(), current.publication().id(), fact.authoredDraftRevisionId(), fact.previousRevisionId(),
                fact.rootExisted() ? fact.previousStatus() : MessageEventRuleStatus.WITHDRAWN);
    }

    public void validateRestoration(SecurityContext original, Prepared prepared, State current, Projection desired) {
        validateRestoration(original, prepared, current, desired, runtimeTemplates(original, prepared.owner()));
    }

    /** Reads only the projection qualified by the native installation action, including an author's draft. */
    public java.util.Optional<Content> restorationSource(SecurityContext original, Prepared prepared, State current, Projection desired) {
        if (!restorationProjection(original, prepared, current).equals(desired)) throw changed();
        if (desired.selectedRevisionId() == null) return java.util.Optional.empty();
        var restored = restorationContent(original, prepared, current, desired);
        if (!heads.wasPublished(current.publication().identity(), desired.selectedRevisionId())) throw changed();
        return java.util.Optional.of(schema.content(schema.snapshot(restored)));
    }

    public void validateRestoration(SecurityContext original, Prepared prepared, State current, Projection desired, MessageRuleTemplateLookup dependencyView) {
        Objects.requireNonNull(dependencyView);
        var content = restorationSource(original, prepared, current, desired);
        if (content.isPresent()) {
            validate(original, new Prepared(prepared.owner(), prepared.reference(), content.orElseThrow(), desired.status() == MessageEventRuleStatus.ENABLED,
                    prepared.entryAppId(), prepared.operationTenantId()), dependencyView);
        }
    }

    public State restore(SecurityContext original, Prepared prepared, State expected, Projection desired) {
        var current = lock(original, prepared);
        requireSame(current, expected); validateRestoration(original, prepared, current, desired);
        var now = clock.instant();
        var content = restorationContent(original, prepared, current, desired);
        if (desired.status() == MessageEventRuleStatus.ENABLED) validator.requirePublishedTarget(original, content.mqBindingCode());
        var selection = new MetadataInstallationSelection(prepared.reference(), current.publication().identity(), current.publication().id(),
                current.publication(), desired.selectedRevisionId(), MetadataInstallationSelection.Kind.RESTORE, original.actor().actorId(),
                original.appId(), original.tenantId(), now);
        var restored = current.runtime().selectInstallationContent(content, desired.status(), original.actor().actorId(), now);
        runtime.saveEventRule(restored); heads.selectInstallation(selection);
        installations.recordRuleSelection(selection, current.runtime(), restored);
        var actual = inspect(original, prepared);
        if (!actual.projection().equals(desired)) throw changed();
        return actual;
    }

    private MessageEventRule restorationContent(SecurityContext original, Prepared prepared, State current, Projection desired) {
        var revisionId = desired.selectedRevisionId() != null ? desired.selectedRevisionId()
                : desired.status() == MessageEventRuleStatus.DRAFT ? desired.authoredDraftRevisionId() : null;
        if (revisionId == null) {
            if (desired.status() == MessageEventRuleStatus.DRAFT) throw changed();
            return current.runtime();
        }
        var revision = history.find(original, prepared.owner(), current.publication().identity(), revisionId)
                .orElseThrow(MessageEventRuleInstallationService::changed);
        if (revision.snapshot() == null) throw changed();
        return schema.project(current.runtime(), revision.snapshot(), original.actor().actorId(), clock.instant());
    }

    private MessageRuleTemplateLookup runtimeTemplates(SecurityContext original, NativeMetadataOwner owner) {
        return (code, channel) -> {
            var template = runtime.findExactPublishedTemplate(owner.appId(), owner.tenantId(), code, channel)
                    .or(() -> owner.tenantId() == null ? java.util.Optional.empty()
                            : runtime.findExactPublishedTemplate(owner.appId(), null, code, channel))
                    .filter(value -> value.status() == MessageTemplateStatus.PUBLISHED).orElseThrow(MessageEventRuleInstallationService::changed);
            var actualOwner = new NativeMetadataOwner(template.tenantId() == null ? MetadataScope.APP : MetadataScope.TENANT, template.appId(), template.tenantId());
            if (!Objects.equals(template.appId(), owner.appId()) || template.tenantId() != null && !Objects.equals(template.tenantId(), owner.tenantId())) throw changed();
            requireOwner(original, actualOwner, "notification:message:read");
            return MessageRuleTemplateLookup.Content.of(template);
        };
    }
    private MessageEventRule seed(SecurityContext original, Prepared prepared, Long id) {
        var value = prepared.content();
        return MessageEventRule.enabled(id, prepared.owner().appId(), prepared.owner().tenantId(), value.ruleCode(), value.ruleName(), value.triggerKey(),
                value.priority(), value.conditionPayload(), value.recipientStrategy(), value.templateBindings(), value.contextEnrichments(),
                value.throttlePolicy(), value.idempotencyPolicy(), value.bizType(), value.bizId(), original.actor().actorId(), clock.instant());
    }
    private MetadataSnapshot snapshot(Content content) { return schema.encode(2, mapper.valueToTree(content).toString()); }
    private void requireConsistent(SecurityContext original, Prepared prepared, State state) {
        if ((state.runtime() == null) != (state.publication() == null)) throw changed();
        if (state.runtime() == null) return;
        var selected = state.publication().publishedRevisionId();
        if (selected == null) {
            if (state.runtime().status() != MessageEventRuleStatus.DRAFT && state.runtime().status() != MessageEventRuleStatus.WITHDRAWN) throw changed();
        } else {
            var revision = history.find(original, prepared.owner(), state.publication().identity(), selected).orElseThrow(MessageEventRuleInstallationService::changed);
            if (revision.snapshot() == null || !schema.content(revision.snapshot()).equals(schema.content(schema.snapshot(state.runtime())))
                    || state.runtime().status() != MessageEventRuleStatus.ENABLED && state.runtime().status() != MessageEventRuleStatus.DISABLED) throw changed();
        }
    }
    private void requireContext(SecurityContext original, Prepared prepared, String permission) {
        if (!Objects.equals(original.appId(), prepared.entryAppId()) || !Objects.equals(original.tenantId(), prepared.operationTenantId())) throw changed();
        requireOwner(original, prepared.owner(), permission);
    }
    private void requireOwner(SecurityContext original, NativeMetadataOwner owner, String permission) {
        if (owner.scope().equals(MetadataScope.GLOBAL) || !Objects.equals(original.appId(), owner.appId())) throw changed();
        var allowed = ownership.requireAllowed(original, owner, permission);
        if (allowed == null || !allowed.owner().equals(owner)) throw changed();
    }
    private static void requireSame(State left, State right) { if (!Objects.equals(left, right)) throw changed(); }
    private static ApplicationException changed() { return new ApplicationException(ErrorType.CONFLICT, "MESSAGE_RULE_INSTALLATION_CHANGED", "Exact rule installation state changed"); }
}
