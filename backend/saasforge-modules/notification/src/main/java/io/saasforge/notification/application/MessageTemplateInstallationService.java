package io.saasforge.notification.application;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.common.id.MybatisPlusIdGenerator;
import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;
import io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort;
import io.saasforge.metadata.installation.NativeInstallationReference;
import io.saasforge.metadata.installation.NativeInstallationJournal;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.metadatachange.application.MetadataWriteTransaction;
import io.saasforge.metadatachange.core.MetadataSnapshot;
import io.saasforge.metadatachange.core.MetadataSnapshotCodec;
import io.saasforge.notification.domain.MessageChannel;
import io.saasforge.notification.domain.MessageTemplate;
import io.saasforge.notification.domain.MessageTemplateDefinition;
import io.saasforge.notification.domain.MessageTemplatePublicationState;
import io.saasforge.notification.domain.MessageTemplatePublicationState.Projection;
import io.saasforge.notification.domain.MessageTemplatePublicationState.Row;
import io.saasforge.notification.domain.MessageTemplatePublicationState.Selection;
import io.saasforge.notification.domain.MessageTemplateStatus;
import io.saasforge.notification.port.MessageInstallationRepository;
import io.saasforge.notification.port.MessageInstallationRepository.TemplatePublication;
import io.saasforge.notification.port.NotificationRepository;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import java.time.Clock;
import java.util.EnumMap;
import java.util.Objects;

/** Full native channel selection, isolated preparation and qualified archival restoration. */
public final class MessageTemplateInstallationService {
    public record Prepared(NativeMetadataOwner owner, NativeInstallationReference reference, MessageTemplateDefinition definition,
            Long entryAppId, Long operationTenantId) {
        public Prepared {
            Objects.requireNonNull(owner); Objects.requireNonNull(reference); Objects.requireNonNull(definition);
            if (!Objects.equals(owner.appId(), entryAppId) || operationTenantId == null || operationTenantId <= 0)
                throw new IllegalArgumentException("Invalid template preparation owner");
        }
    }
    public record Applied(Prepared preparation, MessageTemplatePublicationState before, MessageTemplatePublicationState after, MessageTemplate published) { }
    public record Source(MessageTemplate template, MessageTemplateDefinition definition) { }
    private final NotificationRepository runtime;
    private final MessageInstallationRepository installations;
    private final MetadataOwnerAuthorizationPort ownership;
    private final MessageTemplateDefinitionValidator validator;
    private final MessageTemplateDefinitionCodec codec = new MessageTemplateDefinitionCodec();
    private final tools.jackson.databind.ObjectMapper mapper = new tools.jackson.databind.json.JsonMapper().rebuild().findAndAddModules().build();
    private final MetadataSnapshotCodec states = new MetadataSnapshotCodec(MetadataSnapshotCodec.MAXIMUM_PROJECTION_BYTES);
    private final Clock clock;
    private final NativeInstallationJournal journal;
    private final io.saasforge.notification.port.MessageTemplateInstallationFilePort files;

    public MessageTemplateInstallationService(NativeInstallationJournal journal, NotificationRepository runtime, MessageInstallationRepository installations,
            MetadataOwnerAuthorizationPort ownership, MessageTemplateDefinitionValidator validator, io.saasforge.notification.port.MessageTemplateInstallationFilePort files, Clock clock) {
        this.journal = Objects.requireNonNull(journal);
        this.runtime = Objects.requireNonNull(runtime); this.installations = Objects.requireNonNull(installations);
        this.ownership = Objects.requireNonNull(ownership); this.validator = Objects.requireNonNull(validator); this.files = Objects.requireNonNull(files); this.clock = Objects.requireNonNull(clock);
    }
    public Prepared prepare(SecurityContext original, NativeMetadataOwner owner, NativeInstallationReference reference, MessageTemplateDefinition definition) {
        requireOwner(original, owner, "notification:message:manage"); validator.validate(definition);
        var normalized = codec.normalize(definition);
        files.validate(original, owner, reference, normalized);
        return new Prepared(owner, reference, normalized, original.appId(), original.tenantId());
    }
    public void validate(SecurityContext original, Prepared prepared) { requireContext(original, prepared, "notification:message:manage"); validator.validate(prepared.definition()); files.validate(original, prepared.owner(), prepared.reference(), prepared.definition()); }
    public MetadataSnapshot content(MessageTemplateDefinition definition) { return codec.snapshot(definition); }
    public Source export(SecurityContext original, NativeMetadataOwner owner, String code, Long versionId) {
        requireOwner(original, owner, "notification:message:read");
        var template = runtime.findExactTemplate(owner.appId(), owner.tenantId(), code, versionId).orElseThrow(MessageTemplateInstallationService::changed);
        if (template.publishedAt() == null || template.status() == MessageTemplateStatus.DRAFT) throw changed();
        var definition = codec.normalize(MessageTemplateDefinition.of(template)); validator.validate(definition);
        return new Source(template, definition);
    }
    public Source exportBusinessVersion(SecurityContext original, NativeMetadataOwner owner, String code, int businessVersion) {
        requireOwner(original, owner, "notification:message:read");
        if (businessVersion <= 0) throw changed();
        var matches = runtime.findExactTemplateRows(owner.appId(), owner.tenantId(), code).stream()
                .filter(value -> value.businessVersion() == businessVersion).toList();
        if (matches.size() != 1) throw changed();
        return export(original, owner, code, matches.getFirst().id());
    }

    public Source exportSelected(SecurityContext original, NativeMetadataOwner resourceOwner, String code, MessageChannel channel) {
        requireOwner(original, resourceOwner, "notification:message:read");
        var selected = runtime.findExactPublishedTemplate(resourceOwner.appId(), resourceOwner.tenantId(), code, channel)
                .or(() -> resourceOwner.tenantId() == null ? java.util.Optional.empty()
                        : runtime.findExactPublishedTemplate(resourceOwner.appId(), null, code, channel))
                .filter(value -> value.status() == MessageTemplateStatus.PUBLISHED).orElseThrow(MessageTemplateInstallationService::changed);
        var owner = new NativeMetadataOwner(selected.tenantId() == null ? MetadataScope.APP : MetadataScope.TENANT, selected.appId(), selected.tenantId());
        if (!Objects.equals(owner.appId(), resourceOwner.appId()) || owner.tenantId() != null && !Objects.equals(owner.tenantId(), resourceOwner.tenantId())) throw changed();
        return export(original, owner, code, selected.id());
    }

    public Long identityId(SecurityContext original, NativeMetadataOwner owner, String code) {
        requireOwner(original, owner, "notification:message:read");
        var rows = runtime.findExactTemplateRows(owner.appId(), owner.tenantId(), code);
        if (rows.isEmpty() || rows.size() > 10000) throw changed();
        return rows.getFirst().id();
    }
    public MessageTemplatePublicationState inspect(SecurityContext original, Prepared prepared) {
        requireContext(original, prepared, "notification:message:read");
        var owner = prepared.owner(); var code = prepared.definition().templateCode();
        var rows = runtime.findExactTemplateRows(owner.appId(), owner.tenantId(), code);
        if (rows.size() > 10000) throw new ApplicationException(ErrorType.CONFLICT, "MESSAGE_TEMPLATE_HISTORY_LIMIT", "Template history exceeds installation inspection budget");
        var drafts = rows.stream().filter(value -> value.status() == MessageTemplateStatus.DRAFT).toList();
        var selection = new EnumMap<MessageChannel, Selection>(MessageChannel.class);
        for (var channel : MessageChannel.values()) {
            var template = runtime.findExactPublishedTemplate(owner.appId(), owner.tenantId(), code, channel)
                    .or(() -> owner.tenantId() == null ? java.util.Optional.empty() : runtime.findExactPublishedTemplate(owner.appId(), null, code, channel));
            if (template.isPresent()) {
                var value = template.orElseThrow();
                var actualOwner = new NativeMetadataOwner(value.tenantId() == null ? MetadataScope.APP : MetadataScope.TENANT, value.appId(), value.tenantId());
                requireOwner(original, actualOwner, "notification:message:read");
                selection.put(channel, new Selection(actualOwner, Row.of(value), content(MessageTemplateDefinition.of(value)).digest()));
            }
        }
        return new MessageTemplatePublicationState(rows.isEmpty() ? null : rows.getFirst().id(), rows.isEmpty() ? null : rows.getLast(),
                rows.stream().filter(value -> value.status() != MessageTemplateStatus.ARCHIVED).toList(), new Projection(drafts, selection));
    }
    public MessageTemplatePublicationState lock(SecurityContext original, Prepared prepared) {
        MetadataWriteTransaction.requireWriteTransaction(); requireContext(original, prepared, "notification:message:manage");
        if (prepared.owner().tenantId() != null) {
            var defaults = new NativeMetadataOwner(MetadataScope.APP, prepared.owner().appId(), null);
            requireOwner(original, defaults, "notification:message:read");
            installations.lockTemplateCode(defaults, prepared.definition().templateCode());
            runtime.lockExactTemplateRows(defaults.appId(), null, prepared.definition().templateCode());
        }
        installations.lockTemplateCode(prepared.owner(), prepared.definition().templateCode());
        runtime.lockExactTemplateRows(prepared.owner().appId(), prepared.owner().tenantId(), prepared.definition().templateCode());
        return inspect(original, prepared);
    }
    public Applied publish(SecurityContext original, Prepared prepared, MessageTemplatePublicationState expected) {
        var before = lock(original, prepared); requireSame(before, expected); validate(original, prepared);
        int businessVersion = before.latest() == null ? 1 : Math.addExact(before.latest().businessVersion(), 1);
        var published = MessageTemplate.installedPublication(MybatisPlusIdGenerator.nextId(), prepared.owner().appId(), prepared.owner().tenantId(),
                businessVersion, prepared.definition(), original.actor().actorId(), clock.instant());
        runtime.insertInstalledTemplatePublication(published);
        installations.recordTemplatePublication(new TemplatePublication(prepared.owner(), prepared.reference(), published.id(),
                stateDigest(before), before.projection(), original.actor().actorId(), original.appId(), original.tenantId(), published.publishedAt()), published);
        var actual = export(original, prepared.owner(), published.templateCode(), published.id()).template();
        files.bindPublished(original, prepared.owner(), prepared.reference(), actual);
        var after = inspect(original, prepared);
        if (!after.projection().authorDrafts().equals(before.projection().authorDrafts())) throw changed();
        for (var channel : published.channels()) {
            if (!Objects.equals(after.projection().selections().get(channel).row().id(), published.id())) throw changed();
        }
        journal.append(original, new NativeInstallationJournal.Fact(key(prepared), prepared.reference(), actual.id(),
                NativeInstallationJournal.Action.INSTALL, projectionJson(before.projection()), projectionJson(after.projection()), stateDigest(after)));
        return new Applied(prepared, before, after, actual);
    }
    public MessageTemplatePublicationState restore(SecurityContext original, Applied applied, MessageTemplatePublicationState expected) {
        requireSame(applied.after(), expected);
        return restore(original, applied.preparation(), applied.published().id(), expected, applied.before().projection());
    }
    public void validateRestoration(SecurityContext original, Prepared prepared, Long installedId, MessageTemplatePublicationState current, Projection desired) {
        requireContext(original, prepared, "notification:message:manage");
        var installation = journal.findInstallation(key(prepared), prepared.reference(), installedId).orElseThrow(MessageTemplateInstallationService::changed);
        if (!readProjection(projectionJson(desired)).equals(readProjection(installation.beforeProjectionJson()))
                || !readProjection(projectionJson(current.projection())).equals(readProjection(installation.afterProjectionJson()))) throw changed();
        var fact = installations.templatePublication(prepared.owner(), prepared.definition().templateCode(), installedId, prepared.reference())
                .orElseThrow(MessageTemplateInstallationService::changed);
        if (!fact.previousSelection().equals(desired) || !current.projection().authorDrafts().equals(desired.authorDrafts())) throw changed();
        var selected = export(original, prepared.owner(), prepared.definition().templateCode(), installedId).template();
        if (selected.status() != MessageTemplateStatus.PUBLISHED || selected.versionNo() != 0) throw changed();
        for (var channel : selected.channels()) {
            var selection = current.projection().selections().get(channel);
            if (selection == null || !Objects.equals(selection.row().id(), installedId) || !selection.owner().equals(prepared.owner())) throw changed();
        }
        for (var entry : desired.selections().entrySet()) {
            var previous = entry.getValue(); requireOwner(original, previous.owner(), "notification:message:read");
            var nativeVersion = runtime.findExactTemplate(previous.owner().appId(), previous.owner().tenantId(), prepared.definition().templateCode(), previous.row().id())
                    .orElseThrow(MessageTemplateInstallationService::changed);
            if (!Row.of(nativeVersion).equals(previous.row()) || !content(MessageTemplateDefinition.of(nativeVersion)).digest().equals(previous.contentDigest())
                    || !nativeVersion.supportsChannel(entry.getKey())) throw changed();
        }
    }
    public MessageTemplatePublicationState restore(SecurityContext original, Prepared prepared, Long installedId,
            MessageTemplatePublicationState expected, Projection desired) {
        var current = lock(original, prepared); requireSame(current, expected); validateRestoration(original, prepared, installedId, current, desired);
        var installed = export(original, prepared.owner(), prepared.definition().templateCode(), installedId).template();
        runtime.saveTemplate(installed.archive(original.actor().actorId(), clock.instant()));
        var archived = export(original, prepared.owner(), prepared.definition().templateCode(), installedId).template();
        if (!Objects.equals(archived.id(), installedId) || !Objects.equals(archived.appId(), prepared.owner().appId())
                || !Objects.equals(archived.tenantId(), prepared.owner().tenantId()) || !Objects.equals(archived.updatedBy(), original.actor().actorId())
                || archived.status() != MessageTemplateStatus.ARCHIVED || archived.versionNo() != 1) throw changed();
        var actual = inspect(original, prepared);
        if (!actual.projection().equals(desired)) throw changed();
        journal.append(original, new NativeInstallationJournal.Fact(key(prepared), prepared.reference(), installedId,
                NativeInstallationJournal.Action.RESTORE, projectionJson(current.projection()), projectionJson(actual.projection()), stateDigest(actual)));
        return actual;
    }
    private NativeInstallationJournal.Key key(Prepared prepared) {
        return new NativeInstallationJournal.Key("MESSAGE_TEMPLATE", prepared.owner(), prepared.definition().templateCode());
    }
    private String projectionJson(Projection value) { return mapper.valueToTree(value).toString(); }
    private tools.jackson.databind.JsonNode readProjection(String value) {
        try { return mapper.readTree(value); }
        catch (tools.jackson.core.JacksonException failure) { throw new IllegalStateException("Invalid native projection", failure); }
    }
    public String stateDigest(MessageTemplatePublicationState state) {
        return states.encode(1, mapper.valueToTree(state).toString(), java.util.Set.of("identityId", "latest", "ownedActiveRows", "projection")).digest();
    }
    private void requireContext(SecurityContext original, Prepared prepared, String permission) {
        if (!Objects.equals(original.appId(), prepared.entryAppId()) || !Objects.equals(original.tenantId(), prepared.operationTenantId())) throw changed();
        requireOwner(original, prepared.owner(), permission);
    }
    private void requireOwner(SecurityContext original, NativeMetadataOwner owner, String permission) {
        if (original == null || original.actor().actorType() != PrincipalType.SYS_USER || owner == null || owner.scope().equals(MetadataScope.GLOBAL)
                || !Objects.equals(original.appId(), owner.appId())) throw changed();
        var allowed = ownership.requireAllowed(original, owner, permission);
        if (allowed == null || !allowed.owner().equals(owner)) throw changed();
    }
    private static void requireSame(MessageTemplatePublicationState actual, MessageTemplatePublicationState expected) { if (!Objects.equals(actual, expected)) throw changed(); }
    private static ApplicationException changed() { return new ApplicationException(ErrorType.CONFLICT, "MESSAGE_TEMPLATE_INSTALLATION_CHANGED", "Exact template installation state changed"); }
}
