package io.saasforge.contract.application;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.contract.domain.ContractTemplate;
import io.saasforge.contract.domain.ContractTemplateDefinition;
import io.saasforge.contract.domain.ContractTemplateStatus;
import io.saasforge.contract.port.ContractTemplateInstallationRepository;
import io.saasforge.contract.port.ContractTemplateInstallationRepository.Candidate;
import io.saasforge.contract.port.ContractTemplateInstallationRepository.State;
import io.saasforge.contract.port.ContractTemplatePublicationRepository;
import io.saasforge.document.application.DocumentTemplateInstallationService;
import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;
import io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort;
import io.saasforge.metadata.installation.NativeInstallationJournal;
import io.saasforge.metadata.installation.NativeInstallationReference;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.Objects;
import java.util.function.Supplier;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Native preparation reserves independent content; readiness and publication require separate target evidence. */
public final class ContractTemplateInstallationService {
    public record Prepared(NativeMetadataOwner owner, NativeInstallationReference reference, String templateCode, Long versionId, String baselineDigest) { }
    public record Projection(Long publishedVersionId, ContractTemplateStatus status, String templateName,
            String bizScene, String description) { }
    public record PreviewTarget(io.saasforge.contract.domain.ContractTemplateVersion version,
            ContractTemplateDefinition definition, DocumentTemplateInstallationService.Prepared plannedDocument,
            String baselineDigest, Long publicationActionId) { }
    private final ContractTemplateInstallationRepository repository;
    private final ContractTemplatePublicationRepository publications;
    private final io.saasforge.contract.port.ContractTemplateVersionRepository versions;
    private final MetadataOwnerAuthorizationPort authority;
    private final NativeInstallationJournal journal;
    private final TransactionOperations transactions;
    private final Supplier<Long> ids;
    private final Clock clock;
    private final tools.jackson.databind.ObjectMapper json = JsonContractSupport.strictMapper();
    private final ContractTemplateDefinitionCodec contentCodec = new ContractTemplateDefinitionCodec();
    public ContractTemplateInstallationService(ContractTemplateInstallationRepository repository, ContractTemplatePublicationRepository publications,
            io.saasforge.contract.port.ContractTemplateVersionRepository versions,
            MetadataOwnerAuthorizationPort authority, NativeInstallationJournal journal, TransactionOperations transactions, Supplier<Long> ids, Clock clock) {
        this.repository=Objects.requireNonNull(repository);this.publications=Objects.requireNonNull(publications);this.versions=Objects.requireNonNull(versions);this.authority=Objects.requireNonNull(authority);
        this.journal=Objects.requireNonNull(journal);this.transactions=Objects.requireNonNull(transactions);this.ids=Objects.requireNonNull(ids);this.clock=Objects.requireNonNull(clock);
    }
    public Prepared prepare(SecurityContext original, NativeMetadataOwner owner, NativeInstallationReference reference,
            ContractTemplateDefinition definition, DocumentTemplateInstallationService.Prepared plannedDocument,
            io.saasforge.metadata.installation.NativeExecutionFence fence) {
        outsideTransaction();requireOwner(original,owner);Objects.requireNonNull(reference);contentCodec.encode(definition);
        if (!owner.appId().equals(definition.document().appId())) throw changed();
        return Objects.requireNonNull(transactions.execute(status -> {
            fence.requireCurrent(true);
            requireOwner(original,owner);var key=key(owner,definition.templateCode());journal.lock(key);
            var existing=repository.find(owner.appId(),definition.templateCode(),reference);
            if (existing.isPresent()) {
                var candidate=existing.orElseThrow();
                if (!candidate.definition().equals(definition) || !sameDocument(candidate.plannedDocument(),plannedDocument)) throw changed();
                return describePreparation(original,owner,reference,definition.templateCode());
            }
            var before=repository.inspect(owner.appId(),definition.templateCode(),true);var reserved=before;var now=clock.instant();
            if (before.root()==null) {
                repository.createRoot(ContractTemplate.create(nextId(),owner.appId(),definition.templateCode(),definition.templateName(),definition.bizScene(),
                        definition.description(),original.actor().actorId(),now));
                reserved=repository.inspect(owner.appId(),definition.templateCode(),true);
            }
            var nativeIds=new ContractTemplateDefinition.NativeIdentities(owner.appId(),reserved.root().id(),nextId(),Math.addExact(reserved.latestBusinessVersion(),1),
                    definition.policy()==null?null:nextId(),definition.options().entities().stream().map(option -> nextId()).toList(),
                    definition.options().signers().stream().map(option -> nextId()).toList(),definition.options().seals().stream().map(option -> nextId()).toList());
            var version=definition.withNativeIdentities(nativeIds,original.actor().actorId(),now);
            repository.reserve(original,reference,definition,version,plannedDocument,reserved,now);
            var after=repository.inspect(owner.appId(),definition.templateCode(),true);
            journal.append(original,new NativeInstallationJournal.Fact(key,reference,version.id(),NativeInstallationJournal.Action.PREPARE,
                    projectionJson(before),projectionJson(after),stateDigest(after)));
            return new Prepared(owner,reference,definition.templateCode(),version.id(),stateDigest(after));
        }));
    }
    public Prepared describePreparation(SecurityContext original, NativeMetadataOwner owner, NativeInstallationReference reference,String code) {
        requireOwner(original,owner);var candidate=repository.find(owner.appId(),code,reference).orElseThrow(ContractTemplateInstallationService::changed);
        var fact=journal.findPreparation(key(owner,code),reference).orElseThrow(ContractTemplateInstallationService::changed);
        if (!fact.versionId().equals(candidate.version().id())) throw changed();
        return new Prepared(owner,reference,code,candidate.version().id(),fact.afterStateDigest());
    }
    public Candidate candidate(SecurityContext original, Prepared prepared) {
        Objects.requireNonNull(prepared);var actual=describePreparation(original,prepared.owner(),prepared.reference(),prepared.templateCode());
        if (!actual.equals(prepared)) throw changed();
        return repository.find(prepared.owner().appId(),prepared.templateCode(),prepared.reference()).orElseThrow(ContractTemplateInstallationService::changed);
    }
    public void verifyPreparation(SecurityContext original, Prepared prepared) {
        candidate(original,prepared);
        if (!stateDigest(inspect(original,prepared.owner(),prepared.templateCode())).equals(prepared.baselineDigest())) throw changed();
    }
    public PreviewTarget previewTarget(SecurityContext original, Prepared prepared,
            io.saasforge.contract.port.ContractInstallationPreviewRepository.Purpose purpose) {
        var candidate=candidate(original,prepared);
        if (purpose==io.saasforge.contract.port.ContractInstallationPreviewRepository.Purpose.INSTALL) {
            verifyPreparation(original,prepared);
            return new PreviewTarget(candidate.version(),candidate.definition(),candidate.plannedDocument(),prepared.baselineDigest(),null);
        }
        Objects.requireNonNull(purpose);
        var state=inspect(original,prepared.owner(),prepared.templateCode());
        var fact=journal.findInstallation(key(prepared.owner(),prepared.templateCode()),prepared.reference(),prepared.versionId()).orElseThrow(ContractTemplateInstallationService::changed);
        if (!fact.afterStateDigest().equals(stateDigest(state)) || !Objects.equals(state.root().currentPublishedVersionId(),prepared.versionId())) throw changed();
        Projection previous;
        try { previous=json.readValue(fact.beforeProjectionJson(),Projection.class); }
        catch (tools.jackson.core.JacksonException invalid) { throw changed(); }
        if (previous.publishedVersionId()==null) throw changed();
        var publication=describePublication(original,prepared.owner(),prepared.templateCode(),previous.publishedVersionId());
        var version=versions.findById(original.appId(),publication.versionId()).orElseThrow(ContractTemplateInstallationService::changed);
        if (version.status()!=io.saasforge.contract.domain.ContractTemplateVersionStatus.RETIRED || !version.templateId().equals(state.root().id())) throw changed();
        var definition=publication.content();var root=state.root();
        var snapshotRoot=new ContractTemplate(root.id(),root.appId(),root.templateCode(),definition.templateName(),definition.bizScene(),root.status(),
                root.currentPublishedVersionId(),definition.description(),root.createdBy(),root.updatedBy(),root.createdAt(),root.updatedAt(),root.versionNo());
        if (!ContractTemplateDefinition.from(snapshotRoot,version).equals(definition)) throw changed();
        return new PreviewTarget(version,definition,null,stateDigest(state),publication.actionId());
    }
    public PreviewTarget requirePreviewTarget(SecurityContext original, Prepared prepared,
            io.saasforge.contract.port.ContractInstallationPreviewRepository.Request request) {
        var target=previewTarget(original,prepared,request.purpose());
        if (!request.appId().equals(original.appId()) || !request.operationTenantId().equals(original.tenantId())
                || !request.sessionId().equals(original.sessionId()) || !request.requestedBy().equals(original.actor().actorId())
                || !request.candidateVersionId().equals(prepared.versionId()) || !target.version().id().equals(request.targetVersionId())
                || !Objects.equals(target.publicationActionId(),request.publicationActionId()) || !target.baselineDigest().equals(request.baselineDigest())
                || !contentDigest(target.definition()).equals(request.contentDigest()) || !request.expiresAt().isAfter(clock.instant())) throw changed();
        return target;
    }
    public State inspect(SecurityContext original,NativeMetadataOwner owner,String code) { requireOwner(original,owner);return repository.inspect(owner.appId(),code,false); }
    public State lock(SecurityContext original,Prepared prepared) {
        candidate(original,prepared);journal.lock(key(prepared.owner(),prepared.templateCode()));return repository.inspect(prepared.owner().appId(),prepared.templateCode(),true);
    }
    public ContractTemplatePublicationRepository.Publication describePublication(SecurityContext original,NativeMetadataOwner owner,String code,Long versionId) {
        requireOwner(original,owner,"contract:template:read");return publications.findByVersion(owner.appId(),code,versionId).orElseThrow(ContractTemplateInstallationService::changed);
    }
    public ContractTemplatePublicationRepository.Publication describePublicationVersion(SecurityContext original,NativeMetadataOwner owner,String code,int version) {
        requireOwner(original,owner,"contract:template:read");return publications.findByBusinessVersion(owner.appId(),code,version).orElseThrow(ContractTemplateInstallationService::changed);
    }
    public io.saasforge.contract.domain.ContractTemplateVersion publicationVersion(SecurityContext original,NativeMetadataOwner owner,String code,Long id) {
        var fact=describePublication(original,owner,code,id);
        var version=versions.findById(owner.appId(),id).orElseThrow(ContractTemplateInstallationService::changed);
        if (!version.templateId().equals(fact.templateId()) || version.status()!=io.saasforge.contract.domain.ContractTemplateVersionStatus.PUBLISHED
                && version.status()!=io.saasforge.contract.domain.ContractTemplateVersionStatus.RETIRED) throw changed();
        return version;
    }
    public String stateDigest(State state) { return Sha256Digests.bytes(Objects.requireNonNull(state).fullNativeJson().getBytes(StandardCharsets.UTF_8)); }
    public String contentDigest(ContractTemplateDefinition definition) { return contentCodec.digest(definition); }
    public Projection projection(State state) {
        var root=state.root();return root==null ? new Projection(null,null,null,null,null)
                : new Projection(root.currentPublishedVersionId(),root.status(),root.templateName(),root.bizScene(),root.description());
    }
    public String projectionJson(State state) { return JsonContractSupport.canonicalJson(json.valueToTree(projection(state))); }
    private void requireOwner(SecurityContext original,NativeMetadataOwner owner) { requireOwner(original,owner,"contract:template:manage"); }
    private void requireOwner(SecurityContext original,NativeMetadataOwner owner,String permission) {
        Objects.requireNonNull(original);Objects.requireNonNull(owner);
        if (!owner.scope().equals(MetadataScope.APP) || !original.appId().equals(owner.appId()) || original.actor().actorType()!=PrincipalType.SYS_USER
                || original.authMethod()!=AuthenticationMethod.BEARER || original.sessionId()==null || original.sessionId()<=0) throw changed();
        authority.requireAllowed(original,owner,permission);
    }
    private static boolean sameDocument(DocumentTemplateInstallationService.Prepared left,DocumentTemplateInstallationService.Prepared right) {
        if (left==null || right==null) return left==right;
        return left.owner().equals(right.owner()) && left.identity().equals(right.identity()) && left.reference().equals(right.reference())
                && left.templateId().equals(right.templateId()) && left.revisionId().equals(right.revisionId());
    }
    private static NativeInstallationJournal.Key key(NativeMetadataOwner owner,String code) { return new NativeInstallationJournal.Key("CONTRACT_TEMPLATE",owner,code); }
    private Long nextId() { var id=ids.get();if (id==null || id<=0) throw changed();return id; }
    private static void outsideTransaction() { if (TransactionSynchronizationManager.isActualTransactionActive()) throw new IllegalStateException("Preparation requires an independent transaction boundary"); }
    private static ApplicationException changed() { return new ApplicationException(ErrorType.CONFLICT,"CONTRACT_INSTALLATION_CHANGED","Exact contract installation state changed"); }
}
