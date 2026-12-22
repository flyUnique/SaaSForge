package io.saasforge.contract.application;

import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.common.json.JsonValues;
import io.saasforge.contract.port.ContractInstallationPublicationFiles;
import io.saasforge.contract.port.ContractInstallationPreviewProofRepository;
import io.saasforge.contract.port.ContractInstallationPreviewRepository;
import io.saasforge.contract.port.ContractTemplateInstallationRepository;
import io.saasforge.contract.port.ContractTemplateOptionRepository;
import io.saasforge.contract.port.ContractTemplateRepository;
import io.saasforge.contract.port.ContractTemplateVersionRepository;
import io.saasforge.document.application.DocumentTemplateInstallationService;
import io.saasforge.metadata.installation.NativeInstallationJournal;
import io.saasforge.security.SecurityContext;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Atomic native publication consumes a current genuine worker proof and preserves authored versions/history. */
public final class ContractInstallationPublicationService {
    public record Applied(ContractTemplateInstallationService.Prepared prepared,ContractTemplateInstallationRepository.State before,
            ContractTemplateInstallationRepository.State after,Long publicationActionId,Long installationActionId) { }
    private final ContractTemplateInstallationService contracts;
    private final ContractInstallationPreviewRepository requests;
    private final ContractInstallationPreviewProofRepository proofs;
    private final ContractTemplateRepository roots;
    private final ContractTemplateVersionRepository versions;
    private final ContractTemplateOptionRepository options;
    private final DocumentTemplateInstallationService documents;
    private final ContractInstallationPublicationFiles files;
    private final NativeInstallationJournal journal;
    private final Supplier<Long> ids;
    private final Clock clock;
    private final ContractTemplateValidationService validation;
    private final tools.jackson.databind.ObjectMapper json=JsonContractSupport.strictMapper();
    private final ContractTemplateDefinitionCodec contentCodec=new ContractTemplateDefinitionCodec();
    public ContractInstallationPublicationService(ContractTemplateInstallationService contracts,ContractInstallationPreviewRepository requests,ContractInstallationPreviewProofRepository proofs,
            ContractTemplateRepository roots,ContractTemplateVersionRepository versions,ContractTemplateOptionRepository options,DocumentTemplateInstallationService documents,
            ContractInstallationPublicationFiles files,NativeInstallationJournal journal,Supplier<Long> ids,Clock clock,ContractTemplateValidationService validation) {
        this.contracts=Objects.requireNonNull(contracts);this.requests=Objects.requireNonNull(requests);this.proofs=Objects.requireNonNull(proofs);this.roots=Objects.requireNonNull(roots);
        this.versions=Objects.requireNonNull(versions);this.options=Objects.requireNonNull(options);this.documents=Objects.requireNonNull(documents);this.files=Objects.requireNonNull(files);
        this.journal=Objects.requireNonNull(journal);this.ids=Objects.requireNonNull(ids);this.clock=Objects.requireNonNull(clock);this.validation=Objects.requireNonNull(validation);
    }
    public Applied finalizeInstallationPublication(SecurityContext original,ContractTemplateInstallationService.Prepared prepared,ContractTemplateInstallationRepository.State expected,Long requestId) {
        if (!TransactionSynchronizationManager.isActualTransactionActive() || TransactionSynchronizationManager.isCurrentTransactionReadOnly())
            throw new IllegalStateException("Native contract publication requires a write transaction");
        var before=contracts.lock(original,prepared);if (!before.equals(expected)) throw changed();contracts.verifyPreparation(original,prepared);
        var candidate=contracts.candidate(original,prepared);var draft=candidate.version();
        var request=requests.find(original.appId(),requestId).orElseThrow(ContractInstallationPublicationService::changed);
        if (request.purpose()!=ContractInstallationPreviewRepository.Purpose.INSTALL || !request.targetVersionId().equals(prepared.versionId())
                || !request.candidateVersionId().equals(prepared.versionId()) || !request.requestedBy().equals(original.actor().actorId())
                || !request.sessionId().equals(original.sessionId()) || !request.operationTenantId().equals(original.tenantId())
                || !request.baselineDigest().equals(prepared.baselineDigest()) || !request.contentDigest().equals(contracts.contentDigest(candidate.definition()))) throw changed();
        var dependencies=requests.lockDependencies(candidate.definition());
        if (!request.dependenciesDigest().equals(dependencies) || !request.inputDigest().equals(ContractInstallationPreviewInputs.calculate(original,prepared.versionId(),request.purpose(),request.targetVersionId(),request.publicationActionId(),
                prepared.baselineDigest(),request.contentDigest(),dependencies))) throw changed();
        var document=documents.describePublicationById(original,prepared.owner(),draft.documentTemplateId(),draft.documentRevisionId());
        var proof=proofs.successful(original.appId(),request.id(),clock.instant()).orElseThrow(ContractInstallationPublicationService::changed);
        if (!proof.inputDigest().equals(request.inputDigest()) || !proof.jobId().equals(request.jobId())) throw changed();
        files.requireAvailable(original,prepared.owner(),prepared.reference(),proof,document);
        if (!proofs.successful(original.appId(),request.id(),clock.instant()).orElseThrow(ContractInstallationPublicationService::changed).equals(proof)) throw changed();
        if (!validation.validatePrepared(draft,document.content()).valid()) throw changed();
        var at=clock.instant();var actor=original.actor().actorId();
        var baseline=ContractTemplatePreviewDigest.calculate(draft.appId(),draft.templateId(),draft.id(),draft.documentTemplateId(),draft.documentRevisionId(),draft.documentMappingId(),draft.sampleData(),draft.signFieldSchema());
        var published=draft.saveConfiguration(draft.versionName(),draft.documentTemplateId(),draft.documentRevisionId(),draft.documentMappingId(),draft.variableSchema(),draft.signerSchema(),
                draft.signFieldSchema(),draft.sampleData(),draft.signingPolicy(),draft.signingOptions(),draft.changeSummary(),baseline,proof.pdfChecksum(),proof.pageCount(),proof.validatedAt(),actor,at)
                .markValidation(List.of(),actor,at).publish(actor,at);
        if (versions.findById(original.appId(),draft.id()).isPresent()) throw changed();
        var old=before.root().currentPublishedVersionId();
        if (old!=null) {
            var previous=versions.findById(original.appId(),old).orElseThrow(ContractInstallationPublicationService::changed);
            if (!versions.update(previous.retire(actor,at),previous.rowVersionNo())) throw changed();
        }
        versions.insert(draft);options.replaceDraftOptions(draft);
        if (!versions.update(published,draft.rowVersionNo())) throw changed();
        var definition=candidate.definition();
        var root=before.root().updateDetails(definition.templateName(),definition.bizScene(),definition.description(),actor,at).publish(published.id(),actor,at);
        if (!roots.update(root,before.root().versionNo())) throw changed();
        var publicationId=nextId();
        roots.appendChange(new ContractTemplateRepository.ContractTemplateChange(publicationId,original.appId(),root.id(),published.id(),"PUBLISH",actor,
                JsonValues.immutableJsonMap(Map.of("publicationContent",contentCodec.snapshot(definition),"installationReference",json.valueToTree(prepared.reference()),"previewRequestId",request.id().toString(),"previewProofId",proof.id().toString()), "contract publication snapshot"),"Metadata installation",at));
        var after=contracts.inspect(original,prepared.owner(),prepared.templateCode());
        var installationId=journal.append(original,new NativeInstallationJournal.Fact(new NativeInstallationJournal.Key("CONTRACT_TEMPLATE",prepared.owner(),prepared.templateCode()),
                prepared.reference(),published.id(),NativeInstallationJournal.Action.INSTALL,contracts.projectionJson(before),contracts.projectionJson(after),contracts.stateDigest(after)));
        return new Applied(prepared,before,after,publicationId,installationId);
    }
    public ContractTemplateInstallationRepository.State restoreInstallation(SecurityContext original,
            ContractTemplateInstallationService.Prepared prepared,ContractTemplateInstallationRepository.State expected,Long requestId) {
        if (!TransactionSynchronizationManager.isActualTransactionActive() || TransactionSynchronizationManager.isCurrentTransactionReadOnly())
            throw new IllegalStateException("Native contract restoration requires a write transaction");
        var before=contracts.lock(original,prepared);
        if (!before.equals(expected) || !Objects.equals(before.root().currentPublishedVersionId(),prepared.versionId())) throw changed();
        var key=new NativeInstallationJournal.Key("CONTRACT_TEMPLATE",prepared.owner(),prepared.templateCode());
        var fact=journal.findInstallation(key,prepared.reference(),prepared.versionId()).orElseThrow(ContractInstallationPublicationService::changed);
        if (!fact.afterStateDigest().equals(contracts.stateDigest(before))) throw changed();
        ContractTemplateInstallationService.Projection target;
        try { target=json.readValue(fact.beforeProjectionJson(),ContractTemplateInstallationService.Projection.class); }
        catch (tools.jackson.core.JacksonException invalid) { throw changed(); }
        ContractTemplateInstallationService.PreviewTarget qualified=null;
        ContractInstallationPreviewProofRepository.Proof restorationProof=null;
        if (target.publishedVersionId()!=null) {
            if (requestId==null) throw new IllegalStateException("CONTRACT_RESTORATION_PREVIEW_REQUIRED");
            var request=requests.find(original.appId(),requestId).orElseThrow(ContractInstallationPublicationService::changed);
            if (request.purpose()!=ContractInstallationPreviewRepository.Purpose.RESTORE_PUBLISHED) throw changed();
            qualified=contracts.requirePreviewTarget(original,prepared,request);
            if (!request.dependenciesDigest().equals(requests.lockDependencies(qualified.definition()))
                    || !request.inputDigest().equals(ContractInstallationPreviewInputs.calculate(original,prepared.versionId(),request.purpose(),request.targetVersionId(),
                    request.publicationActionId(),request.baselineDigest(),request.contentDigest(),request.dependenciesDigest()))) throw changed();
            restorationProof=proofs.successful(original.appId(),request.id(),clock.instant()).orElseThrow(ContractInstallationPublicationService::changed);
            var old=qualified.version();var document=documents.describePublicationById(original,prepared.owner(),old.documentTemplateId(),old.documentRevisionId());
            files.requireAvailable(original,prepared.owner(),prepared.reference(),restorationProof,document);
            if (!validation.validatePrepared(old,document.content()).valid()) throw changed();
            if (!proofs.successful(original.appId(),request.id(),clock.instant()).orElseThrow(ContractInstallationPublicationService::changed).equals(restorationProof)) throw changed();
        } else if (requestId!=null) throw changed();
        var current=versions.findById(original.appId(),prepared.versionId()).orElseThrow(ContractInstallationPublicationService::changed);
        var at=clock.instant();var actor=original.actor().actorId();
        if (!versions.update(current.retire(actor,at),current.rowVersionNo())) throw changed();
        io.saasforge.contract.domain.ContractTemplateVersion restored=null;
        if (qualified!=null) {
            var old=qualified.version();
            var previewHash=ContractTemplatePreviewDigest.calculate(old.appId(),old.templateId(),old.id(),old.documentTemplateId(),old.documentRevisionId(),old.documentMappingId(),old.sampleData(),old.signFieldSchema());
            restored=old.restorePublishedWithPreview(previewHash,restorationProof.pdfChecksum(),restorationProof.pageCount(),restorationProof.validatedAt(),actor,at);
            if (!versions.update(restored,old.rowVersionNo())) throw changed();
        }
        var root=before.root().restoreInstallationState(target.templateName(),target.bizScene(),target.description(),target.status(),target.publishedVersionId(),actor,at);
        if (!roots.update(root,before.root().versionNo())) throw changed();
        var action=restored==null?"WITHDRAW_INSTALLATION":"RESTORE_PUBLISHED";
        var snapshot=new java.util.LinkedHashMap<String,Object>();snapshot.put("installationReference",json.valueToTree(prepared.reference()));
        if (restored!=null) {
            snapshot.put("publicationContent",contentCodec.snapshot(qualified.definition()));
            snapshot.put("previewRequestId",restorationProof.requestId().toString());snapshot.put("previewProofId",restorationProof.id().toString());
        }
        roots.appendChange(new ContractTemplateRepository.ContractTemplateChange(nextId(),original.appId(),root.id(),restored==null?current.id():restored.id(),
                action,actor,JsonValues.immutableJsonMap(snapshot,"contract restoration snapshot"),"Restore previous installation state",at));
        var after=contracts.inspect(original,prepared.owner(),prepared.templateCode());
        journal.append(original,new NativeInstallationJournal.Fact(key,prepared.reference(),prepared.versionId(),NativeInstallationJournal.Action.RESTORE,
                contracts.projectionJson(before),contracts.projectionJson(after),contracts.stateDigest(after)));
        return after;
    }
    private Long nextId() { var id=ids.get();if (id==null || id<=0) throw changed();return id; }
    private static IllegalStateException changed() { return new IllegalStateException("CONTRACT_INSTALLATION_PUBLICATION_CHANGED"); }
}
