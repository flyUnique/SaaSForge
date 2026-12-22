package io.saasforge.agent.application.skill;

import io.saasforge.agent.application.security.AgentCallerContexts;
import java.util.Set;

import io.saasforge.metadata.MetadataScope;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.agent.application.definition.AgentReleaseDependencyValidator;
import io.saasforge.agent.application.metadata.AgentRestorationReferenceValidator;
import io.saasforge.agent.core.crypto.AgentCanonicalJson;
import io.saasforge.agent.core.definition.AgentAuthorPresentation;
import io.saasforge.agent.core.definition.AgentDependencyFacts;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.agent.core.skill.AgentSkillCapabilityDependency;
import io.saasforge.agent.core.skill.AgentSkillContent;
import io.saasforge.agent.core.skill.AgentSkillContentHasher;
import io.saasforge.agent.core.skill.AgentSkillDefinition;
import io.saasforge.agent.core.skill.AgentSkillDefinitionStatus;
import io.saasforge.agent.core.skill.AgentSkillDependency;
import io.saasforge.agent.core.skill.AgentSkillRelease;
import io.saasforge.agent.core.skill.AgentSkillReleaseSnapshot;
import io.saasforge.agent.core.skill.AgentSkillReleaseStatus;
import io.saasforge.agent.core.support.AgentContracts;
import io.saasforge.agent.port.metadata.AgentPublicationSelectionPort;
import io.saasforge.agent.port.metadata.AgentPublicationDisposition;
import io.saasforge.agent.port.metadata.AgentPlannedVersionWithdrawal;
import io.saasforge.agent.port.metadata.AgentSkillDefinitionRepository;
import io.saasforge.agent.port.metadata.AgentSkillReleaseRepository;
import io.saasforge.agent.port.metadata.AgentSkillResourcePort;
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
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Native skill preparation and publication preserve full content, scope, dependencies and action facts. */
public final class AgentSkillInstallationService {
    public record Definition(String code, String name, String description, AgentSkillContent content,
            List<AgentSkillDependency> skills, List<AgentSkillCapabilityDependency> capabilities) {
        public Definition {
            code = AgentContracts.requireNonBlank(code, "code"); name = AgentContracts.requireNonBlank(name, "name");
            Objects.requireNonNull(content); skills = List.copyOf(skills); capabilities = List.copyOf(capabilities);
            description = description == null ? null : description.trim();
            if (skills.size() > 512 || capabilities.size() > 512
                    || skills.stream().map(AgentSkillDependency::skillReleaseId).distinct().count() != skills.size()
                    || capabilities.stream().map(AgentSkillCapabilityDependency::capabilityVersionId).distinct().count() != capabilities.size()) throw changed();
        }
    }
    public record State(AgentSkillDefinition root, NativePublicationHistory history,
            AgentSkillReleaseSnapshot selected, boolean withdrawn) { }
    public record Prepared(NativeMetadataOwner owner, NativeInstallationReference reference, Definition definition,
            String baselineDigest, AgentSkillResourcePort.Evidence resources, String dependenciesDigest,
            Long entryAppId, Long operationTenantId, Long sessionId, Long requestedBy) { }
    private final AgentSkillDefinitionRepository definitions;
    private final AgentSkillReleaseRepository releases;
    private final AgentReleaseDependencyValidator dependencies;
    private final AgentSkillResourcePort resources;
    private final MetadataOwnerAuthorizationPort authority;
    private final NativeInstallationJournal journal;
    private final AgentPublicationSelectionPort selections;
    private final Clock clock;
    public AgentSkillInstallationService(AgentSkillDefinitionRepository definitions, AgentSkillReleaseRepository releases,
            AgentReleaseDependencyValidator dependencies, AgentSkillResourcePort resources, MetadataOwnerAuthorizationPort authority,
            NativeInstallationJournal journal, Clock clock, AgentPublicationSelectionPort selections) {
        this.definitions = Objects.requireNonNull(definitions); this.releases = Objects.requireNonNull(releases);
        this.dependencies = Objects.requireNonNull(dependencies); this.resources = Objects.requireNonNull(resources);
        this.authority = Objects.requireNonNull(authority); this.journal = Objects.requireNonNull(journal);
        this.selections = Objects.requireNonNull(selections);
        this.clock = Objects.requireNonNull(clock);
    }
    public Prepared prepare(SecurityContext original, NativeMetadataOwner owner, NativeInstallationReference reference, Definition definition, io.saasforge.metadata.installation.NativeExecutionFence fence) {
        if (TransactionSynchronizationManager.isActualTransactionActive()) throw changed();
        requireOwner(original, owner, "agent:skill:manage");
        Objects.requireNonNull(definition, "definition");
        var dependencyDigest = validateContent(owner, definition);
        var evidence = Objects.requireNonNull(resources.inspect(original, owner, definition.content(), fence));
        return prepared(original, owner, reference, definition, evidence, dependencyDigest);
    }
    /** Admits the complete body before any portable dependency has acquired a target native identity. */
    public AgentSkillResourcePort.Evidence inspectResources(SecurityContext original, NativeMetadataOwner owner,
            AgentSkillContent content, io.saasforge.metadata.installation.NativeExecutionFence fence) {
        if (TransactionSynchronizationManager.isActualTransactionActive()) throw changed();
        requireOwner(original, owner, "agent:skill:manage");
        return Objects.requireNonNull(resources.inspect(original, owner, Objects.requireNonNull(content), fence));
    }

    /** Rechecks the admitted body against current target facts without remote I/O. */
    public AgentSkillResourcePort.Evidence lockResources(SecurityContext original, NativeMetadataOwner owner,
            AgentSkillContent content) {
        requireOwner(original, owner, "agent:skill:manage");
        return Objects.requireNonNull(resources.lock(original, owner, Objects.requireNonNull(content)));
    }
    /** Rebuilds a trusted preparation from current native facts without repeating remote inspection. */
    public Prepared resume(SecurityContext original, NativeMetadataOwner owner, NativeInstallationReference reference,
            Definition definition, AgentSkillResourcePort.Evidence expected) {
        requireOwner(original, owner, "agent:skill:manage");
        Objects.requireNonNull(definition, "definition");
        var dependencyDigest = validateContent(owner, definition);
        var current = Objects.requireNonNull(resources.lock(original, owner, definition.content()));
        if (!current.equals(Objects.requireNonNull(expected, "expected"))) throw changed();
        return prepared(original, owner, reference, definition, current, dependencyDigest);
    }
    private Prepared prepared(SecurityContext original, NativeMetadataOwner owner, NativeInstallationReference reference,
            Definition definition, AgentSkillResourcePort.Evidence evidence, String dependencyDigest) {
        var before = inspect(original, owner, definition.code());
        requireWritable(before);
        return new Prepared(owner, Objects.requireNonNull(reference), definition, digest(before), evidence, dependencyDigest,
                original.appId(), original.tenantId(), original.sessionId(), original.actor().actorId());
    }
    public State inspect(SecurityContext original, NativeMetadataOwner owner, String code) {
        requireOwner(original, owner, "agent:skill:read"); var scope = scope(owner);
        var root = definitions.findExactByCode(scope, code).filter(row -> row.scope().equals(scope)).orElse(null);
        if (root == null) return new State(null, NativePublicationHistory.empty(), null, false);
        if (!root.code().equals(code)) throw changed();
        var history = releases.findPublicationHistory(scope, root.id());
        if (history.maxOrdinal() > root.lastReleaseNo()) throw changed();
        var selected = history.selectedId() == null ? null : releases.findExactHistory(scope, root.id(), history.selectedId())
                .map(AgentSkillReleaseSnapshot::from).orElseThrow(AgentSkillInstallationService::changed);
        if (selected != null && (!selected.scope().equals(scope) || !selected.definitionId().equals(root.id())
                || selected.status() != io.saasforge.agent.core.skill.AgentSkillReleaseStatus.ACTIVE)) throw changed();
        boolean withdrawn = selections.authorAbsent(new NativeInstallationJournal.Key("AGENT_SKILL_RELEASE", owner, code), root.id());
        if (withdrawn && selected != null) throw changed();
        return new State(root, history, selected, withdrawn);
    }
    public record Applied(Prepared prepared, State before, State after, AgentSkillRelease release) { }
    public record Source(AgentSkillDefinition root, AgentSkillReleaseSnapshot release, Definition definition) { }

    public State lock(SecurityContext original, Prepared prepared) {
        requirePrepared(original, prepared);
        return lockHead(original, prepared.owner(), prepared.definition().code());
    }
    /** Locks the owned native namespace before dependent versions exist; no synthetic definition or native IDs. */
    public State lockHead(SecurityContext original, NativeMetadataOwner owner, String code) {
        requireOwner(original, owner, "agent:skill:manage");
        transaction(); journal.lock(new NativeInstallationJournal.Key("AGENT_SKILL_RELEASE", owner, code));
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
        requireOwner(original, prepared.owner(), "agent:skill:publish");
        if (!prepared.dependenciesDigest().equals(validateContent(prepared.owner(), prepared.definition()))) throw changed();
        if (!prepared.resources().equals(resources.lock(original, prepared.owner(), prepared.definition().content()))) throw changed();
        var release = publishContent(original, prepared.owner(), prepared.definition(), before, prepared.reference(), disposition);
        var after = inspect(original, prepared.owner(), prepared.definition().code());
        if (disposition == AgentPublicationDisposition.CURRENT && !prepared.definition().equals(projection(after))
                || disposition == AgentPublicationDisposition.PINNED && !nativeProjectionJson(before).equals(nativeProjectionJson(after))) throw changed();
        long installationActionId = journal.append(original, new NativeInstallationJournal.Fact(key(prepared), prepared.reference(), release.id(),
                NativeInstallationJournal.Action.INSTALL, nativeProjectionJson(before), nativeProjectionJson(after), digest(after)));
        selections.recordPublication(key(prepared), prepared.reference(), new AgentPublicationSelectionPort.Publication(
                after.root().id(), release.id(), disposition, before.history().selectedId(), before.root() == null || before.withdrawn(),
                digest(AgentSkillReleaseSnapshot.from(release)), installationActionId));
        return new Applied(prepared, before, after, release);
    }
    public Source export(SecurityContext original, NativeMetadataOwner owner, String code, Long releaseId) {
        var state = inspect(original, owner, code);
        if (state.root() == null) throw changed();
        var nativeRow = releases.findExactHistory(scope(owner), state.root().id(), releaseId).orElseThrow(AgentSkillInstallationService::changed);
        var row = AgentSkillReleaseSnapshot.from(nativeRow);
        if (!row.scope().equals(scope(owner)) || !row.definitionId().equals(state.root().id())
                || row.status() != AgentSkillReleaseStatus.ACTIVE && row.status() != AgentSkillReleaseStatus.RETIRED) throw changed();
        var definition = new Definition(code, state.root().name(), state.root().description(), row.content(), row.skillDependencies(), row.capabilityDependencies());
        return new Source(state.root(), row, definition);
    }
    public Source exportActiveDependency(SecurityContext original, NativeMetadataOwner consumer, Long versionId) {
        requireOwner(original, consumer, "agent:skill:read");
        var row = releases.findVisibleById(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(scope(consumer)), versionId).orElseThrow(AgentSkillInstallationService::changed);
        if (!row.scope().appId().equals(consumer.appId()) || !(row.scope().scope() == io.saasforge.metadata.MetadataScope.APP) && !row.scope().equals(scope(consumer))
                || row.status() != AgentSkillReleaseStatus.ACTIVE) throw changed();
        var root = definitions.findVisibleById(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(row.scope()), row.definitionId()).filter(candidate -> candidate.scope().equals(row.scope()))
                .orElseThrow(AgentSkillInstallationService::changed);
        var owner = new NativeMetadataOwner((row.scope().scope() == io.saasforge.metadata.MetadataScope.APP) ? MetadataScope.APP : MetadataScope.TENANT, row.scope().appId(), row.scope().tenantId());
        return export(original, owner, root.code(), row.id());
    }
    public Source exportVersion(SecurityContext original, NativeMetadataOwner owner, String code, int ordinal) {
        if (ordinal < 1) throw changed();
        var state = inspect(original, owner, code);
        if (state.root() == null) throw changed();
        var exact = releases.findVisibleByDefinitionAndReleaseNo(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(scope(owner)), state.root().id(), ordinal).filter(row -> row.scope().equals(scope(owner))
                && row.definitionId().equals(state.root().id()) && row.releaseNo() == ordinal).orElseThrow(AgentSkillInstallationService::changed);
        return export(original, owner, code, exact.id());
    }
    public Definition installationBeforeProjection(SecurityContext original, Prepared prepared, Long installedId) {
        requirePrepared(original, prepared);
        var fact = journal.findInstallation(key(prepared), prepared.reference(), installedId).orElseThrow(AgentSkillInstallationService::changed);
        try { return mapper().readValue(fact.beforeProjectionJson(), Projection.class).definition(); }
        catch (JacksonException exception) { throw changed(); }
    }
    public String validatePlannedRestoration(SecurityContext original, Prepared prepared, Long installedId, State current, Definition desired,
            Collection<AgentPlannedVersionWithdrawal> planned) {
        requirePrepared(original, prepared); requireOwner(original, prepared.owner(), "agent:skill:publish");
        var active = Objects.requireNonNull(releases.activeVersionReferences(scope(prepared.owner()), installedId));
        if (active.isEmpty()) {
            requireNoBlockingReferences(prepared, installedId, current);
        } else {
            // The plan may withdraw these direct consumers first. The actual withdrawal
            // always rechecks the graph under the native lock after those actions.
            AgentRestorationReferenceValidator.requireWithdrawable(original,
                    prepared.reference(), active, planned, journal, authority);
            if (releases.hasOtherBlockingReferences(scope(prepared.owner()), installedId)) {
                throw new IllegalStateException("AGENT_NATIVE_RESTORATION_REFERENCED");
            }
        }
        return validateRestorationState(original, prepared, installedId, current, desired);
    }
    public String validateRestoration(SecurityContext original, Prepared prepared, Long installedId, State current, Definition desired) {
        requirePrepared(original, prepared); requireOwner(original, prepared.owner(), "agent:skill:publish");
        requireNoBlockingReferences(prepared, installedId, current);
        return validateRestorationState(original, prepared, installedId, current, desired);
    }

    private void requireNoBlockingReferences(Prepared prepared, Long installedId, State current) {
        if (current.root() == null) throw changed();
        if (releases.hasBlockingReferences(scope(prepared.owner()), current.root().id(), installedId)) {
            throw new IllegalStateException("AGENT_NATIVE_RESTORATION_REFERENCED");
        }
    }

    private String validateRestorationState(SecurityContext original, Prepared prepared, Long installedId, State current, Definition desired) {
        requireWritable(current);
        var fact = journal.findInstallation(key(prepared), prepared.reference(), installedId).orElseThrow(AgentSkillInstallationService::changed);
        var publication = selections.publication(key(prepared), prepared.reference(), installedId).orElseThrow(AgentSkillInstallationService::changed);
        if (current.root() == null || !current.root().id().equals(publication.parentId())
                || !inspect(original, prepared.owner(), prepared.definition().code()).equals(current)) throw changed();
        var installed = releases.findExactHistory(scope(prepared.owner()), current.root().id(), installedId).orElseThrow(AgentSkillInstallationService::changed);
        if (installed.status() != AgentSkillReleaseStatus.ACTIVE || !publication.versionDigest().equals(digest(AgentSkillReleaseSnapshot.from(installed)))) throw changed();
        if (publication.disposition() == AgentPublicationDisposition.PINNED) {
            if (current.selected() != null && current.selected().id().equals(installedId)
                    || !Objects.equals(projection(current), desired)) throw changed();
        } else {
            if (current.selected() == null || !current.selected().id().equals(installedId)
                    || !fact.afterProjectionJson().equals(nativeProjectionJson(current))
                    || !Objects.equals(installationBeforeProjection(original, prepared, installedId), desired)) throw changed();
            if (publication.previousSelectedVersionId() != null && releases.findExactHistory(scope(prepared.owner()), current.root().id(),
                    publication.previousSelectedVersionId()).filter(row -> row.status() == AgentSkillReleaseStatus.ACTIVE).isEmpty())
                throw new IllegalStateException("AGENT_NATIVE_RESTORATION_PREVIOUS_RETIRED");
        }
        if (desired != null) {
            if (!desired.code().equals(prepared.definition().code())) throw changed();
            return validateContent(prepared.owner(), desired);
        }
        return digest(new Projection(null, null));
    }
    public record Restoration(Prepared prepared, Long installedId, String currentDigest, Definition desired,
            AgentSkillResourcePort.Evidence resources, String dependenciesDigest) { }
    public Restoration prepareRestoration(SecurityContext original, Prepared prepared, Long installedId, State current, Definition desired, io.saasforge.metadata.installation.NativeExecutionFence fence) {
        if (TransactionSynchronizationManager.isActualTransactionActive()) throw changed();
        var dependencyDigest = validateRestoration(original, prepared, installedId, current, desired);
        var evidence = desired == null ? null : Objects.requireNonNull(resources.inspect(original, prepared.owner(), desired.content(), fence));
        return new Restoration(prepared, installedId, digest(current), desired, evidence, dependencyDigest);
    }
    public Projection installationBeforeStateProjection(SecurityContext original, Prepared prepared, Long installedId) {
        return authorBefore(original, prepared, installedId);
    }
    /** Pure owning-module restoration admission, after the preview has sealed the resource revision. */
    public Restoration resumeRestoration(SecurityContext original, Prepared prepared, Long installedId, State current,
            Definition desired, AgentSkillResourcePort.Evidence expectedResources) {
        var dependencyDigest = validateRestoration(original, prepared, installedId, current, desired);
        var evidence = desired == null ? null : lockResources(original, prepared.owner(), desired.content());
        if (!Objects.equals(evidence, expectedResources)) throw changed();
        return new Restoration(prepared, installedId, digest(current), desired, evidence, dependencyDigest);
    }
    public State restore(SecurityContext original, Prepared prepared, Long installedId, State expected, Restoration restoration) {
        if (installedPinned(original, prepared, installedId)) throw changed();
        Objects.requireNonNull(restoration);
        var before = lock(original, prepared);
        if (!before.equals(expected) || !restoration.prepared().equals(prepared) || !restoration.installedId().equals(installedId)
                || !restoration.currentDigest().equals(digest(before))) throw changed();
        var desired = restoration.desired();
        if (!restoration.dependenciesDigest().equals(validateRestoration(original, prepared, installedId, before, desired))) throw changed();
        if (desired != null && !Objects.requireNonNull(restoration.resources()).equals(resources.lock(original, prepared.owner(), desired.content()))) throw changed();
        var installed = releases.findExactHistory(scope(prepared.owner()), before.root().id(), installedId).orElseThrow(AgentSkillInstallationService::changed);
        var retired = installed.retire(PrincipalType.SYS_USER, original.actor().actorId(), clock.instant());
        if (!releases.updateStatusIfVersionMatches(retired, installed.versionNo())) throw changed();
        selections.select(original, key(prepared), before.root().id(), null, false);
        if (desired != null) publishContent(original, prepared.owner(), desired,
                inspect(original, prepared.owner(), prepared.definition().code()), prepared.reference(), AgentPublicationDisposition.CURRENT);
        if (desired == null) restoreAuthor(original, prepared, installedId, before.root());
        boolean parentWasAbsent = desired == null && authorBefore(original, prepared, installedId).author() == null;
        if (parentWasAbsent) selections.select(original, key(prepared), before.root().id(), null, true);
        var after = inspect(original, prepared.owner(), prepared.definition().code());
        if (!Objects.equals(projection(after), desired)) throw changed();
        journal.append(original, new NativeInstallationJournal.Fact(key(prepared), prepared.reference(), installedId,
                NativeInstallationJournal.Action.RESTORE, nativeProjectionJson(before), nativeProjectionJson(after), digest(after)));
        return after;
    }
    /** Exact active immutable body; current reuse also requires the complete current author presentation. */
    public java.util.Optional<Long> matchingActiveVersion(SecurityContext original, NativeMetadataOwner owner, Definition definition, boolean currentOnly) {
        var state = inspect(original, owner, definition.code());
        if (state.root() == null || currentOnly && !Objects.equals(projection(state), definition)) return java.util.Optional.empty();
        if (currentOnly) return java.util.Optional.of(state.selected().id());
        for (int offset = 0; ; offset = Math.addExact(offset, 100)) {
            var rows = releases.pageExactHistory(scope(owner), state.root().id(), offset, 100);
            for (var row : rows) if (row.status() == AgentSkillReleaseStatus.ACTIVE && row.content().equals(definition.content()) && row.skillDependencies().equals(definition.skills()) && row.capabilityDependencies().equals(definition.capabilities())) return java.util.Optional.of(row.id());
            if (rows.size() < 100) return java.util.Optional.empty();
        }
    }
    public void requireWithdrawalState(SecurityContext original, NativeMetadataOwner owner, String code, NativeInstallationReference reference, String stateDigest) {
        requireOwner(original, owner, "agent:skill:publish");
        if (!selections.qualifiesWithdrawalState(new NativeInstallationJournal.Key("AGENT_SKILL_RELEASE", owner, code), reference, stateDigest)) throw changed();
    }
    public void requirePublicationState(SecurityContext original, Prepared prepared, Long installedId, String afterStateDigest) {
        requirePrepared(original, prepared);
        var fact = journal.findInstallation(key(prepared), prepared.reference(), installedId).orElseThrow(AgentSkillInstallationService::changed);
        if (!fact.afterStateDigest().equals(afterStateDigest)) throw changed();
        selections.publication(key(prepared), prepared.reference(), installedId).orElseThrow(AgentSkillInstallationService::changed);
    }
    public boolean installedPinned(SecurityContext original, Prepared prepared, Long installedId) {
        requirePrepared(original, prepared);
        journal.findInstallation(key(prepared), prepared.reference(), installedId).orElseThrow(AgentSkillInstallationService::changed);
        return selections.publication(key(prepared), prepared.reference(), installedId).orElseThrow(AgentSkillInstallationService::changed).disposition() == AgentPublicationDisposition.PINNED;
    }
    public State withdrawPinned(SecurityContext original, Prepared prepared, Long installedId, State expected) {
        var before = lock(original, prepared);
        if (!before.equals(expected) || !installedPinned(original, prepared, installedId)) throw changed();
        validateRestoration(original, prepared, installedId, before, projection(before));
        var installed = releases.findExactHistory(scope(prepared.owner()), before.root().id(), installedId).orElseThrow(AgentSkillInstallationService::changed);
        var retired = installed.retire(PrincipalType.SYS_USER, original.actor().actorId(), clock.instant());
        if (!releases.updateStatusIfVersionMatches(retired, installed.versionNo())) throw changed();
        var after = inspect(original, prepared.owner(), prepared.definition().code());
        if (!nativeProjectionJson(before).equals(nativeProjectionJson(after))) throw changed();
        journal.append(original, new NativeInstallationJournal.Fact(key(prepared), prepared.reference(), installedId,
                NativeInstallationJournal.Action.WITHDRAW, nativeProjectionJson(before), nativeProjectionJson(after), digest(after)));
        return after;
    }
    private AgentSkillRelease publishContent(SecurityContext original, NativeMetadataOwner owner, Definition definition,
            State before, NativeInstallationReference reference, AgentPublicationDisposition disposition) {
        var now = clock.instant(); var actor = original.actor().actorId(); var scope = scope(owner); var root = before.root();
        if (root == null) {
            if (disposition == AgentPublicationDisposition.PINNED) throw changed();
            root = AgentSkillDefinition.create(MybatisPlusIdGenerator.nextId(), scope, definition.code(), definition.name(), definition.description(), PrincipalType.SYS_USER, actor, now);
            definitions.insert(root);
        }
        int retained = before.history().maxOrdinal();
        if (retained > root.lastReleaseNo()) throw changed();
        int ordinal = Math.addExact(root.lastReleaseNo(), 1);
        var nextRoot = new AgentSkillDefinition(root.id(), scope, root.code(), disposition == AgentPublicationDisposition.CURRENT ? definition.name() : root.name(),
                disposition == AgentPublicationDisposition.CURRENT ? definition.description() : root.description(), root.status(), ordinal,
                root.createdByType(), root.createdById(), root.createdAt(), PrincipalType.SYS_USER, actor, now, Math.addExact(root.versionNo(), 1));
        if (!definitions.updateIfVersionMatches(nextRoot, root.versionNo())) throw changed();
        var request = digest(definition);
        var staged = AgentSkillRelease.stage(MybatisPlusIdGenerator.nextId(), scope, root.id(), ordinal, definition.content(), definition.skills(),
                definition.capabilities(), "installation:" + reference.installationId() + ":" + ordinal, request, PrincipalType.SYS_USER, actor, now);
        releases.insert(staged);
        var active = staged.activate(PrincipalType.SYS_USER, actor, now);
        if (!releases.updateStatusIfVersionMatches(active, staged.versionNo())) throw changed();
        if (disposition == AgentPublicationDisposition.CURRENT)
            selections.select(original, new NativeInstallationJournal.Key("AGENT_SKILL_RELEASE", owner, definition.code()), root.id(), active.id(), false);
        return active;
    }
    private Projection authorBefore(SecurityContext original, Prepared prepared, Long installedId) {
        requirePrepared(original, prepared);
        var fact = journal.findInstallation(key(prepared), prepared.reference(), installedId).orElseThrow(AgentSkillInstallationService::changed);
        try { return mapper().readValue(fact.beforeProjectionJson(), Projection.class); }
        catch (JacksonException invalid) { throw changed(); }
    }
    private void restoreAuthor(SecurityContext original, Prepared prepared, Long installedId, AgentSkillDefinition root) {
        var author = authorBefore(original, prepared, installedId).author();
        String name = author == null ? root.name() : author.name();
        String description = author == null ? root.description() : author.description();
        var now = clock.instant(); var actor = original.actor().actorId();
        var next = new AgentSkillDefinition(root.id(), root.scope(), root.code(), name, description, root.status(), root.lastReleaseNo(), root.createdByType(), root.createdById(), root.createdAt(), PrincipalType.SYS_USER, actor, now, Math.addExact(root.versionNo(), 1));
        if (!definitions.updateIfVersionMatches(next, root.versionNo())) throw changed();
    }
    private String nativeProjectionJson(State state) {
        var author = state.root() == null || state.withdrawn() ? null : new AgentAuthorPresentation(state.root().name(), state.root().description());
        return JsonContractSupport.canonicalJson(mapper().valueToTree(new Projection(projection(state), author)));
    }
    private static void requireWritable(State state) {
        if (state.root() != null && state.root().status() != AgentSkillDefinitionStatus.ACTIVE) throw changed();
    }
    private void requirePrepared(SecurityContext original, Prepared prepared) {
        requireOwner(original, prepared.owner(), "agent:skill:manage");
        if (!Objects.equals(original.appId(), prepared.entryAppId()) || !Objects.equals(original.tenantId(), prepared.operationTenantId())
                || !Objects.equals(original.sessionId(), prepared.sessionId()) || !Objects.equals(original.actor().actorId(), prepared.requestedBy())) throw changed();
    }
    private static NativeInstallationJournal.Key key(Prepared prepared) {
        return new NativeInstallationJournal.Key("AGENT_SKILL_RELEASE", prepared.owner(), prepared.definition().code());
    }
    private static void transaction() {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) throw changed();
    }
    private static ObjectMapper mapper() {
        return AgentCanonicalJson.nativeMapper();
    }
    public static String projectionJson(Definition definition) { return JsonContractSupport.canonicalJson(mapper().valueToTree(new Projection(definition, null))); }
    private String validateContent(NativeMetadataOwner owner, Definition definition) {
        AgentSkillContentHasher.sha256Hex(definition.content(), definition.skills(), definition.capabilities());
        var closure = dependencies.validateSkillContent(scope(owner), definition.code(), definition.content(), definition.skills(), definition.capabilities());
        // Preparation is read-only. Resume, publication and restoration revalidate inside
        // the short native transaction before installing a frozen dependency graph.
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            dependencies.lockForPublication(scope(owner), closure);
        }
        return digest(AgentDependencyFacts.from(closure.capabilities(),
                closure.skills().stream().map(AgentSkillReleaseSnapshot::from).toList()));
    }
    private void requireOwner(SecurityContext original, NativeMetadataOwner owner, String permission) {
        if (original == null || original.sessionId() == null || original.actor() == null || original.actor().actorType() != PrincipalType.SYS_USER
                || !Objects.equals(original.appId(), owner.appId()) || !Set.of(MetadataScope.APP, MetadataScope.TENANT).contains(owner.scope())) throw changed();
        AgentCallerContexts.requireAuthenticated(original);
        var allowed = authority.requireAllowed(original, owner, permission);
        if (!allowed.owner().equals(owner) || owner.scope().equals(MetadataScope.APP) && !allowed.superAdministrator()) throw changed();
    }
    public Definition projection(State state) {
        var selected = state.selected();
        return selected == null ? null : new Definition(state.root().code(), state.root().name(), state.root().description(),
                selected.content(), selected.skillDependencies(), selected.capabilityDependencies());
    }
    public record Projection(Definition definition, AgentAuthorPresentation author) { }
    private static MetadataOwner scope(NativeMetadataOwner owner) { return io.saasforge.agent.core.scope.AgentMetadataOwners.fromCoordinates(owner.appId(), owner.tenantId()); }
    public static String digest(Object value) { return AgentCanonicalJson.sha256Value(value); }
    private static IllegalStateException changed() { return new IllegalStateException("AGENT_SKILL_INSTALLATION_CHANGED"); }
}
