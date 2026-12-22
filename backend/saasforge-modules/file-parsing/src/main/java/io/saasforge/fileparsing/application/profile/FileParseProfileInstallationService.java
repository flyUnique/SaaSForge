package io.saasforge.fileparsing.application.profile;

import io.saasforge.metadata.MetadataScope;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.common.id.MybatisPlusIdGenerator;
import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.profile.FileParseProfile;
import io.saasforge.fileparsing.core.profile.FileParseProfileDefinition;
import io.saasforge.fileparsing.core.profile.FileParseProfileVersion;
import io.saasforge.fileparsing.core.profile.FileParseProfileSnapshots;
import io.saasforge.fileparsing.port.FileParseProfileInstallationRepository;
import io.saasforge.fileparsing.port.FileParseProfilePublication;
import io.saasforge.fileparsing.port.FileParseProfileRepository;
import io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort;
import io.saasforge.metadata.installation.NativeInstallationJournal;
import io.saasforge.metadata.installation.NativeInstallationReference;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Profile validation is independent of runtime requests; final publication consumes the complete frozen native state. */
public final class FileParseProfileInstallationService {
    public record Content(String profileCode, String displayName, String businessHandlerCode,
            FileParseProfileDefinition.InputPolicy inputPolicy, List<FileParseProfileDefinition.StageDefinition> stages,
            JsonNode outputSchema, FileParseProfileDefinition.QualityPolicy qualityPolicy,
            FileParseProfileDefinition.ReviewPolicy reviewPolicy, FileParseProfileDefinition.RetentionPolicy retentionPolicy) {
        public Content {
            text(profileCode, 128); text(displayName, 200); text(businessHandlerCode, 128);
            Objects.requireNonNull(inputPolicy); stages = List.copyOf(stages); Objects.requireNonNull(outputSchema);
            if (stages.stream().anyMatch(stage -> stage.frozenFlow() != null
                    || io.saasforge.fileparsing.core.quality.PostQualityConfiguration.rounds(stage).stream().anyMatch(round -> round.frozenFlow() != null)))
                throw new IllegalArgumentException("portable Profile cannot carry frozen Flow bindings");
            outputSchema = outputSchema.deepCopy(); Objects.requireNonNull(qualityPolicy); Objects.requireNonNull(reviewPolicy); Objects.requireNonNull(retentionPolicy);
        }
        @Override public JsonNode outputSchema() { return outputSchema.deepCopy(); }
        public static Content of(FileParseProfileDefinition definition) {
            return new Content(definition.profileCode(), definition.displayName(), definition.businessHandlerCode(), definition.inputPolicy(),
                    FileParseProfileSnapshots.logicalStages(definition.stages()), definition.outputSchema(), definition.qualityPolicy(), definition.reviewPolicy(), definition.retentionPolicy());
        }
        public FileParseProfileDefinition definition(Long appId, int version) {
            return new FileParseProfileDefinition(appId, profileCode, displayName, version, businessHandlerCode, inputPolicy, stages, outputSchema,
                    qualityPolicy, reviewPolicy, retentionPolicy);
        }
    }
    public record Row(Long id, int version, long counter, FileParseProfileVersion.Status status, String digest,
            String publishedDisplayName, Instant publishedAt, String publishedByType, Long publishedById, String publishedByReference, Instant updatedAt) { }
    public record Root(Long id, String code, String displayName, String businessHandlerCode, Long currentVersionId, FileParseProfile.Status status) { }
    public record Projection(Root profile, List<Row> drafts, Row current) { public Projection { drafts = List.copyOf(drafts); } }
    public record State(Long identityId, int latestVersion, FileParseProfileRepository.StoredProfile root, List<Row> rows, Projection projection) {
        public State { rows = List.copyOf(rows); Objects.requireNonNull(projection); }
    }
    public record Prepared(NativeMetadataOwner owner, NativeInstallationReference reference, Content content,
            Long entryAppId, Long operationTenantId, int targetVersion, String baselineDigest) {
        public Prepared {
            Objects.requireNonNull(owner); Objects.requireNonNull(reference); Objects.requireNonNull(content);
            if (!owner.scope().equals(MetadataScope.APP) || !owner.appId().equals(entryAppId) || operationTenantId == null || operationTenantId <= 0
                    || targetVersion < 1 || baselineDigest == null || !baselineDigest.matches("[0-9a-f]{64}")) throw changed();
        }
    }
    public record Applied(Prepared preparation, State before, State after, FileParseProfileVersion published) { }
    public record Source(FileParseProfileInstallationRepository.Publication publication, Content content) { }

    private final FileParseProfileRepository repository;
    private final FileParseProfileInstallationRepository publications;
    private final FileParseProfileDefinitionValidator validator;
    private final MetadataOwnerAuthorizationPort authority;
    private final NativeInstallationJournal journal;
    private final ObjectMapper mapper;
    private final Clock clock;

    public FileParseProfileInstallationService(FileParseProfileRepository repository, FileParseProfileInstallationRepository publications,
            FileParseProfileDefinitionValidator validator, MetadataOwnerAuthorizationPort authority, NativeInstallationJournal journal, ObjectMapper mapper, Clock clock) {
        this.repository = Objects.requireNonNull(repository); this.publications = Objects.requireNonNull(publications); this.validator = Objects.requireNonNull(validator);
        this.authority = Objects.requireNonNull(authority); this.journal = Objects.requireNonNull(journal);
        this.mapper = JsonContractSupport.strictCopy(Objects.requireNonNull(mapper)).rebuild().findAndAddModules().build(); this.clock = Objects.requireNonNull(clock);
    }
    public Source export(SecurityContext original, NativeMetadataOwner owner, String code, Long versionId) {
        requireOwner(original, owner, "file-parsing:profile:read"); text(code, 128);
        var source = publications.findPublication(owner.appId(), code, versionId).orElseThrow(FileParseProfileInstallationService::changed);
        var version = source.stored().version();
        var definition = nativeDefinition(source);
        if (!FileParseProfileSnapshots.matchesPublishedContent(source.publishedSnapshot(), version.contentHash(), definition.toSnapshotJson(mapper))
                || !version.contentHash().equals(CanonicalJson.sha256Hex(validator.freezeImplementations(definition).toSnapshotJson(mapper)))) throw changed();
        return new Source(source, Content.of(definition));
    }
    private FileParseProfileDefinition nativeDefinition(FileParseProfileInstallationRepository.Publication source) {
        var version = source.stored().version();
        return new FileParseProfileDefinition(version.appId(), version.profileCode(), source.displayName(), version.versionNo(),
                version.businessHandlerCode(), version.inputPolicy(), version.stageConfig(), version.outputSchema(),
                version.qualityPolicy(), version.reviewPolicy(), version.retentionPolicy());
    }
    public Source exportVersion(SecurityContext original, NativeMetadataOwner owner, String code, int version) {
        requireOwner(original, owner, "file-parsing:profile:read");
        var selected = repository.findVersion(owner.appId(), code, version).orElseThrow(FileParseProfileInstallationService::changed);
        return export(original, owner, code, selected.profileVersionId());
    }
    public Prepared prepare(SecurityContext original, NativeMetadataOwner owner, NativeInstallationReference reference, Content content) {
        var before = validateDefinition(original, owner, content);
        return new Prepared(owner, reference, content, original.appId(), original.tenantId(), Math.addExact(before.latestVersion(), 1), stateDigest(before));
    }
    /** Only native registry contracts and bounded schema/policy checks; never calls a runtime processor or remote service. */
    public State validateDefinition(SecurityContext original, NativeMetadataOwner owner, Content content) {
        requireOwner(original, owner, "file-parsing:profile:publish");
        var before = inspect(original, owner, content.profileCode());
        if (before.root() != null && !before.root().profile().businessHandlerCode().equals(content.businessHandlerCode())) throw changed();
        if (before.projection().current() != null) export(original, owner, content.profileCode(), before.projection().current().id());
        int targetVersion = Math.addExact(before.latestVersion(), 1);
        validator.validate(content.definition(owner.appId(), targetVersion));
        return before;
    }
    public State inspect(SecurityContext original, NativeMetadataOwner owner, String code) {
        requireOwner(original, owner, "file-parsing:profile:publish"); text(code, 128);
        return inspectRows(owner, code, repository.findStoredProfile(owner.appId(), code).orElse(null), false);
    }
    public State lock(SecurityContext original, Prepared prepared) {
        requirePrepared(original, prepared); writeTransaction(); journal.lock(key(prepared));
        return inspectRows(prepared.owner(), prepared.content().profileCode(), publications.lockProfile(prepared.owner().appId(), prepared.content().profileCode()).orElse(null), true);
    }
    private State inspectRows(NativeMetadataOwner owner, String code, FileParseProfileRepository.StoredProfile stored, boolean lock) {
        if (stored == null) return new State(null, 0, null, List.of(), new Projection(null, List.of(), null));
        var profile = stored.profile();
        long count = repository.countHistory(owner.appId(), profile.profileId());
        if (count > 10_000) throw changed();
        var rows = new ArrayList<Row>();
        for (int offset = 0; offset < count; offset += 100) {
            for (var history : publications.pageHistory(owner.appId(), profile.profileId(), code, offset, 100, lock)) {
                var version = history.stored().version();
                if (!version.appId().equals(owner.appId()) || !version.profileId().equals(profile.profileId()) || !version.profileCode().equals(code)) throw changed();
                rows.add(new Row(version.profileVersionId(), version.versionNo(), history.stored().rowVersionNo(), version.status(), digest(version),
                        history.publishedDisplayName(), history.publishedAt(), history.publishedByType(), history.publishedById(), history.publishedByReference(), history.stored().updatedAt()));
            }
        }
        if (rows.size() != count || rows.stream().map(Row::id).distinct().count() != count
                || repository.countHistory(owner.appId(), profile.profileId()) != count) throw changed();
        var root = profile.status() == FileParseProfile.Status.WITHDRAWN ? null
                : new Root(profile.profileId(), code, profile.displayName(), profile.businessHandlerCode(), profile.currentVersionId(), profile.status());
        var selected = profile.currentVersionId() == null ? null : rows.stream().filter(row -> row.id().equals(profile.currentVersionId())).findFirst().orElseThrow(FileParseProfileInstallationService::changed);
        if (profile.status() == FileParseProfile.Status.WITHDRAWN && profile.currentVersionId() != null
                || selected != null && selected.status() != FileParseProfileVersion.Status.PUBLISHED
                || profile.status() == FileParseProfile.Status.ACTIVE && selected == null) throw changed();
        return new State(profile.profileId(), rows.stream().mapToInt(Row::version).max().orElse(0), stored, rows,
                new Projection(root, rows.stream().filter(row -> row.status() == FileParseProfileVersion.Status.DRAFT).toList(), selected));
    }
    public Applied publish(SecurityContext original, Prepared prepared, State expected) {
        requirePrepared(original, prepared);
        var before = lock(original, prepared);
        if (!before.equals(expected) || !prepared.baselineDigest().equals(stateDigest(before)) || prepared.targetVersion() != before.latestVersion() + 1) throw changed();
        var content = prepared.content(); var definition = content.definition(prepared.owner().appId(), prepared.targetVersion());
        validator.validate(definition);
        definition = validator.freezeImplementations(definition);
        Long rootId = before.identityId() == null ? MybatisPlusIdGenerator.nextId() : before.identityId();
        Long versionId = MybatisPlusIdGenerator.nextId();
        var version = FileParseProfileVersion.published(prepared.owner().appId(), content.profileCode(), prepared.targetVersion(), content.businessHandlerCode(), definition,
                CanonicalJson.sha256Hex(definition.toSnapshotJson(mapper))).withProfileId(rootId).withProfileVersionId(versionId);
        var profile = new FileParseProfile(rootId, prepared.owner().appId(), content.profileCode(), content.displayName(), content.businessHandlerCode(), versionId, FileParseProfile.Status.ACTIVE);
        var publication = FileParseProfilePublication.user(original); var now = clock.instant();
        publications.insertPublication(profile, version, publication, now);
        if (before.root() != null && !publications.replaceProfile(before.root(), profile, publication, now)) throw changed();
        var after = inspect(original, prepared.owner(), content.profileCode());
        if (!contentDigest(export(original, prepared.owner(), content.profileCode(), versionId).content()).equals(contentDigest(content))) throw changed();
        journal.append(original, new NativeInstallationJournal.Fact(key(prepared), prepared.reference(), versionId, NativeInstallationJournal.Action.INSTALL,
                projectionJson(before.projection()), projectionJson(after.projection()), stateDigest(after)));
        return new Applied(prepared, before, after, version);
    }
    public void validateRestoration(SecurityContext original, Prepared prepared, Long installedId, State current, Projection desired) {
        requirePrepared(original, prepared);
        var fact = journal.findInstallation(key(prepared), prepared.reference(), installedId).orElseThrow(FileParseProfileInstallationService::changed);
        if (!fact.afterStateDigest().equals(stateDigest(current)) || !fact.afterProjectionJson().equals(projectionJson(current.projection()))
                || !fact.beforeProjectionJson().equals(projectionJson(desired)) || current.projection().current() == null
                || !current.projection().current().id().equals(installedId)) throw changed();
        if (desired.current() != null) {
            var source = export(original, prepared.owner(), prepared.content().profileCode(), desired.current().id());
            if (source.publication().stored().version().status() != FileParseProfileVersion.Status.PUBLISHED
                    || source.publication().stored().rowVersionNo() != desired.current().counter()) throw changed();
            validator.validate(nativeDefinition(source.publication()));
        }
    }
    public State restore(SecurityContext original, Prepared prepared, Long installedId, State expected, Projection desired) {
        var before = lock(original, prepared);
        if (!before.equals(expected)) throw changed();
        validateRestoration(original, prepared, installedId, before, desired);
        var existing = before.root().profile();
        var root = desired.profile();
        var restored = root == null ? new FileParseProfile(existing.profileId(), existing.appId(), existing.profileCode(), existing.displayName(), existing.businessHandlerCode(), null, FileParseProfile.Status.WITHDRAWN)
                : new FileParseProfile(root.id(), existing.appId(), root.code(), root.displayName(), root.businessHandlerCode(), root.currentVersionId(), root.status());
        var publication = FileParseProfilePublication.user(original); var now = clock.instant();
        if (!publications.retirePublication(prepared.owner().appId(), existing.profileId(), installedId, before.projection().current().counter(), publication, now)
                || !publications.replaceProfile(before.root(), restored, publication, now)) throw changed();
        var after = inspect(original, prepared.owner(), existing.profileCode());
        if (!after.projection().equals(desired)) throw changed();
        journal.append(original, new NativeInstallationJournal.Fact(key(prepared), prepared.reference(), installedId, NativeInstallationJournal.Action.RESTORE,
                projectionJson(before.projection()), projectionJson(after.projection()), stateDigest(after)));
        return after;
    }
    public String stateDigest(State state) { return digest(state); }
    public String contentDigest(Content content) { return digest(content); }
    public String projectionJson(Projection projection) { return JsonContractSupport.canonicalJson(mapper.valueToTree(projection)); }
    private String digest(Object value) { return CanonicalJson.sha256Hex(mapper.valueToTree(value)); }
    private NativeInstallationJournal.Key key(Prepared prepared) { return new NativeInstallationJournal.Key("FILE_PARSE_PROFILE", prepared.owner(), prepared.content().profileCode()); }
    private void requirePrepared(SecurityContext original, Prepared prepared) {
        requireOwner(original, prepared.owner(), "file-parsing:profile:publish");
        if (!original.appId().equals(prepared.entryAppId()) || !original.tenantId().equals(prepared.operationTenantId())) throw changed();
    }
    private void requireOwner(SecurityContext original, NativeMetadataOwner owner, String permission) {
        if (original == null || original.actor().actorType() != PrincipalType.SYS_USER || owner == null || !owner.scope().equals(MetadataScope.APP) || !original.appId().equals(owner.appId())) throw changed();
        var allowed = authority.requireAllowed(original, owner, permission);
        if (allowed == null || !allowed.owner().equals(owner)) throw changed();
    }
    private static void writeTransaction() { if (!TransactionSynchronizationManager.isActualTransactionActive() || TransactionSynchronizationManager.isCurrentTransactionReadOnly()) throw changed(); }
    private static void text(String value, int limit) { if (value == null || value.isBlank() || !value.equals(value.trim()) || value.length() > limit) throw changed(); }
    private static IllegalStateException changed() { return new IllegalStateException("FILE_PARSE_PROFILE_INSTALLATION_CONFLICT"); }
}
