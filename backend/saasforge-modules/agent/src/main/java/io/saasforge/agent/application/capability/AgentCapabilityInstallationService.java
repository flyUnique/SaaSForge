package io.saasforge.agent.application.capability;

import io.saasforge.agent.application.security.AgentCallerContexts;
import java.util.Set;

import io.saasforge.metadata.MetadataScope;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.agent.application.metadata.AgentRestorationReferenceValidator;
import io.saasforge.agent.core.capability.AgentCapability;
import io.saasforge.agent.core.capability.AgentCapabilityDeclaration;
import io.saasforge.agent.core.capability.AgentCapabilityKind;
import io.saasforge.agent.core.capability.AgentCapabilityRef;
import io.saasforge.agent.core.capability.AgentCapabilitySpecification;
import io.saasforge.agent.core.capability.AgentCapabilityStatus;
import io.saasforge.agent.core.capability.AgentCapabilityVersion;
import io.saasforge.agent.core.capability.AgentCapabilityVersionStatus;
import io.saasforge.agent.core.crypto.AgentCanonicalJson;
import io.saasforge.agent.core.definition.AgentAuthorPresentation;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.agent.port.metadata.AgentCapabilityDeploymentPort;
import io.saasforge.agent.port.metadata.AgentCapabilityRepository;
import io.saasforge.agent.port.metadata.AgentPublicationSelectionPort;
import io.saasforge.agent.port.metadata.AgentPublicationDisposition;
import io.saasforge.agent.port.metadata.AgentPlannedVersionWithdrawal;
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
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import org.springframework.transaction.support.TransactionSynchronizationManager;

public final class AgentCapabilityInstallationService {
    public record Definition(String code, String name, AgentCapabilityKind kind, AgentCapabilitySpecification specification) {
        public Definition { var declaration = new AgentCapabilityDeclaration(code, name, kind, specification); name = declaration.name(); }
        public AgentCapabilityDeclaration declaration() { return new AgentCapabilityDeclaration(code, name, kind, specification); }
    }
    public record State(AgentCapability root, NativePublicationHistory history,
            AgentCapabilityVersion selected, boolean withdrawn) { }
    public record Prepared(NativeMetadataOwner owner, NativeInstallationReference reference, Definition definition,
            String baselineDigest, AgentCapabilityDeploymentPort.Evidence deployment, String compensationDigest,
            Long entryAppId, Long operationTenantId, Long sessionId, Long requestedBy) { }
    private final AgentCapabilityRepository repository;
    private final AgentCapabilityDeploymentPort deployment;
    private final MetadataOwnerAuthorizationPort authority;
    private final NativeInstallationJournal journal;
    private final AgentPublicationSelectionPort selections;
    private final Clock clock;
    public AgentCapabilityInstallationService(AgentCapabilityRepository repository, AgentCapabilityDeploymentPort deployment,
            MetadataOwnerAuthorizationPort authority, NativeInstallationJournal journal, Clock clock, AgentPublicationSelectionPort selections) {
        this.repository = Objects.requireNonNull(repository); this.deployment = Objects.requireNonNull(deployment); this.authority = Objects.requireNonNull(authority);
        this.journal = Objects.requireNonNull(journal); this.clock = Objects.requireNonNull(clock);
        this.selections = Objects.requireNonNull(selections);
    }
    /** Resource admission is independent of graph IDs and always refreshes native owner management authority. */
    public AgentCapabilityDeploymentPort.Evidence inspectResources(SecurityContext original, NativeMetadataOwner owner,
            AgentCapabilityDeclaration declaration, io.saasforge.metadata.installation.NativeExecutionFence fence) {
        if (TransactionSynchronizationManager.isActualTransactionActive()) throw changed();
        requireOwner(original, owner, "agent:capability:manage");
        return Objects.requireNonNull(deployment.inspect(original, owner, Objects.requireNonNull(declaration), fence));
    }
    public AgentCapabilityDeploymentPort.Evidence lockResources(SecurityContext original, NativeMetadataOwner owner,
            AgentCapabilityDeclaration declaration) {
        requireOwner(original, owner, "agent:capability:manage");
        return Objects.requireNonNull(deployment.lock(original, owner, Objects.requireNonNull(declaration)));
    }
    public Prepared prepare(SecurityContext original, NativeMetadataOwner owner, NativeInstallationReference reference, Definition definition, io.saasforge.metadata.installation.NativeExecutionFence fence) {
        if (TransactionSynchronizationManager.isActualTransactionActive()) throw changed();
        requireOwner(original, owner, "agent:capability:manage"); Objects.requireNonNull(definition);
        var evidence = Objects.requireNonNull(deployment.inspect(original, owner, definition.declaration(), fence));
        return prepared(original, owner, reference, definition, evidence);
    }
    /** Reconstitutes a trusted preparation using only current native facts; never calls remote inspection. */
    public Prepared resume(SecurityContext original, NativeMetadataOwner owner, NativeInstallationReference reference,
            Definition definition, AgentCapabilityDeploymentPort.Evidence expectedDeployment) {
        requireOwner(original, owner, "agent:capability:manage"); Objects.requireNonNull(definition); Objects.requireNonNull(expectedDeployment);
        var current = Objects.requireNonNull(deployment.lock(original, owner, definition.declaration()));
        if (!current.equals(expectedDeployment)) throw changed();
        return prepared(original, owner, reference, definition, current);
    }
    private Prepared prepared(SecurityContext original, NativeMetadataOwner owner, NativeInstallationReference reference,
            Definition definition, AgentCapabilityDeploymentPort.Evidence evidence) {
        var compensationDigest = compensation(owner, definition, false);
        var before = inspect(original, owner, definition.code());
        requireWritable(before);
        return new Prepared(owner, Objects.requireNonNull(reference), definition, digest(before), evidence, compensationDigest,
                original.appId(), original.tenantId(), original.sessionId(), original.actor().actorId());
    }
    public State inspect(SecurityContext original, NativeMetadataOwner owner, String code) {
        requireOwner(original, owner, "agent:capability:read"); var scope = scope(owner);
        var root = repository.findExactByCode(scope, code).filter(row -> row.scope().equals(scope)).orElse(null);
        if (root == null) return new State(null, NativePublicationHistory.empty(), null, false);
        if (!root.code().equals(code)) throw changed();
        var history = repository.findPublicationHistory(scope, root.id());
        var selected = history.selectedId() == null ? null : repository.findExactHistory(scope, root.id(), history.selectedId())
                .orElseThrow(AgentCapabilityInstallationService::changed);
        if (selected != null && (!selected.scope().equals(scope) || !selected.capabilityId().equals(root.id())
                || !selected.ref().capabilityCode().equals(code) || selected.kind() != root.kind()
                || selected.status() != AgentCapabilityVersionStatus.ACTIVE)) throw changed();
        if (selected != null) deployment.verifyNativeVersion(selected);
        boolean withdrawn = selections.authorAbsent(new NativeInstallationJournal.Key("AGENT_CAPABILITY", owner, code), root.id());
        if (withdrawn && selected != null) throw changed();
        return new State(root, history, selected, withdrawn);
    }
    public record Applied(Prepared prepared, State before, State after,
            AgentCapabilityVersion version) { }
    public record Source(AgentCapability root, AgentCapabilityVersion version, Definition definition) { }
    public record Restoration(Prepared prepared, Long installedId, String currentDigest, Definition desired,
            AgentCapabilityDeploymentPort.Evidence deployment, String compensationDigest) { }

    public State lock(SecurityContext original, Prepared prepared) {
        requirePrepared(original, prepared);
        return lockHead(original, prepared.owner(), prepared.definition().code());
    }
    /** Locks the owned native namespace before dependent versions exist; no synthetic definition or native IDs. */
    public State lockHead(SecurityContext original, NativeMetadataOwner owner, String code) {
        requireOwner(original, owner, "agent:capability:manage");
        transaction(); journal.lock(new NativeInstallationJournal.Key("AGENT_CAPABILITY", owner, code));
        var before = inspect(original, owner, code);
        if (before.root() != null) repository.lockExactHistory(scope(owner), before.root().id());
        var current = inspect(original, owner, code);
        requireWritable(current);
        return current;
    }
    public Applied publish(SecurityContext original, Prepared prepared, State expected, AgentPublicationDisposition disposition) {
        Objects.requireNonNull(disposition);
        var before = lock(original, prepared);
        if (!before.equals(expected) || !prepared.baselineDigest().equals(digest(before))) throw changed();
        requireOwner(original, prepared.owner(), "agent:capability:publish");
        if (!prepared.compensationDigest().equals(compensation(prepared.owner(), prepared.definition(), true))
                || !prepared.deployment().equals(deployment.lock(original, prepared.owner(), prepared.definition().declaration()))) throw changed();
        var version = publishContent(original, prepared.owner(), prepared.definition(), before, prepared.deployment(), disposition);
        var after = inspect(original, prepared.owner(), prepared.definition().code());
        if (disposition == AgentPublicationDisposition.CURRENT && !prepared.definition().equals(projection(after))
                || disposition == AgentPublicationDisposition.PINNED && !nativeProjectionJson(before).equals(nativeProjectionJson(after))) throw changed();
        long installationActionId = journal.append(original, new NativeInstallationJournal.Fact(key(prepared), prepared.reference(), version.id(),
                NativeInstallationJournal.Action.INSTALL, nativeProjectionJson(before), nativeProjectionJson(after), digest(after)));
        selections.recordPublication(key(prepared), prepared.reference(), new AgentPublicationSelectionPort.Publication(
                after.root().id(), version.id(), disposition, before.history().selectedId(), before.root() == null || before.withdrawn(),
                digest(version), installationActionId));
        return new Applied(prepared, before, after, version);
    }
    public Source export(SecurityContext original, NativeMetadataOwner owner, String code, Long versionId) {
        var state = inspect(original, owner, code);
        if (state.root() == null) throw changed();
        var row = repository.findExactHistory(scope(owner), state.root().id(), versionId).orElseThrow(AgentCapabilityInstallationService::changed);
        if (!row.scope().equals(scope(owner)) || !row.capabilityId().equals(state.root().id()) || !row.id().equals(versionId)
                || !row.ref().capabilityCode().equals(code)
                || row.status() != AgentCapabilityVersionStatus.ACTIVE
                && row.status() != AgentCapabilityVersionStatus.RETIRED) throw changed();
        deployment.verifyNativeVersion(row);
        return new Source(state.root(), row, definition(state.root(), row));
    }
    public Source exportActiveDependency(SecurityContext original, NativeMetadataOwner consumer, Long versionId) {
        requireOwner(original, consumer, "agent:capability:read");
        var row = repository.findVisibleVersionById(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(scope(consumer)), versionId).orElseThrow(AgentCapabilityInstallationService::changed);
        if (!row.scope().appId().equals(consumer.appId()) || !(row.scope().scope() == io.saasforge.metadata.MetadataScope.APP) && !row.scope().equals(scope(consumer))
                || row.status() != AgentCapabilityVersionStatus.ACTIVE) throw changed();
        var owner = new NativeMetadataOwner((row.scope().scope() == io.saasforge.metadata.MetadataScope.APP) ? MetadataScope.APP : MetadataScope.TENANT, row.scope().appId(), row.scope().tenantId());
        return export(original, owner, row.ref().capabilityCode(), row.id());
    }
    public Source exportVersion(SecurityContext original, NativeMetadataOwner owner, String code, int ordinal) {
        requireOwner(original, owner, "agent:capability:read");
        if (ordinal < 1) throw changed();
        var row = repository.findVisibleVersionByRef(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(scope(owner)), AgentCapabilityRef.of(code, ordinal))
                .filter(version -> version.scope().equals(scope(owner)) && version.ref().capabilityVersion() == ordinal)
                .orElseThrow(AgentCapabilityInstallationService::changed);
        return export(original, owner, code, row.id());
    }
    public Definition installationBeforeProjection(SecurityContext original, Prepared prepared, Long installedId) {
        requirePrepared(original, prepared);
        var fact = journal.findInstallation(key(prepared), prepared.reference(), installedId).orElseThrow(AgentCapabilityInstallationService::changed);
        try { return mapper().readValue(fact.beforeProjectionJson(), Projection.class).definition(); }
        catch (JacksonException invalid) { throw changed(); }
    }
    public Restoration prepareRestoration(SecurityContext original, Prepared prepared, Long installedId, State current, Definition desired, io.saasforge.metadata.installation.NativeExecutionFence fence) {
        if (TransactionSynchronizationManager.isActualTransactionActive()) throw changed();
        validateRestoration(original, prepared, installedId, current, desired);
        var evidence = desired == null ? null : Objects.requireNonNull(deployment.inspect(original, prepared.owner(), desired.declaration(), fence));
        return new Restoration(prepared, installedId, digest(current), desired, evidence,
                desired == null ? digest(new Projection(null, null)) : compensation(prepared.owner(), desired, false));
    }
    /** Exact journal presentation and content, independently of the current author header. */
    public Projection installationBeforeStateProjection(SecurityContext original, Prepared prepared, Long installedId) {
        return authorBefore(original, prepared, installedId);
    }
    /** Pure native revalidation after a portable restoration preview has sealed deployment evidence. */
    public Restoration resumeRestoration(SecurityContext original, Prepared prepared, Long installedId, State current,
            Definition desired, AgentCapabilityDeploymentPort.Evidence expectedDeployment) {
        validateRestoration(original, prepared, installedId, current, desired);
        var evidence = desired == null ? null : Objects.requireNonNull(deployment.lock(original, prepared.owner(), desired.declaration()));
        if (!Objects.equals(evidence, expectedDeployment)) throw changed();
        return new Restoration(prepared, installedId, digest(current), desired, evidence,
                desired == null ? digest(new Projection(null, null)) : compensation(prepared.owner(), desired, false));
    }
    public State restore(SecurityContext original, Prepared prepared, Long installedId, State expected, Restoration restoration) {
        if (installedPinned(original, prepared, installedId)) throw changed();
        Objects.requireNonNull(restoration); var before = lock(original, prepared);
        if (!before.equals(expected) || !restoration.prepared().equals(prepared) || !restoration.installedId().equals(installedId)
                || !restoration.currentDigest().equals(digest(before))) throw changed();
        var desired = restoration.desired(); validateRestoration(original, prepared, installedId, before, desired);
        if (desired != null && (!restoration.compensationDigest().equals(compensation(prepared.owner(), desired, true))
                || !Objects.requireNonNull(restoration.deployment()).equals(deployment.lock(original, prepared.owner(), desired.declaration())))) throw changed();
        var retired = before.selected().retire(original.actor().actorId(), clock.instant());
        if (!repository.updateVersionStatusIfVersionMatches(retired, before.selected().versionNo())) throw changed();
        selections.select(original, key(prepared), before.root().id(), null, false);
        if (desired != null) publishContent(original, prepared.owner(), desired,
                inspect(original, prepared.owner(), prepared.definition().code()), restoration.deployment(), AgentPublicationDisposition.CURRENT);
        if (desired == null) restoreAuthor(original, prepared, installedId, before.root());
        boolean parentWasAbsent = desired == null && authorBefore(original, prepared, installedId).author() == null;
        if (parentWasAbsent) selections.select(original, key(prepared), before.root().id(), null, true);
        var after = inspect(original, prepared.owner(), prepared.definition().code());
        if (!Objects.equals(projection(after), desired)) throw changed();
        journal.append(original, new NativeInstallationJournal.Fact(key(prepared), prepared.reference(), installedId,
                NativeInstallationJournal.Action.RESTORE, nativeProjectionJson(before), nativeProjectionJson(after), digest(after)));
        return after;
    }
    public void validatePlannedRestoration(SecurityContext original, Prepared prepared, Long installedId, State current, Definition desired,
            Collection<AgentPlannedVersionWithdrawal> planned) {
        requirePrepared(original, prepared); requireOwner(original, prepared.owner(), "agent:capability:publish");
        var active = Objects.requireNonNull(repository.activeVersionReferences(scope(prepared.owner()), installedId));
        if (!active.isEmpty())
            AgentRestorationReferenceValidator.requireWithdrawable(original,
                    prepared.reference(), active, planned, journal, authority);
        validateRestorationState(original, prepared, installedId, current, desired);
    }
    public void validateRestoration(SecurityContext original, Prepared prepared, Long installedId, State current, Definition desired) {
        requirePrepared(original, prepared); requireOwner(original, prepared.owner(), "agent:capability:publish");
        if (repository.hasActiveReferences(scope(prepared.owner()), installedId))
            throw new IllegalStateException("AGENT_NATIVE_RESTORATION_REFERENCED");
        validateRestorationState(original, prepared, installedId, current, desired);
    }
    private void validateRestorationState(SecurityContext original, Prepared prepared, Long installedId, State current, Definition desired) {
        requireWritable(current);
        var fact = journal.findInstallation(key(prepared), prepared.reference(), installedId).orElseThrow(AgentCapabilityInstallationService::changed);
        var publication = selections.publication(key(prepared), prepared.reference(), installedId).orElseThrow(AgentCapabilityInstallationService::changed);
        if (current.root() == null || !current.root().id().equals(publication.parentId())
                || !inspect(original, prepared.owner(), prepared.definition().code()).equals(current)) throw changed();
        var installed = repository.findExactHistory(scope(prepared.owner()), current.root().id(), installedId).orElseThrow(AgentCapabilityInstallationService::changed);
        if (installed.status() != AgentCapabilityVersionStatus.ACTIVE || !publication.versionDigest().equals(digest(installed))) throw changed();
        if (publication.disposition() == AgentPublicationDisposition.PINNED) {
            if (current.selected() != null && current.selected().id().equals(installedId)
                    || !Objects.equals(projection(current), desired)) throw changed();
        } else {
            if (current.selected() == null || !current.selected().id().equals(installedId)
                    || !fact.afterProjectionJson().equals(nativeProjectionJson(current))
                    || !Objects.equals(installationBeforeProjection(original, prepared, installedId), desired)) throw changed();
            if (publication.previousSelectedVersionId() != null && repository.findExactHistory(scope(prepared.owner()), current.root().id(),
                    publication.previousSelectedVersionId()).filter(row -> row.status() == AgentCapabilityVersionStatus.ACTIVE).isEmpty())
                throw new IllegalStateException("AGENT_NATIVE_RESTORATION_PREVIOUS_RETIRED");
        }
    }
    /** Exact active immutable body; current reuse also requires the complete current author presentation. */
    public java.util.Optional<Long> matchingActiveVersion(SecurityContext original, NativeMetadataOwner owner, Definition definition, boolean currentOnly) {
        var state = inspect(original, owner, definition.code());
        if (state.root() == null || currentOnly && !Objects.equals(projection(state), definition)) return java.util.Optional.empty();
        if (currentOnly) return java.util.Optional.of(state.selected().id());
        for (int offset = 0; ; offset = Math.addExact(offset, 100)) {
            var rows = repository.pageExactHistory(scope(owner), state.root().id(), offset, 100);
            for (var row : rows) if (row.status() == AgentCapabilityVersionStatus.ACTIVE && row.kind() == definition.kind() && AgentCapabilitySpecification.from(row).equals(definition.specification())) return java.util.Optional.of(row.id());
            if (rows.size() < 100) return java.util.Optional.empty();
        }
    }
    public void requireWithdrawalState(SecurityContext original, NativeMetadataOwner owner, String code, NativeInstallationReference reference, String stateDigest) {
        requireOwner(original, owner, "agent:capability:publish");
        if (!selections.qualifiesWithdrawalState(new NativeInstallationJournal.Key("AGENT_CAPABILITY", owner, code), reference, stateDigest)) throw changed();
    }
    public void requirePublicationState(SecurityContext original, Prepared prepared, Long installedId, String afterStateDigest) {
        requirePrepared(original, prepared);
        var fact = journal.findInstallation(key(prepared), prepared.reference(), installedId).orElseThrow(AgentCapabilityInstallationService::changed);
        if (!fact.afterStateDigest().equals(afterStateDigest)) throw changed();
        selections.publication(key(prepared), prepared.reference(), installedId).orElseThrow(AgentCapabilityInstallationService::changed);
    }
    public boolean installedPinned(SecurityContext original, Prepared prepared, Long installedId) {
        requirePrepared(original, prepared);
        journal.findInstallation(key(prepared), prepared.reference(), installedId).orElseThrow(AgentCapabilityInstallationService::changed);
        return selections.publication(key(prepared), prepared.reference(), installedId).orElseThrow(AgentCapabilityInstallationService::changed).disposition() == AgentPublicationDisposition.PINNED;
    }
    public State withdrawPinned(SecurityContext original, Prepared prepared, Long installedId, State expected) {
        var before = lock(original, prepared);
        if (!before.equals(expected) || !installedPinned(original, prepared, installedId)) throw changed();
        validateRestoration(original, prepared, installedId, before, projection(before));
        var installed = repository.findExactHistory(scope(prepared.owner()), before.root().id(), installedId).orElseThrow(AgentCapabilityInstallationService::changed);
        var retired = installed.retire(original.actor().actorId(), clock.instant());
        if (!repository.updateVersionStatusIfVersionMatches(retired, installed.versionNo())) throw changed();
        var after = inspect(original, prepared.owner(), prepared.definition().code());
        if (!nativeProjectionJson(before).equals(nativeProjectionJson(after))) throw changed();
        journal.append(original, new NativeInstallationJournal.Fact(key(prepared), prepared.reference(), installedId,
                NativeInstallationJournal.Action.WITHDRAW, nativeProjectionJson(before), nativeProjectionJson(after), digest(after)));
        return after;
    }
    private AgentCapabilityVersion publishContent(SecurityContext original, NativeMetadataOwner owner,
            Definition definition, State before, AgentCapabilityDeploymentPort.Evidence evidence, AgentPublicationDisposition disposition) {
        var now = clock.instant(); var actor = original.actor().actorId(); var scope = scope(owner); var root = before.root();
        boolean created = root == null;
        if (created && disposition == AgentPublicationDisposition.PINNED) throw changed();
        if (created) root = new AgentCapability(MybatisPlusIdGenerator.nextId(), scope, definition.code(), definition.name(), definition.kind(),
                AgentCapabilityStatus.ACTIVE, actor, now, actor, now, 0L);
        if (root.kind() != definition.kind()) throw changed();
        var ref = AgentCapabilityRef.of(definition.code(), Math.addExact(before.history().maxOrdinal(), 1));
        var id = MybatisPlusIdGenerator.nextId();
        var staged = Objects.requireNonNull(deployment.materialize(original, owner, definition.declaration(), root.id(), id, ref, now, evidence));
        if (!staged.id().equals(id) || !staged.capabilityId().equals(root.id()) || !staged.scope().equals(scope) || !staged.ref().equals(ref)
                || staged.kind() != definition.kind() || !AgentCapabilitySpecification.from(staged).equals(definition.specification())
                || staged.status() != AgentCapabilityVersionStatus.STAGED
                || !staged.createdBy().equals(actor) || !staged.createdAt().equals(now) || !staged.updatedAt().equals(now) || staged.versionNo() != 0) throw changed();
        deployment.verifyNativeVersion(staged);
        if (created) repository.insert(root);
        else if (disposition == AgentPublicationDisposition.CURRENT) {
            var next = new AgentCapability(root.id(), scope, root.code(), definition.name(), definition.kind(), root.status(), root.createdBy(), root.createdAt(), actor, now,
                    Math.addExact(root.versionNo(), 1));
            if (!repository.updateIfVersionMatches(next, root.versionNo())) throw changed();
        }
        repository.insertVersion(staged);
        var active = staged.activate(now);
        if (!repository.updateVersionStatusIfVersionMatches(active, staged.versionNo())) throw changed();
        if (disposition == AgentPublicationDisposition.CURRENT)
            selections.select(original, new NativeInstallationJournal.Key("AGENT_CAPABILITY", owner, definition.code()), root.id(), active.id(), false);
        return active;
    }
    private String compensation(NativeMetadataOwner owner, Definition definition, boolean lock) {
        var rows = new ArrayList<AgentCapabilityVersion>();
        var seen = new HashSet<Long>(); var id = definition.specification().compensationCapabilityVersionId();
        while (id != null) {
            if (!seen.add(id) || seen.size() > 512) throw changed();
            var scope = scope(owner);
            var currentId = id;
            var row = repository.findVisibleVersionsByIds(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(scope), List.of(currentId)).stream().filter(candidate -> candidate.id().equals(currentId))
                    .findFirst().orElse(null);
            // The exact ID remains authoritative; list order and inherited visibility never select another version.
            if (row == null || !row.id().equals(id) || !row.scope().appId().equals(scope.appId())
                    || !row.scope().equals(scope) && !(row.scope().scope() == io.saasforge.metadata.MetadataScope.APP)
                    || row.status() != AgentCapabilityVersionStatus.ACTIVE
                    || row.ref().capabilityCode().equals(definition.code())) throw changed();
            if (repository.findExactByCode(row.scope(), row.ref().capabilityCode())
                    .filter(parent -> parent.id().equals(row.capabilityId()) && parent.status() == AgentCapabilityStatus.ACTIVE)
                    .isEmpty()) throw changed();
            deployment.verifyNativeVersion(row); rows.add(row); id = row.compensationCapabilityVersionId();
        }
        if (lock) {
            rows.stream().sorted(Comparator.comparing(AgentCapabilityVersion::id))
                    .forEach(row -> repository.lockExactHistory(row.scope(), row.capabilityId()));
            return compensation(owner, definition, false);
        }
        return digest(rows);
    }
    private Projection authorBefore(SecurityContext original, Prepared prepared, Long installedId) {
        requirePrepared(original, prepared);
        var fact = journal.findInstallation(key(prepared), prepared.reference(), installedId).orElseThrow(AgentCapabilityInstallationService::changed);
        try { return mapper().readValue(fact.beforeProjectionJson(), Projection.class); }
        catch (JacksonException invalid) { throw changed(); }
    }
    private void restoreAuthor(SecurityContext original, Prepared prepared, Long installedId, AgentCapability root) {
        var author = authorBefore(original, prepared, installedId).author();
        String name = author == null ? root.name() : author.name();

        var now = clock.instant(); var actor = original.actor().actorId();
        var next = new AgentCapability(root.id(), root.scope(), root.code(), name, root.kind(), root.status(), root.createdBy(), root.createdAt(), actor, now, Math.addExact(root.versionNo(), 1));
        if (!repository.updateIfVersionMatches(next, root.versionNo())) throw changed();
    }
    private String nativeProjectionJson(State state) {
        var author = state.root() == null || state.withdrawn() ? null : new AgentAuthorPresentation(state.root().name(), null);
        return JsonContractSupport.canonicalJson(mapper().valueToTree(new Projection(projection(state), author)));
    }
    private static void requireWritable(State state) {
        if (state.root() != null && state.root().status() != AgentCapabilityStatus.ACTIVE) throw changed();
    }
    private void requirePrepared(SecurityContext original, Prepared prepared) {
        requireOwner(original, prepared.owner(), "agent:capability:manage");
        if (!Objects.equals(original.appId(), prepared.entryAppId()) || !Objects.equals(original.tenantId(), prepared.operationTenantId())
                || !Objects.equals(original.sessionId(), prepared.sessionId()) || !Objects.equals(original.actor().actorId(), prepared.requestedBy())) throw changed();
    }
    private static void transaction() {
        if (!TransactionSynchronizationManager.isActualTransactionActive() || TransactionSynchronizationManager.isCurrentTransactionReadOnly()) throw changed();
    }
    private static NativeInstallationJournal.Key key(Prepared prepared) {
        return new NativeInstallationJournal.Key("AGENT_CAPABILITY", prepared.owner(), prepared.definition().code());
    }
    private static ObjectMapper mapper() {
        return AgentCanonicalJson.nativeMapper();
    }
    public Definition projection(State state) { return state.selected() == null ? null : definition(state.root(), state.selected()); }
    private static Definition definition(AgentCapability root, AgentCapabilityVersion version) {
        return new Definition(root.code(), root.name(), version.kind(), AgentCapabilitySpecification.from(version));
    }
    public record Projection(Definition definition, AgentAuthorPresentation author) { }
    public static String projectionJson(Definition definition) { return JsonContractSupport.canonicalJson(mapper().valueToTree(new Projection(definition, null))); }
    private void requireOwner(SecurityContext original, NativeMetadataOwner owner, String permission) {
        if (original == null || original.sessionId() == null || original.actor() == null || original.actor().actorType() != PrincipalType.SYS_USER
                || !Objects.equals(original.appId(), owner.appId()) || !Set.of(MetadataScope.APP, MetadataScope.TENANT).contains(owner.scope())) throw changed();
        AgentCallerContexts.requireAuthenticated(original);
        var allowed = authority.requireAllowed(original, owner, permission);
        if (!allowed.owner().equals(owner) || owner.scope().equals(MetadataScope.APP) && !allowed.superAdministrator()) throw changed();
    }
    private static MetadataOwner scope(NativeMetadataOwner owner) { return io.saasforge.agent.core.scope.AgentMetadataOwners.fromCoordinates(owner.appId(), owner.tenantId()); }
    public static String digest(Object value) { return AgentCanonicalJson.sha256Value(value); }
    private static IllegalStateException changed() { return new IllegalStateException("AGENT_CAPABILITY_INSTALLATION_CHANGED"); }
}
