package io.saasforge.agent.application.definition;

import io.saasforge.agent.application.security.AgentCallerContexts;
import java.util.Set;

import io.saasforge.metadata.MetadataScope;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.agent.core.crypto.AgentCanonicalJson;
import io.saasforge.agent.core.definition.AgentAuthorPresentation;
import io.saasforge.agent.core.definition.AgentDefinition;
import io.saasforge.agent.core.definition.AgentDefinitionStatus;
import io.saasforge.agent.core.definition.AgentDependencyFacts;
import io.saasforge.agent.core.definition.AgentRelease;
import io.saasforge.agent.core.definition.AgentReleaseCapabilityBinding;
import io.saasforge.agent.core.definition.AgentReleaseContent;
import io.saasforge.agent.core.definition.AgentReleaseContentHasher;
import io.saasforge.agent.core.definition.AgentReleaseSkillBinding;
import io.saasforge.agent.core.definition.AgentReleaseSnapshot;
import io.saasforge.agent.core.definition.AgentReleaseStatus;
import io.saasforge.agent.core.definition.AgentReleaseValidator;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.agent.core.skill.AgentSkillReleaseSnapshot;
import io.saasforge.agent.core.support.AgentContracts;
import io.saasforge.agent.port.metadata.AgentDefinitionRepository;
import io.saasforge.agent.port.metadata.AgentPublicationSelectionPort;
import io.saasforge.agent.port.metadata.AgentPublicationDisposition;
import io.saasforge.agent.port.metadata.AgentModelProfileCompatibilityPort;
import io.saasforge.agent.port.metadata.AgentReleaseRepository;
import io.saasforge.agent.port.metadata.AgentReleaseResourcePort;
import io.saasforge.agent.port.metadata.AgentReleasePublicationFilePort;
import io.saasforge.agent.port.metadata.AgentReleasePublicationFilePort.Request;
import io.saasforge.agent.port.metadata.AgentReleasePublicationFilePort.Operation;
import io.saasforge.common.id.MybatisPlusIdGenerator;
import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort;
import io.saasforge.metadata.installation.NativeInstallationJournal;
import io.saasforge.metadata.installation.NativeInstallationReference;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.metadata.installation.NativePublicationHistory;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import java.time.Clock;
import java.util.List;
import java.util.Objects;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Original caller and explicit native owner remain distinct throughout publication. */
public final class AgentReleaseInstallationService {
    public record Definition(String code, String name, String description, AgentReleaseContent content,
            List<AgentReleaseCapabilityBinding> capabilities, List<AgentReleaseSkillBinding> skills) {
        public Definition {
            code = AgentContracts.requireNonBlank(code, "code");
            name = AgentContracts.requireNonBlank(name, "name");
            Objects.requireNonNull(content);
            capabilities = List.copyOf(capabilities);
            skills = List.copyOf(skills);
            if (capabilities.size() > 512 || skills.size() > 512) throw changed();
            if (capabilities.stream().map(AgentReleaseCapabilityBinding::capabilityVersionId).distinct().count() != capabilities.size()
                    || skills.stream().map(AgentReleaseSkillBinding::skillReleaseId).distinct().count() != skills.size()) throw changed();
            description = description == null ? null : description.trim();
        }
    }
    public record State(AgentDefinition root, NativePublicationHistory history, AgentReleaseSnapshot selected, boolean withdrawn) {
        public State { Objects.requireNonNull(history); }
    }
    public record Prepared(NativeMetadataOwner owner, NativeInstallationReference reference, Definition definition,
            String baselineDigest, AgentReleaseResourcePort.Evidence resources, String dependenciesDigest,
            Long entryAppId, Long operationTenantId, Long sessionId, Long requestedBy) { }
    public record Projection(Definition definition, AgentAuthorPresentation author) { }

    private final AgentDefinitionRepository definitions;
    private final AgentReleaseRepository releases;
    private final AgentReleaseValidator validator;
    private final AgentReleaseDependencyValidator dependencies;
    private final AgentModelProfileCompatibilityPort models;
    private final AgentReleaseResourcePort resources;
    private final AgentReleasePublicationFilePort publicationFiles;
    private final MetadataOwnerAuthorizationPort authority;
    private final NativeInstallationJournal journal;
    private final AgentPublicationSelectionPort selections;
    private final Clock clock;
    public AgentReleaseInstallationService(AgentDefinitionRepository definitions, AgentReleaseRepository releases,
            AgentReleaseValidator validator, AgentReleaseDependencyValidator dependencies,
            AgentModelProfileCompatibilityPort models, AgentReleaseResourcePort resources, AgentReleasePublicationFilePort publicationFiles,
            MetadataOwnerAuthorizationPort authority, NativeInstallationJournal journal, Clock clock, AgentPublicationSelectionPort selections) {
        this.definitions = Objects.requireNonNull(definitions); this.releases = Objects.requireNonNull(releases);
        this.validator = Objects.requireNonNull(validator); this.dependencies = Objects.requireNonNull(dependencies);
        this.models = Objects.requireNonNull(models); this.resources = Objects.requireNonNull(resources);
        this.publicationFiles = Objects.requireNonNull(publicationFiles);
        this.authority = Objects.requireNonNull(authority); this.journal = Objects.requireNonNull(journal);
        this.clock = Objects.requireNonNull(clock);
        this.selections = Objects.requireNonNull(selections);
    }
    public Prepared prepare(SecurityContext original, NativeMetadataOwner owner, NativeInstallationReference reference, Definition definition, io.saasforge.metadata.installation.NativeExecutionFence fence) {
        if (TransactionSynchronizationManager.isActualTransactionActive()) throw changed();
        requireOwner(original, owner, "agent:definition:manage");
        Objects.requireNonNull(definition, "definition");
        var dependencyDigest = validateContent(original, owner, definition);
        var evidence = inspectAdmittedResources(original, new Request(owner, reference, definition.code(), definition.content(), Operation.INSTALL), fence);
        return prepared(original, owner, reference, definition, evidence, dependencyDigest);
    }
    /** Full native limits, model compatibility and qualified file facts use the original manager. */
    public AgentReleaseResourcePort.Evidence inspectResources(SecurityContext original, Request request,
            io.saasforge.metadata.installation.NativeExecutionFence fence) {
        if (TransactionSynchronizationManager.isActualTransactionActive()) throw changed();
        requireOwner(original, request.owner(), "agent:definition:manage");
        validator.validate(request.content()); models.requireCompatible(original, request.content());
        return inspectAdmittedResources(original,request,fence);
    }
    private AgentReleaseResourcePort.Evidence inspectAdmittedResources(SecurityContext original,Request request,
            io.saasforge.metadata.installation.NativeExecutionFence fence) {
        var modelEvidence = fence.probe(() -> Objects.requireNonNull(resources.inspect(original, request.owner(), request.content())));
        var fileEvidence = fence.probe(() -> publicationFiles.inspect(original, request));
        if (fileEvidence == null || !fileEvidence.matches("[0-9a-f]{64}")) throw changed();
        return request.content().conversationExperience().avatarFileId() == null ? modelEvidence
                : new AgentReleaseResourcePort.Evidence(digest(List.of(modelEvidence, fileEvidence)));
    }
    /** Pure target admission; no remote inspection is repeated during publication. */
    public AgentReleaseResourcePort.Evidence lockResources(SecurityContext original, Request request) {
        requireOwner(original, request.owner(), "agent:definition:manage");
        validator.validate(request.content()); models.requireCompatible(original, request.content());
        return resourceEvidence(original, request);
    }
    private AgentReleaseResourcePort.Evidence resourceEvidence(SecurityContext original, Request request) {
        var modelEvidence = Objects.requireNonNull(resources.lock(original, request.owner(), request.content()));
        var fileEvidence = publicationFiles.lock(original, request);
        if (fileEvidence == null || !fileEvidence.matches("[0-9a-f]{64}")) throw changed();
        return request.content().conversationExperience().avatarFileId() == null ? modelEvidence
                : new AgentReleaseResourcePort.Evidence(digest(List.of(modelEvidence, fileEvidence)));
    }
    /** Rebuilds a trusted preparation from current native facts without repeating remote inspection. */
    public Prepared resume(SecurityContext original, NativeMetadataOwner owner, NativeInstallationReference reference,
            Definition definition, AgentReleaseResourcePort.Evidence expected) {
        requireOwner(original, owner, "agent:definition:manage");
        Objects.requireNonNull(definition, "definition");
        var dependencyDigest = validateContent(original, owner, definition);
        var current = resourceEvidence(original, new Request(owner, reference, definition.code(), definition.content(), Operation.INSTALL));
        if (!current.equals(Objects.requireNonNull(expected, "expected"))) throw changed();
        return prepared(original, owner, reference, definition, current, dependencyDigest);
    }
    private Prepared prepared(SecurityContext original, NativeMetadataOwner owner, NativeInstallationReference reference,
            Definition definition, AgentReleaseResourcePort.Evidence evidence, String dependencyDigest) {
        var before = inspect(original, owner, definition.code());
        requireWritable(before);
        return new Prepared(owner, Objects.requireNonNull(reference), definition, digest(before), evidence, dependencyDigest,
                original.appId(), original.tenantId(), original.sessionId(), original.actor().actorId());
    }
    public State inspect(SecurityContext original, NativeMetadataOwner owner, String code) {
        requireOwner(original, owner, "agent:definition:read");
        var scope = scope(owner);
        var root = definitions.findExactByCode(scope, code).filter(row -> row.scope().equals(scope)).orElse(null);
        if (root == null) return new State(null, NativePublicationHistory.empty(), null, false);
        if (!root.code().equals(code)) throw changed();
        var history = releases.findPublicationHistory(scope, root.id());
        if (history.maxOrdinal() > root.lastReleaseNo()) throw changed();
        var selected = history.selectedId() == null ? null : releases.findExactHistory(scope, root.id(), history.selectedId())
                .map(AgentReleaseSnapshot::from).orElseThrow(AgentReleaseInstallationService::changed);
        if (selected != null && (!selected.scope().equals(scope) || !selected.definitionId().equals(root.id()) || selected.status() != AgentReleaseStatus.ACTIVE)) throw changed();
        boolean withdrawn = selections.authorAbsent(new NativeInstallationJournal.Key("AGENT_RELEASE", owner, code), root.id());
        if (withdrawn && selected != null) throw changed();
        return new State(root, history, selected, withdrawn);
    }
    public Definition projection(State state) {
        var selected = state.selected();
        return selected == null ? null : new Definition(state.root().code(), state.root().name(), state.root().description(),
                selected.content(), selected.capabilityBindings(), selected.skillBindings());
    }
    public record Applied(Prepared prepared, State before, State after, AgentRelease release) { }
    public record Source(AgentDefinition root, AgentReleaseSnapshot release, Definition definition) { }

    public State lock(SecurityContext original, Prepared prepared) {
        requirePrepared(original, prepared);
        return lockHead(original, prepared.owner(), prepared.definition().code());
    }
    /** Locks the owned native namespace before dependent versions exist; no synthetic definition or native IDs. */
    public State lockHead(SecurityContext original, NativeMetadataOwner owner, String code) {
        requireOwner(original, owner, "agent:definition:manage");
        transaction(); journal.lock(new NativeInstallationJournal.Key("AGENT_RELEASE", owner, code));
        var before = inspect(original, owner, code);
        if (before.root() != null) releases.lockExactHistory(scope(owner), before.root().id());
        var current = inspect(original, owner, code);
        requireWritable(current);
        return current;
    }
    public Applied publish(SecurityContext original, Prepared prepared, State expected, AgentPublicationDisposition disposition) {
        Objects.requireNonNull(disposition);
        var before = lock(original, prepared);
        if (!before.equals(expected) || !prepared.baselineDigest().equals(digest(before))) throw changed();
        requireOwner(original, prepared.owner(), "agent:definition:publish");
        if (!prepared.dependenciesDigest().equals(validateContent(original, prepared.owner(), prepared.definition()))) throw changed();
        if (!prepared.resources().equals(resourceEvidence(original, new Request(prepared.owner(), prepared.reference(), prepared.definition().code(), prepared.definition().content(), Operation.INSTALL)))) throw changed();
        var release = publishContent(original, prepared.owner(), prepared.definition(), before, prepared.reference(), disposition);
        var after = inspect(original, prepared.owner(), prepared.definition().code());
        if (disposition == AgentPublicationDisposition.CURRENT && !prepared.definition().equals(projection(after))
                || disposition == AgentPublicationDisposition.PINNED && !nativeProjectionJson(before).equals(nativeProjectionJson(after))) throw changed();
        long installationActionId = journal.append(original, new NativeInstallationJournal.Fact(key(prepared), prepared.reference(), release.id(),
                NativeInstallationJournal.Action.INSTALL, nativeProjectionJson(before), nativeProjectionJson(after), digest(after)));
        selections.recordPublication(key(prepared), prepared.reference(), new AgentPublicationSelectionPort.Publication(
                after.root().id(), release.id(), disposition, before.history().selectedId(), before.root() == null || before.withdrawn(),
                digest(AgentReleaseSnapshot.from(release)), installationActionId));
        publicationFiles.bindPublished(original, new Request(prepared.owner(), prepared.reference(), prepared.definition().code(),
                prepared.definition().content(), Operation.INSTALL), AgentReleaseSnapshot.from(release));
        return new Applied(prepared, before, after, release);
    }
    public Source export(SecurityContext original, NativeMetadataOwner owner, String code, Long releaseId) {
        var state = inspect(original, owner, code);
        if (state.root() == null) throw changed();
        var nativeRow = releases.findExactHistory(scope(owner), state.root().id(), releaseId).orElseThrow(AgentReleaseInstallationService::changed);
        var row = AgentReleaseSnapshot.from(nativeRow);
        if (!row.scope().equals(scope(owner)) || !row.definitionId().equals(state.root().id())
                || row.status() != AgentReleaseStatus.ACTIVE && row.status() != AgentReleaseStatus.RETIRED) throw changed();
        var definition = new Definition(code, state.root().name(), state.root().description(), row.content(), row.capabilityBindings(), row.skillBindings());
        return new Source(state.root(), row, definition);
    }
    public Source exportVersion(SecurityContext original, NativeMetadataOwner owner, String code, int ordinal) {
        if (ordinal < 1) throw changed();
        var state = inspect(original, owner, code);
        if (state.root() == null) throw changed();
        var exact = releases.findVisibleByDefinitionAndReleaseNo(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(scope(owner)), state.root().id(), ordinal).filter(row -> row.scope().equals(scope(owner))
                && row.definitionId().equals(state.root().id()) && row.releaseNo() == ordinal).orElseThrow(AgentReleaseInstallationService::changed);
        return export(original, owner, code, exact.id());
    }
    public Definition installationBeforeProjection(SecurityContext original, Prepared prepared, Long installedId) {
        requirePrepared(original, prepared);
        var fact = journal.findInstallation(key(prepared), prepared.reference(), installedId).orElseThrow(AgentReleaseInstallationService::changed);
        try { return mapper().readValue(fact.beforeProjectionJson(), Projection.class).definition(); }
        catch (JacksonException exception) { throw changed(); }
    }
    public Projection installationBeforeStateProjection(SecurityContext original, Prepared prepared, Long installedId) {
        requirePrepared(original, prepared);
        return authorBefore(original, prepared, installedId);
    }
    public String validateRestoration(SecurityContext original, Prepared prepared, Long installedId, State current, Definition desired) {
        requirePrepared(original, prepared); requireOwner(original, prepared.owner(), "agent:definition:publish");
        requireWritable(current);
        if (releases.hasActiveReferences(scope(prepared.owner()), installedId))
            throw new IllegalStateException("AGENT_NATIVE_RESTORATION_REFERENCED");
        var fact = journal.findInstallation(key(prepared), prepared.reference(), installedId).orElseThrow(AgentReleaseInstallationService::changed);
        var publication = selections.publication(key(prepared), prepared.reference(), installedId).orElseThrow(AgentReleaseInstallationService::changed);
        if (current.root() == null || !current.root().id().equals(publication.parentId())
                || !inspect(original, prepared.owner(), prepared.definition().code()).equals(current)) throw changed();
        var installed = releases.findExactHistory(scope(prepared.owner()), current.root().id(), installedId).orElseThrow(AgentReleaseInstallationService::changed);
        if (installed.status() != AgentReleaseStatus.ACTIVE || !publication.versionDigest().equals(digest(AgentReleaseSnapshot.from(installed)))) throw changed();
        if (publication.disposition() == AgentPublicationDisposition.PINNED) {
            if (current.selected() != null && current.selected().id().equals(installedId)
                    || !Objects.equals(projection(current), desired)) throw changed();
        } else {
            if (current.selected() == null || !current.selected().id().equals(installedId)
                    || !fact.afterProjectionJson().equals(nativeProjectionJson(current))
                    || !Objects.equals(installationBeforeProjection(original, prepared, installedId), desired)) throw changed();
            if (publication.previousSelectedVersionId() != null && releases.findExactHistory(scope(prepared.owner()), current.root().id(),
                    publication.previousSelectedVersionId()).filter(row -> row.status() == AgentReleaseStatus.ACTIVE).isEmpty())
                throw new IllegalStateException("AGENT_NATIVE_RESTORATION_PREVIOUS_RETIRED");
        }
        if (desired != null) {
            if (!desired.code().equals(prepared.definition().code())) throw changed();
            return validateContent(original, prepared.owner(), desired);
        }
        return digest(new Projection(null, null));
    }
    public record Restoration(Prepared prepared, Long installedId, String currentDigest, Definition desired,
            AgentReleaseResourcePort.Evidence resources, String dependenciesDigest) { }
    public Restoration prepareRestoration(SecurityContext original, Prepared prepared, Long installedId, State current, Definition desired, io.saasforge.metadata.installation.NativeExecutionFence fence) {
        if (TransactionSynchronizationManager.isActualTransactionActive()) throw changed();
        var dependencyDigest = validateRestoration(original, prepared, installedId, current, desired);
        var evidence = desired == null ? null : Objects.requireNonNull(inspectResources(original, new Request(prepared.owner(), prepared.reference(), prepared.definition().code(), desired.content(), Operation.RESTORE), fence));
        return new Restoration(prepared, installedId, digest(current), desired, evidence, dependencyDigest);
    }
    /** Revalidates sealed restoration resources using pure target facts inside the coordinator transaction. */
    public Restoration resumeRestoration(SecurityContext original, Prepared prepared, Long installedId, State current,
            Definition desired, AgentReleaseResourcePort.Evidence expected) {
        var dependenciesDigest = validateRestoration(original, prepared, installedId, current, desired);
        var resourcesDigest = desired == null ? null : Objects.requireNonNull(resourceEvidence(original, new Request(prepared.owner(), prepared.reference(), prepared.definition().code(), desired.content(), Operation.RESTORE)));
        if (!Objects.equals(resourcesDigest, expected)) throw changed();
        return new Restoration(prepared, installedId, digest(current), desired, resourcesDigest, dependenciesDigest);
    }
    public State restore(SecurityContext original, Prepared prepared, Long installedId, State expected, Restoration restoration) {
        if (installedPinned(original, prepared, installedId)) throw changed();
        Objects.requireNonNull(restoration);
        var before = lock(original, prepared);
        if (!before.equals(expected) || !restoration.prepared().equals(prepared) || !restoration.installedId().equals(installedId)
                || !restoration.currentDigest().equals(digest(before))) throw changed();
        var desired = restoration.desired();
        if (!restoration.dependenciesDigest().equals(validateRestoration(original, prepared, installedId, before, desired))) throw changed();
        if (desired != null && !Objects.requireNonNull(restoration.resources()).equals(resourceEvidence(original, new Request(prepared.owner(), prepared.reference(), prepared.definition().code(), desired.content(), Operation.RESTORE)))) throw changed();
        var installed = releases.findExactHistory(scope(prepared.owner()), before.root().id(), installedId).orElseThrow(AgentReleaseInstallationService::changed);
        var retired = installed.retire(original.actor().actorId(), clock.instant());
        if (!releases.updateStatusIfVersionMatches(retired, installed.versionNo())) throw changed();
        selections.select(original, key(prepared), before.root().id(), null, false);
        AgentRelease restoredRelease = desired == null ? null : publishContent(original, prepared.owner(), desired,
                inspect(original, prepared.owner(), prepared.definition().code()), prepared.reference(), AgentPublicationDisposition.CURRENT);
        if (desired == null) restoreAuthor(original, prepared, installedId, before.root());
        boolean parentWasAbsent = desired == null && authorBefore(original, prepared, installedId).author() == null;
        if (parentWasAbsent) selections.select(original, key(prepared), before.root().id(), null, true);
        var after = inspect(original, prepared.owner(), prepared.definition().code());
        if (!Objects.equals(projection(after), desired)) throw changed();
        journal.append(original, new NativeInstallationJournal.Fact(key(prepared), prepared.reference(), installedId,
                NativeInstallationJournal.Action.RESTORE, nativeProjectionJson(before), nativeProjectionJson(after), digest(after)));
        if (restoredRelease != null) publicationFiles.bindPublished(original, new Request(prepared.owner(), prepared.reference(),
                prepared.definition().code(), desired.content(), Operation.RESTORE), AgentReleaseSnapshot.from(restoredRelease));
        return after;
    }
    /** Exact active immutable body; current reuse also requires the complete current author presentation. */
    public java.util.Optional<Long> matchingActiveVersion(SecurityContext original, NativeMetadataOwner owner, Definition definition, boolean currentOnly) {
        var state = inspect(original, owner, definition.code());
        if (state.root() == null || currentOnly && !Objects.equals(projection(state), definition)) return java.util.Optional.empty();
        if (currentOnly) return java.util.Optional.of(state.selected().id());
        for (int offset = 0; ; offset = Math.addExact(offset, 100)) {
            var rows = releases.pageExactHistory(scope(owner), state.root().id(), offset, 100);
            for (var row : rows) if (row.status() == AgentReleaseStatus.ACTIVE && row.content().equals(definition.content()) && row.skillBindings().equals(definition.skills()) && row.capabilityBindings().equals(definition.capabilities())) return java.util.Optional.of(row.id());
            if (rows.size() < 100) return java.util.Optional.empty();
        }
    }
    public void requireWithdrawalState(SecurityContext original, NativeMetadataOwner owner, String code, NativeInstallationReference reference, String stateDigest) {
        requireOwner(original, owner, "agent:definition:publish");
        if (!selections.qualifiesWithdrawalState(new NativeInstallationJournal.Key("AGENT_RELEASE", owner, code), reference, stateDigest)) throw changed();
    }
    public void requirePublicationState(SecurityContext original, Prepared prepared, Long installedId, String afterStateDigest) {
        requirePrepared(original, prepared);
        var fact = journal.findInstallation(key(prepared), prepared.reference(), installedId).orElseThrow(AgentReleaseInstallationService::changed);
        if (!fact.afterStateDigest().equals(afterStateDigest)) throw changed();
        selections.publication(key(prepared), prepared.reference(), installedId).orElseThrow(AgentReleaseInstallationService::changed);
    }
    public boolean installedPinned(SecurityContext original, Prepared prepared, Long installedId) {
        requirePrepared(original, prepared);
        journal.findInstallation(key(prepared), prepared.reference(), installedId).orElseThrow(AgentReleaseInstallationService::changed);
        return selections.publication(key(prepared), prepared.reference(), installedId).orElseThrow(AgentReleaseInstallationService::changed).disposition() == AgentPublicationDisposition.PINNED;
    }
    public State withdrawPinned(SecurityContext original, Prepared prepared, Long installedId, State expected) {
        var before = lock(original, prepared);
        if (!before.equals(expected) || !installedPinned(original, prepared, installedId)) throw changed();
        validateRestoration(original, prepared, installedId, before, projection(before));
        var installed = releases.findExactHistory(scope(prepared.owner()), before.root().id(), installedId).orElseThrow(AgentReleaseInstallationService::changed);
        var retired = installed.retire(original.actor().actorId(), clock.instant());
        if (!releases.updateStatusIfVersionMatches(retired, installed.versionNo())) throw changed();
        var after = inspect(original, prepared.owner(), prepared.definition().code());
        if (!nativeProjectionJson(before).equals(nativeProjectionJson(after))) throw changed();
        journal.append(original, new NativeInstallationJournal.Fact(key(prepared), prepared.reference(), installedId,
                NativeInstallationJournal.Action.WITHDRAW, nativeProjectionJson(before), nativeProjectionJson(after), digest(after)));
        return after;
    }
    private AgentRelease publishContent(SecurityContext original, NativeMetadataOwner owner, Definition definition,
            State before, NativeInstallationReference reference, AgentPublicationDisposition disposition) {
        var now = clock.instant(); var actor = original.actor().actorId(); var scope = scope(owner); var root = before.root();
        if (root == null) {
            if (disposition == AgentPublicationDisposition.PINNED) throw changed();
            root = AgentDefinition.create(MybatisPlusIdGenerator.nextId(), scope, definition.code(), definition.name(), definition.description(), actor, now);
            definitions.insert(root);
        }
        int retained = before.history().maxOrdinal();
        if (retained > root.lastReleaseNo()) throw changed();
        int ordinal = Math.addExact(root.lastReleaseNo(), 1);
        var nextRoot = new AgentDefinition(root.id(), scope, root.code(), disposition == AgentPublicationDisposition.CURRENT ? definition.name() : root.name(),
                disposition == AgentPublicationDisposition.CURRENT ? definition.description() : root.description(), root.status(), ordinal,
                root.createdBy(), root.createdAt(), actor, now, Math.addExact(root.versionNo(), 1));
        if (!definitions.updateIfVersionMatches(nextRoot, root.versionNo())) throw changed();
        var request = digest(definition);
        var staged = AgentRelease.stage(MybatisPlusIdGenerator.nextId(), scope, root.id(), ordinal, definition.content(), definition.capabilities(),
                definition.skills(), "installation:" + reference.installationId() + ":" + ordinal, request, actor, now);
        releases.insert(staged);
        var active = staged.activate(actor, now);
        if (!releases.updateStatusIfVersionMatches(active, staged.versionNo())) throw changed();
        if (disposition == AgentPublicationDisposition.CURRENT)
            selections.select(original, new NativeInstallationJournal.Key("AGENT_RELEASE", owner, definition.code()), root.id(), active.id(), false);
        return active;
    }
    private Projection authorBefore(SecurityContext original, Prepared prepared, Long installedId) {
        requirePrepared(original, prepared);
        var fact = journal.findInstallation(key(prepared), prepared.reference(), installedId).orElseThrow(AgentReleaseInstallationService::changed);
        try { return mapper().readValue(fact.beforeProjectionJson(), Projection.class); }
        catch (JacksonException invalid) { throw changed(); }
    }
    private void restoreAuthor(SecurityContext original, Prepared prepared, Long installedId, AgentDefinition root) {
        var author = authorBefore(original, prepared, installedId).author();
        String name = author == null ? root.name() : author.name();
        String description = author == null ? root.description() : author.description();
        var now = clock.instant(); var actor = original.actor().actorId();
        var next = new AgentDefinition(root.id(), root.scope(), root.code(), name, description, root.status(), root.lastReleaseNo(), root.createdBy(), root.createdAt(), actor, now, Math.addExact(root.versionNo(), 1));
        if (!definitions.updateIfVersionMatches(next, root.versionNo())) throw changed();
    }
    private String nativeProjectionJson(State state) {
        var author = state.root() == null || state.withdrawn() ? null : new AgentAuthorPresentation(state.root().name(), state.root().description());
        return JsonContractSupport.canonicalJson(mapper().valueToTree(new Projection(projection(state), author)));
    }
    private static void requireWritable(State state) {
        if (state.root() != null && state.root().status() != AgentDefinitionStatus.ACTIVE) throw changed();
    }
    private void requirePrepared(SecurityContext original, Prepared prepared) {
        requireOwner(original, prepared.owner(), "agent:definition:manage");
        if (!Objects.equals(original.appId(), prepared.entryAppId()) || !Objects.equals(original.tenantId(), prepared.operationTenantId())
                || !Objects.equals(original.sessionId(), prepared.sessionId()) || !Objects.equals(original.actor().actorId(), prepared.requestedBy())) throw changed();
    }
    private static NativeInstallationJournal.Key key(Prepared prepared) {
        return new NativeInstallationJournal.Key("AGENT_RELEASE", prepared.owner(), prepared.definition().code());
    }
    private static void transaction() {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) throw changed();
    }
    private static ObjectMapper mapper() {
        return AgentCanonicalJson.nativeMapper();
    }
    public static String projectionJson(Definition definition) { return JsonContractSupport.canonicalJson(mapper().valueToTree(new Projection(definition, null))); }
    private String validateContent(SecurityContext original, NativeMetadataOwner owner, Definition definition) {
        Objects.requireNonNull(definition); validator.validate(definition.content());
        var closure = dependencies.validateContent(original, scope(owner), definition.content(), definition.capabilities(), definition.skills(), models);
        // Preparation is read-only. Resume, publication and restoration revalidate inside
        // the short native transaction before installing a frozen dependency graph.
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            dependencies.lockForPublication(scope(owner), closure);
        }
        AgentReleaseContentHasher.sha256Hex(definition.content(), definition.capabilities(), definition.skills());
        return digest(AgentDependencyFacts.from(closure.capabilities(), closure.skills().stream()
                .map(AgentSkillReleaseSnapshot::from).toList()));
    }
    private void requireOwner(SecurityContext original, NativeMetadataOwner owner, String permission) {
        if (original == null || original.sessionId() == null || original.actor() == null || original.actor().actorType() != PrincipalType.SYS_USER
                || !Objects.equals(original.appId(), owner.appId()) || !Set.of(MetadataScope.APP, MetadataScope.TENANT).contains(owner.scope())) throw changed();
        AgentCallerContexts.requireAuthenticated(original);
        var allowed = authority.requireAllowed(original, owner, permission);
        if (!allowed.owner().equals(owner) || owner.scope().equals(MetadataScope.APP) && !allowed.superAdministrator()) throw changed();
    }
    private static MetadataOwner scope(NativeMetadataOwner owner) { return io.saasforge.agent.core.scope.AgentMetadataOwners.fromCoordinates(owner.appId(), owner.tenantId()); }
    public static String digest(Object value) { return AgentCanonicalJson.sha256Value(value); }
    private static RuntimeException changed() { return new IllegalStateException("AGENT_RELEASE_INSTALLATION_CHANGED"); }
}
