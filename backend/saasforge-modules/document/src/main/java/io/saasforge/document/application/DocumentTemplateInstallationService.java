package io.saasforge.document.application;

import io.saasforge.metadata.MetadataScope;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.document.domain.DocumentTemplateContent;
import io.saasforge.metadata.installation.MetadataMaintenanceActor;
import io.saasforge.document.domain.DocumentTemplateDefinition;
import io.saasforge.document.domain.DocumentTemplateIdentity;
import io.saasforge.document.domain.DocumentTemplateRevision;
import io.saasforge.document.domain.DocumentTemplateSourceType;
import io.saasforge.document.domain.DocumentTemplateStatus;
import io.saasforge.document.port.DocumentInstallationValidator;
import io.saasforge.document.port.DocumentInstallationPublicationFiles;
import io.saasforge.document.port.DocumentTemplateInstallationRepository;
import io.saasforge.document.port.DocumentTemplateInstallationRepository.Candidate;
import io.saasforge.document.port.DocumentTemplateInstallationRepository.Evidence;
import io.saasforge.document.port.DocumentTemplateInstallationRepository.Publication;
import io.saasforge.document.port.DocumentTemplateInstallationRepository.State;
import io.saasforge.document.port.DocumentTemplateInstallationRepository.Transition;
import io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort;
import io.saasforge.metadata.installation.NativeInstallationJournal;
import io.saasforge.metadata.installation.NativeInstallationReference;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Real independent candidate -> outside-TX target validation -> short selection transaction. */
public final class DocumentTemplateInstallationService {
    public record Prepared(NativeMetadataOwner owner, DocumentTemplateIdentity identity, NativeInstallationReference reference,
            Long templateId, Long revisionId, Long evidenceId, String baselineDigest) { }
    public record Applied(Prepared prepared, State before, State after) { }
    public record Restoration(Prepared prepared, Long evidenceId, String baselineDigest) { }
    public record Projection(Long publishedRevisionId) { }
    public record Source(DocumentTemplateRevision revision, DocumentTemplateContent content) { }
    private final DocumentTemplateInstallationRepository repository;
    private final MetadataOwnerAuthorizationPort authority;
    private final NativeInstallationJournal journal;
    private final DocumentTemplateContentCodec codec;
    private final DocumentInstallationValidator validator;
    private final DocumentInstallationPublicationFiles publicationFiles;
    private final TransactionTemplate transactions;
    private final Clock clock;
    private final Supplier<Long> ids;
    private final ObjectMapper json = JsonContractSupport.strictCopy(new tools.jackson.databind.json.JsonMapper().rebuild().findAndAddModules().build());

    public DocumentTemplateInstallationService(DocumentTemplateInstallationRepository repository, MetadataOwnerAuthorizationPort authority,
            NativeInstallationJournal journal, DocumentTemplateContentCodec codec, DocumentInstallationValidator validator,
            DocumentInstallationPublicationFiles publicationFiles, TransactionTemplate transactions, Clock clock, Supplier<Long> ids) {
        this.repository = Objects.requireNonNull(repository); this.authority = Objects.requireNonNull(authority); this.journal = Objects.requireNonNull(journal);
        this.codec = Objects.requireNonNull(codec); this.validator = Objects.requireNonNull(validator); this.transactions = Objects.requireNonNull(transactions);
        this.publicationFiles = Objects.requireNonNull(publicationFiles);
        this.clock = Objects.requireNonNull(clock); this.ids = Objects.requireNonNull(ids);
    }
    public State inspect(SecurityContext original, NativeMetadataOwner owner, DocumentTemplateIdentity identity) {
        requireOwner(original, owner); return repository.inspect(owner.appId(), identity, false);
    }
    public State lock(SecurityContext original, Prepared prepared) {
        writeTransaction(); requirePrepared(original, prepared); requireCandidate(original, prepared);
        journal.lock(key(prepared.owner(), prepared.identity()));
        return repository.inspect(prepared.owner().appId(), prepared.identity(), true);
    }
    public Source describePublication(SecurityContext original, NativeMetadataOwner owner, DocumentTemplateIdentity identity, Long revisionId) {
        requireOwner(original, owner);
        var state = repository.inspect(owner.appId(), identity, false);
        if (state.templateId() == null || state.publications().stream().noneMatch(value -> value.revisionId().equals(revisionId))) throw changed();
        var revision = requireRevision(owner.appId(), state.templateId(), revisionId);
        var content = codec.decode(revision.snapshotJson());
        if (!revision.digest().equals(codec.digest(revision.snapshotJson()))
                || !identity.equals(new DocumentTemplateIdentity(content.template().templateCode(), content.template().templateVersion()))
                || content.template().source().type() != DocumentTemplateSourceType.FILE_ASSET
                || content.template().status() != DocumentTemplateStatus.ACTIVE && content.template().status() != DocumentTemplateStatus.RETIRED) throw changed();
        return new Source(revision, content);
    }
    public Source describePublicationVersion(SecurityContext original, NativeMetadataOwner owner, DocumentTemplateIdentity identity, long revisionNo) {
        requireOwner(original, owner); if (revisionNo <= 0) throw changed();
        var state = repository.inspect(owner.appId(), identity, false);
        var revision = state.revisions().stream().filter(value -> value.revisionNo() == revisionNo).findFirst().orElseThrow(DocumentTemplateInstallationService::changed);
        return describePublication(original, owner, identity, revision.id());
    }
    public Source describePublicationById(SecurityContext original, NativeMetadataOwner owner, Long templateId, Long revisionId) {
        requireOwner(original, owner);
        var revision = requireRevision(owner.appId(), templateId, revisionId);
        var content = codec.decode(revision.snapshotJson());
        var identity = new DocumentTemplateIdentity(content.template().templateCode(), content.template().templateVersion());
        var source = describePublication(original, owner, identity, revisionId);
        if (!Objects.equals(templateId, source.revision().templateId())) throw changed();
        return source;
    }
    public Prepared describePreparation(SecurityContext original, NativeMetadataOwner owner, NativeInstallationReference reference, DocumentTemplateIdentity identity) {
        requireOwner(original, owner);
        var candidate = repository.candidate(owner.appId(), identity, reference).orElseThrow(DocumentTemplateInstallationService::changed);
        requireCandidate(original, candidate);
        if (!candidate.resourceCode().equals(identity.resourceCode()) || !candidate.reference().equals(reference)) throw changed();
        var evidence = repository.latestEvidence(owner.appId(), candidate.templateId(), candidate.revisionId(), "INSTALL").orElseThrow(DocumentTemplateInstallationService::changed);
        requireEvidenceFacts(candidate, evidence.id(), "INSTALL", candidate.revisionId(), candidate.baselineDigest());
        return new Prepared(owner, identity, reference, candidate.templateId(), candidate.revisionId(), evidence.id(), candidate.baselineDigest());
    }
    /** Installation-owned content only; it does not alter the ordinary published reader. */
    public DocumentTemplateContent preparedContent(SecurityContext original, Prepared prepared) {
        requirePrepared(original, prepared); var candidate = requireCandidate(original, prepared);
        requireEvidence(original, candidate, prepared.evidenceId(), "INSTALL", prepared.revisionId(), prepared.baselineDigest());
        var state = inspect(original, prepared.owner(), prepared.identity()); var digest = stateDigest(state);
        if (!prepared.baselineDigest().equals(digest)) {
            var fact = journal.findInstallation(key(prepared.owner(), prepared.identity()), prepared.reference(), prepared.revisionId()).orElseThrow(DocumentTemplateInstallationService::changed);
            if (!fact.afterStateDigest().equals(digest) || !prepared.revisionId().equals(state.publishedRevisionId())) throw changed();
        }
        return codec.decode(requireRevision(prepared.owner().appId(), prepared.templateId(), prepared.revisionId()).snapshotJson());
    }
    public DocumentTemplateContent candidateContent(SecurityContext original, Prepared prepared) {
        requirePrepared(original, prepared); requireCandidate(original, prepared);
        var revision = requireRevision(prepared.owner().appId(), prepared.templateId(), prepared.revisionId());
        if (!revision.digest().equals(codec.digest(revision.snapshotJson()))) throw changed();
        return codec.decode(revision.snapshotJson());
    }
    public void verifyPreparation(SecurityContext original, Prepared prepared) {
        preparedContent(original, prepared);
        if (!prepared.baselineDigest().equals(stateDigest(inspect(original, prepared.owner(), prepared.identity())))) throw changed();
    }
    public Prepared prepareInstallationContent(SecurityContext original, NativeMetadataOwner owner, NativeInstallationReference reference, DocumentTemplateDefinition definition,
            io.saasforge.metadata.installation.NativeExecutionFence fence) {
        outsideTransaction(); requireOwner(original, owner); Objects.requireNonNull(reference); Objects.requireNonNull(definition);
        var key = key(owner, definition.identity());
        Candidate candidate = Objects.requireNonNull(transactions.execute(status -> {
            fence.requireCurrent(true);
            requireOwner(original, owner); journal.lock(key);
            var before = repository.inspect(owner.appId(), definition.identity(), true);
            var existing = repository.candidate(owner.appId(), definition.identity(), reference);
            if (existing.isPresent()) {
                var stored = existing.get(); requireCandidate(original, stored);
                var revision = repository.revision(owner.appId(), stored.templateId(), stored.revisionId()).orElseThrow(DocumentTemplateInstallationService::changed);
                var content = codec.decode(revision.snapshotJson());
                Map<String, Long> mappings = new HashMap<>(); content.mappings().forEach(mapping -> mappings.put(mapping.mappingCode(), mapping.id()));
                if (!definition.withNativeIdentities(owner.appId(), stored.templateId(), content.template().versionNo(), mappings).equals(content)
                        || !stored.baselineDigest().equals(stateDigest(before))) throw changed();
                return stored;
            }
            var previouslyPublished = before.publishedRevisionId();
            if (previouslyPublished != null && before.publications().stream().noneMatch(action -> action.revisionId().equals(previouslyPublished)))
                throw new IllegalStateException("DOCUMENT_HISTORICAL_PUBLICATION_AUTHORITY_REQUIRED");
            Long templateId = before.templateId() == null ? nextId() : before.templateId();
            Map<String, Long> mappings = new HashMap<>(); definition.mappings().forEach(mapping -> mappings.put(mapping.mappingCode(), nextId()));
            var content = definition.withNativeIdentities(owner.appId(), templateId, Math.addExact(before.rowVersionNo(), 1), mappings);
            var snapshot = codec.encode(content); var at = now();
            if (before.templateId() == null) {
                repository.createInstallationRoot(content, MetadataMaintenanceActor.from(original), at);
                before = repository.inspect(owner.appId(), definition.identity(), true);
            }
            var revision = new DocumentTemplateRevision(nextId(), owner.appId(), templateId, Math.addExact(before.revisionNo(), 1), snapshot,
                    codec.digest(snapshot), "SYS_USER", original.actor().actorId(), null, at);
            repository.reserve(revision, before, at);
            var after = repository.inspect(owner.appId(), definition.identity(), true);
            long actionId = journal.append(original, new NativeInstallationJournal.Fact(key, reference, revision.id(), NativeInstallationJournal.Action.PREPARE,
                    projectionJson(before), projectionJson(after), stateDigest(after)));
            var created = new Candidate(owner.appId(), templateId, revision.id(), definition.identity().resourceCode(), reference, actionId,
                    before.publishedRevisionId(), stateDigest(after), original.actor().actorId(), original.tenantId(), at);
            repository.appendCandidate(created); return created;
        }));
        var baseline = repository.inspect(owner.appId(), definition.identity(), false);
        if (!candidate.baselineDigest().equals(stateDigest(baseline))) throw changed();
        var revision = requireRevision(owner.appId(), candidate.templateId(), candidate.revisionId());
        var validation = targetValidation(original, owner, revision, fence);
        var evidence = evidence(original, candidate, revision.id(), "INSTALL", validation, stateDigest(baseline));
        transactions.executeWithoutResult(status -> {
            fence.requireCurrent(true);
            requireOwner(original, owner); journal.lock(key);
            if (!baseline.equals(repository.inspect(owner.appId(), definition.identity(), true))) throw changed();
            repository.appendEvidence(evidence);
        });
        return new Prepared(owner, definition.identity(), reference, candidate.templateId(), revision.id(), evidence.id(), evidence.baselineDigest());
    }
    public Applied finalizeInstallationPublication(SecurityContext original, Prepared prepared, State expected) {
        writeTransaction(); requirePrepared(original, prepared); journal.lock(key(prepared.owner(), prepared.identity()));
        var before = repository.inspect(prepared.owner().appId(), prepared.identity(), true);
        if (!before.equals(expected) || !stateDigest(before).equals(prepared.baselineDigest())) throw changed();
        var candidate = requireCandidate(original, prepared);
        var evidence = requireEvidence(original, candidate, prepared.evidenceId(), "INSTALL", prepared.revisionId(), stateDigest(before));
        var revision = requireRevision(prepared.owner().appId(), prepared.templateId(), prepared.revisionId());
        var content = codec.decode(revision.snapshotJson());
        publicationFiles.requireAvailable(original, prepared.owner(), prepared.reference(), revision, content);
        var at = now(); var publication = new Publication(nextId(), prepared.revisionId(), original.actor().actorId(), at);
        var after = selected(before, prepared.revisionId(), at, publication, MetadataMaintenanceActor.from(original));
        long actionId = journal.append(original, new NativeInstallationJournal.Fact(key(prepared.owner(), prepared.identity()), prepared.reference(), prepared.revisionId(),
                NativeInstallationJournal.Action.INSTALL, projectionJson(before), projectionJson(after), stateDigest(after)));
        repository.appendTransition(new Transition(nextId(), prepared.owner().appId(), prepared.templateId(), prepared.revisionId(), evidence.id(), actionId,
                "INSTALL", before.rowVersionNo(), before.publishedRevisionId(), after.publishedRevisionId(), original.actor().actorId(), at));
        repository.selectPublication(prepared.owner().appId(), before, prepared.revisionId(), MetadataMaintenanceActor.from(original), at);
        repository.appendPublication(prepared.owner().appId(), prepared.templateId(), publication);
        publicationFiles.bindPublished(original, prepared.owner(), prepared.reference(), revision, content);
        var actual = repository.inspect(prepared.owner().appId(), prepared.identity(), true);
        if (!actual.equals(after)) throw changed();
        return new Applied(prepared, before, actual);
    }
    public Restoration prepareRestoration(SecurityContext original, Prepared prepared,
            io.saasforge.metadata.installation.NativeExecutionFence fence) {
        outsideTransaction(); requirePrepared(original, prepared);
        var candidate = requireCandidate(original, prepared); var before = inspect(original, prepared.owner(), prepared.identity());
        var fact = journal.findInstallation(key(prepared.owner(), prepared.identity()), prepared.reference(), prepared.revisionId()).orElseThrow(DocumentTemplateInstallationService::changed);
        if (!fact.afterStateDigest().equals(stateDigest(before)) || !fact.afterProjectionJson().equals(projectionJson(before))) throw changed();
        var old = candidate.beforePublishedRevisionId();
        DocumentInstallationValidator.Validation validation = null;
        if (old != null) {
            if (before.publications().stream().noneMatch(action -> action.revisionId().equals(old))) throw changed();
            validation = targetValidation(original, prepared.owner(), requireRevision(prepared.owner().appId(), prepared.templateId(), old), fence);
        }
        var evidence = evidence(original, candidate, old, "RESTORE", validation, stateDigest(before));
        transactions.executeWithoutResult(status -> {
            fence.requireCurrent(true);
            requireOwner(original, prepared.owner()); journal.lock(key(prepared.owner(), prepared.identity()));
            if (!before.equals(repository.inspect(prepared.owner().appId(), prepared.identity(), true))) throw changed();
            repository.appendEvidence(evidence);
        });
        return new Restoration(prepared, evidence.id(), evidence.baselineDigest());
    }
    public void restore(SecurityContext original, Restoration restoration) {
        writeTransaction(); var prepared = restoration.prepared(); requirePrepared(original, prepared); journal.lock(key(prepared.owner(), prepared.identity()));
        var candidate = requireCandidate(original, prepared); var before = repository.inspect(prepared.owner().appId(), prepared.identity(), true);
        var fact = journal.findInstallation(key(prepared.owner(), prepared.identity()), prepared.reference(), prepared.revisionId()).orElseThrow(DocumentTemplateInstallationService::changed);
        if (!fact.afterStateDigest().equals(stateDigest(before)) || !restoration.baselineDigest().equals(stateDigest(before))) throw changed();
        var target = candidate.beforePublishedRevisionId();
        var evidence = requireEvidence(original, candidate, restoration.evidenceId(), "RESTORE", target, stateDigest(before));
        if (target != null) {
            var revision = requireRevision(prepared.owner().appId(), prepared.templateId(), target);
            publicationFiles.requireAvailable(original, prepared.owner(), prepared.reference(), revision, codec.decode(revision.snapshotJson()));
        }
        var at = now(); var after = selected(before, target, at, null, MetadataMaintenanceActor.from(original));
        long actionId = journal.append(original, new NativeInstallationJournal.Fact(key(prepared.owner(), prepared.identity()), prepared.reference(), prepared.revisionId(),
                NativeInstallationJournal.Action.RESTORE, projectionJson(before), projectionJson(after), stateDigest(after)));
        repository.appendTransition(new Transition(nextId(), prepared.owner().appId(), prepared.templateId(), prepared.revisionId(), evidence.id(), actionId,
                "RESTORE", before.rowVersionNo(), before.publishedRevisionId(), target, original.actor().actorId(), at));
        repository.selectPublication(prepared.owner().appId(), before, target, MetadataMaintenanceActor.from(original), at);
        if (!after.equals(repository.inspect(prepared.owner().appId(), prepared.identity(), true))) throw changed();
    }
    public Restoration describeRestoration(SecurityContext original, Prepared prepared) {
        requirePrepared(original, prepared); var candidate = requireCandidate(original, prepared);
        var state = inspect(original, prepared.owner(), prepared.identity());
        var fact = journal.findInstallation(key(prepared.owner(), prepared.identity()), prepared.reference(), prepared.revisionId()).orElseThrow(DocumentTemplateInstallationService::changed);
        if (!fact.afterStateDigest().equals(stateDigest(state))) throw changed();
        var evidence = repository.latestEvidence(prepared.owner().appId(), prepared.templateId(), prepared.revisionId(), "RESTORE").orElseThrow(DocumentTemplateInstallationService::changed);
        requireEvidence(original, candidate, evidence.id(), "RESTORE", candidate.beforePublishedRevisionId(), stateDigest(state));
        return new Restoration(prepared, evidence.id(), evidence.baselineDigest());
    }
    public String contentDigest(DocumentTemplateContent content) { return codec.digest(codec.encode(content)); }
    public String stateDigest(State state) { return codec.digest(canonicalJson(state)); }
    private String projectionJson(State state) { return canonicalJson(new Projection(state.publishedRevisionId())); }
    private String canonicalJson(Object value) { return JsonContractSupport.canonicalJson(json.valueToTree(value)); }
    private State selected(State before, Long revision, Instant at, Publication publication, MetadataMaintenanceActor actor) {
        var publications = new java.util.ArrayList<>(before.publications()); if (publication != null) publications.add(publication);
        publications.sort(Comparator.comparing(Publication::id));
        return new State(before.templateId(), Math.addExact(before.rowVersionNo(), 1), before.revisionNo(), before.draftRevisionId(), revision,
                at, actor, before.authorJson(), before.mappingsJson(), before.revisions(), publications);
    }
    private Evidence evidence(SecurityContext original, Candidate candidate, Long revisionId, String operation,
            DocumentInstallationValidator.Validation validation, String baseline) {
        var at = now();
        return new Evidence(nextId(), candidate.appId(), candidate.templateId(), candidate.revisionId(), revisionId, operation,
                validation == null ? codec.digest(canonicalJson(new Projection(null))) : validation.inputDigest(),
                validation == null ? null : validation.sourceDigest(), validation == null ? null : validation.previewDigest(), baseline,
                original.actor().actorId(), original.tenantId(), at, at.plusSeconds(600));
    }
    private DocumentInstallationValidator.Validation targetValidation(SecurityContext original, NativeMetadataOwner owner, DocumentTemplateRevision revision,
            io.saasforge.metadata.installation.NativeExecutionFence fence) {
        outsideTransaction(); requireOwner(original, owner);
        var content = codec.decode(revision.snapshotJson()); var template = content.template();
        if (!codec.digest(revision.snapshotJson()).equals(revision.digest()) || template.source().type() != DocumentTemplateSourceType.FILE_ASSET
                || template.status() != DocumentTemplateStatus.ACTIVE && template.status() != DocumentTemplateStatus.RETIRED) throw changed();
        var proof = Objects.requireNonNull(validator.validate(original, owner, revision, content, fence));
        if (!revision.digest().equals(proof.inputDigest()) || !template.checksumSha256().equals(proof.sourceDigest())) throw changed();
        requireOwner(original, owner); return proof;
    }
    private DocumentTemplateRevision requireRevision(Long app, Long template, Long id) {
        return repository.revision(app, template, id).orElseThrow(DocumentTemplateInstallationService::changed);
    }
    private Candidate requireCandidate(SecurityContext original, Prepared prepared) {
        var candidate = repository.candidate(prepared.owner().appId(), prepared.identity(), prepared.reference()).orElseThrow(DocumentTemplateInstallationService::changed);
        if (!candidate.templateId().equals(prepared.templateId()) || !candidate.revisionId().equals(prepared.revisionId())
                || !candidate.resourceCode().equals(prepared.identity().resourceCode()) || !candidate.reference().equals(prepared.reference())
                || !candidate.baselineDigest().equals(prepared.baselineDigest())) throw changed();
        requireCandidate(original, candidate);
        return candidate;
    }
    private void requireCandidate(SecurityContext original, Candidate candidate) {
        // Preparation provenance stays immutable; current owner authorization is checked by the calling entry point.
        if (!candidate.appId().equals(original.appId()) || candidate.actorId() == null || candidate.actorId() <= 0
                || candidate.operationTenantId() == null || candidate.operationTenantId() <= 0) throw changed();
    }
    private Evidence requireEvidence(SecurityContext original, Candidate candidate, Long id, String operation, Long revisionId, String baseline) {
        var evidence = requireEvidenceFacts(candidate, id, operation, revisionId, baseline);
        if (!evidence.actorId().equals(original.actor().actorId()) || !evidence.operationTenantId().equals(original.tenantId())
                || now().isBefore(evidence.at()) || !now().isBefore(evidence.expiresAt())) throw changed();
        return evidence;
    }
    private Evidence requireEvidenceFacts(Candidate candidate, Long id, String operation, Long revisionId, String baseline) {
        var evidence = repository.evidence(candidate.appId(), candidate.templateId(), id).orElseThrow(DocumentTemplateInstallationService::changed);
        if (!evidence.id().equals(id) || !evidence.appId().equals(candidate.appId()) || !evidence.templateId().equals(candidate.templateId())
                || !evidence.candidateRevisionId().equals(candidate.revisionId()) || !Objects.equals(evidence.validationRevisionId(), revisionId)
                || !evidence.operation().equals(operation) || !evidence.baselineDigest().equals(baseline)
                || evidence.actorId() == null || evidence.actorId() <= 0
                || evidence.operationTenantId() == null || evidence.operationTenantId() <= 0) throw changed();
        if (revisionId != null) {
            var revision = requireRevision(candidate.appId(), candidate.templateId(), revisionId);
            if (!revision.digest().equals(evidence.inputDigest()) || !codec.decode(revision.snapshotJson()).template().checksumSha256().equals(evidence.sourceDigest())) throw changed();
        }
        return evidence;
    }
    private void requirePrepared(SecurityContext original, Prepared prepared) { Objects.requireNonNull(prepared); requireOwner(original, prepared.owner()); }
    private void requireOwner(SecurityContext original, NativeMetadataOwner owner) {
        if (original == null || original.actor().actorType() != PrincipalType.SYS_USER || original.actor().actorId() == null || original.actor().actorId() <= 0
                || original.authMethod() != AuthenticationMethod.BEARER || original.sessionId() == null || original.sessionId() <= 0
                || owner == null || !owner.scope().equals(MetadataScope.APP) || !owner.appId().equals(original.appId())) throw changed();
        var allowed = authority.requireAllowed(original, owner, DocumentTemplateFiles.MANAGE_PERMISSION);
        if (allowed == null || !allowed.owner().equals(owner)) throw changed();
    }
    private static NativeInstallationJournal.Key key(NativeMetadataOwner owner, DocumentTemplateIdentity identity) { return new NativeInstallationJournal.Key("DOCUMENT_TEMPLATE", owner, identity.resourceCode()); }
    private Long nextId() { var id = ids.get(); if (id == null || id <= 0) throw changed(); return id; }
    private Instant now() { return clock.instant().truncatedTo(ChronoUnit.MICROS); }
    private static void outsideTransaction() { if (TransactionSynchronizationManager.isActualTransactionActive()) throw new IllegalStateException("Document target validation must run outside transactions"); }
    private static void writeTransaction() { if (!TransactionSynchronizationManager.isActualTransactionActive() || TransactionSynchronizationManager.isCurrentTransactionReadOnly()) throw changed(); }
    private static IllegalStateException changed() { return new IllegalStateException("DOCUMENT_INSTALLATION_CONFLICT"); }
}
