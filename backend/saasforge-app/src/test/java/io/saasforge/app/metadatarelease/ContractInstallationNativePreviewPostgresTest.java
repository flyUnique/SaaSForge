package io.saasforge.app.metadatarelease;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.app.document.file.DocumentInstallationFileAdapter;
import io.saasforge.app.metadatarelease.adapter.DocumentMetadataContributor;
import io.saasforge.app.metadatarelease.adapter.DocumentPortableArtifactExporter;
import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.contract.application.ContractInstallationPreviewSubmissionService;
import io.saasforge.contract.application.ContractSigningIdentityApplicationService;
import io.saasforge.contract.application.ContractTemplateInstallationService;
import io.saasforge.contract.application.command.AuthorizeSignerCommand;
import io.saasforge.contract.application.command.CreateSignerProfileCommand;
import io.saasforge.contract.application.command.CreateSigningEntityCommand;
import io.saasforge.contract.domain.ContractSignFieldDefinition;
import io.saasforge.contract.domain.ContractSignerDefinition;
import io.saasforge.contract.domain.ContractSigningCapacity;
import io.saasforge.contract.domain.ContractTemplateDefinition;
import io.saasforge.contract.port.ContractInstallationPreviewProofRepository;
import io.saasforge.contract.port.ContractInstallationPreviewRepository;
import io.saasforge.document.application.DocumentTemplateInstallationService;
import io.saasforge.document.domain.DocumentTemplateDefinition;
import io.saasforge.document.domain.DocumentTemplateIdentity;
import io.saasforge.document.domain.DocumentTemplateMappingDefinition;
import io.saasforge.document.domain.DocumentTemplateMappingStatus;
import io.saasforge.document.domain.DocumentTemplatePortableContent;
import io.saasforge.document.domain.DocumentTemplateStatus;
import io.saasforge.document.domain.DocumentTemplateType;
import io.saasforge.esign.domain.EsignSignAction;
import io.saasforge.esign.domain.EsignSignFieldPositionType;
import io.saasforge.esign.domain.EsignSignMode;
import io.saasforge.esign.domain.EsignSignerType;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import io.saasforge.metadatarelease.core.model.ArtifactKey;
import io.saasforge.metadatarelease.core.model.ArtifactRef;
import io.saasforge.metadatarelease.core.model.InstallInput;
import io.saasforge.metadatarelease.core.model.InstallScope;
import io.saasforge.metadatarelease.core.model.InstallationMaterial;
import io.saasforge.metadatarelease.core.model.MetadataTypeDescriptor;
import io.saasforge.metadatarelease.core.model.PortableArtifact;
import io.saasforge.metadatarelease.core.model.PortableAttachment;
import io.saasforge.metadatarelease.core.model.ReleaseBundle;
import io.saasforge.metadatarelease.port.ReleasePromotionRepository;
import io.saasforge.security.PrincipalType;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.when;

/** Actual target material, native PDF renderer/layout, scoped file, AsyncJob worker and immutable execution proof. */
@org.springframework.boot.autoconfigure.ImportAutoConfiguration({io.saasforge.app.metadatarelease.config.DocumentSourceConfiguration.class,
        io.saasforge.app.metadatarelease.config.DocumentContributorConfiguration.class,
        io.saasforge.app.metadatarelease.config.ContractSourceConfiguration.class,
        io.saasforge.app.metadatarelease.config.ContractContributorConfiguration.class})
class ContractInstallationNativePreviewPostgresTest extends MetadataApplicationPostgresFixture {
    @Autowired DocumentTemplateInstallationService documents;
    @Autowired DocumentMetadataContributor contributor;
    @Autowired ContractTemplateInstallationService contracts;
    @Autowired io.saasforge.app.metadatarelease.adapter.ContractPortableArtifactExporter exporter;
    @Autowired io.saasforge.app.metadatarelease.adapter.ContractMetadataContributor contractContributor;
    @Autowired io.saasforge.metadatarelease.core.EnvironmentBindingRegistry bindingRegistry;
    @Autowired io.saasforge.contract.application.ContractInstallationPublicationService publications;
    @Autowired io.saasforge.contract.port.ContractTemplateVersionRepository ordinaryVersions;
    @Autowired ContractSigningIdentityApplicationService identities;
    @Autowired ContractInstallationPreviewSubmissionService previews;
    @Autowired ContractInstallationPreviewProofRepository proofs;
    @Autowired ContractInstallationPreviewRepository requests;
    @Autowired io.saasforge.asynctask.core.AsyncJobWorker worker;
    @Autowired io.saasforge.asynctask.port.AsyncJobRepository jobs;
    @Autowired io.saasforge.metadatarelease.core.ReleaseAttachmentService attachments;
    @Autowired ReleasePromotionRepository receptions;
    @Autowired io.saasforge.file.application.FileApplicationService files;
    @Autowired io.saasforge.file.port.FileRepository fileRows;

    @ParameterizedTest @org.junit.jupiter.params.provider.MethodSource("cases")
    void realScopedWorkerProducesScopedPdfAndProofWithoutAnExternalSigningProvider(long app,boolean publish,boolean restoreOld) throws Exception {
        byte[] bytes;
        try(var pdf=new PDDocument();var out=new ByteArrayOutputStream()) { pdf.addPage(new PDPage());pdf.getDocumentCatalog().setAcroForm(new org.apache.pdfbox.pdmodel.interactive.form.PDAcroForm(pdf));pdf.save(out);bytes=out.toByteArray(); }
        var objects=new HashMap<String,byte[]>();
        doAnswer(call -> {var value=call.getArgument(0,io.saasforge.file.port.PutObjectRequest.class);
            try(var input=value.inputStream()){objects.put(value.objectKey(),input.readAllBytes());}return null;}).when(storage).putObject(any());
        when(storage.openObjectBounded(anyString(),anyInt())).thenAnswer(call -> new ByteArrayInputStream(objects.get(call.getArgument(0,String.class))));
        var access=access(app);var original=access.securityContext();var owner=new NativeMetadataOwner(MetadataScope.APP,app,null);
        var identity=new DocumentTemplateIdentity("pdf-"+id(),"business-v1");var json=new PortableArtifactJson();
        var descriptor=new PortableAttachment(DocumentInstallationFileAdapter.SOURCE_LOGICAL_KEY,DocumentInstallationFileAdapter.SOURCE_PURPOSE,
                "source.pdf","application/pdf",bytes.length,Sha256Digests.bytes(bytes));
        var key=new ArtifactKey("DOCUMENT_TEMPLATE","APP",access.appCode(),null,identity.resourceCode());
        var definition=new DocumentTemplatePortableContent(identity,"Target PDF",DocumentTemplateType.PDF_ACROFORM,descriptor.contentType(),descriptor.checksumSha256(),
                DocumentTemplateStatus.ACTIVE,Map.of(),List.of(new DocumentTemplateDefinition.Mapping("ACTIVE","Active",DocumentTemplateMappingStatus.ACTIVE,
                        new DocumentTemplateMappingDefinition(List.of()))));
        var payload=json.canonicalJson(definition);var origin="contract-native-pdf-test";
        var capabilities=List.of(DocumentPortableArtifactExporter.renderer(DocumentTemplateType.PDF_ACROFORM));
        var digest=json.artifactDigest(key,origin,"1",1,payload,List.of(),List.of(),capabilities,List.of(descriptor));
        var artifact=new PortableArtifact(new ArtifactRef(key,origin,"1",digest),1,payload,List.of(),List.of(),capabilities,List.of(descriptor));
        var contractCode="CT_"+id();
        var signingField=new ContractSignFieldDefinition("signature","our-side",Map.of(EsignSignerType.PERSON,EsignSignAction.PERSON_SIGNATURE),
                EsignSignFieldPositionType.COORDINATE,1,"100","100","100","30",null,null,null,null,null,ContractSignFieldDefinition.CoordinateOrigin.PDF_BOTTOM_LEFT);
        var contractPortable=new io.saasforge.app.metadatarelease.adapter.ContractPortableContent(contractCode,"Native PDF contract","GENERIC","Target content","v1",
                new io.saasforge.app.metadatarelease.adapter.ContractPortableContent.DocumentReference(artifact.ref(),"ACTIVE"),Map.of("type","object"),
                List.of(new ContractSignerDefinition("our-side",Set.of(EsignSignerType.PERSON),"Operator","OUR_SIDE",1,true)),List.of(signingField),Map.of(),"Native preview",
                new ContractTemplateDefinition.Policy(EsignSignMode.PARALLEL,7,false),
                new io.saasforge.app.metadatarelease.adapter.ContractPortableContent.Options(
                        List.of(new io.saasforge.app.metadatarelease.adapter.ContractPortableContent.Option("signing.entity.0",true)),
                        List.of(new io.saasforge.app.metadatarelease.adapter.ContractPortableContent.Option("signing.signer.0",true)),List.of()));
        var localRequirements=List.of(
                requirement(json,"signing.entity.0","SIGNING_ENTITY",Map.of("schemaVersion",1,"jurisdiction","TEST")),
                requirement(json,"signing.signer.0","SIGNING_SIGNER",Map.of("schemaVersion",1,"capacity","OPERATOR")));
        var contractCapabilities=List.of(io.saasforge.app.metadatarelease.adapter.ContractPortableArtifactExporter.previewCapability(DocumentTemplateType.PDF_ACROFORM.name()));
        var portableKey=new ArtifactKey("CONTRACT_TEMPLATE","APP",access.appCode(),null,contractCode);
        var requirements=io.saasforge.metadatarelease.core.ArtifactBindingKeys.qualifyRequirements(portableKey,origin,"1",localRequirements);
        var replacementRequirements=io.saasforge.metadatarelease.core.ArtifactBindingKeys.qualifyRequirements(portableKey,origin,"2",localRequirements);
        var contractPayload=json.canonicalJson(contractPortable);
        var contractDigest=json.artifactDigest(portableKey,origin,"1",1,contractPayload,List.of(artifact.ref()),requirements,contractCapabilities,List.of());
        var contractInput=new PortableArtifact(new ArtifactRef(portableKey,origin,"1",contractDigest),1,contractPayload,List.of(artifact.ref()),requirements,contractCapabilities,List.of());
        var replacementDigest=json.artifactDigest(portableKey,origin,"2",1,contractPayload,List.of(artifact.ref()),replacementRequirements,contractCapabilities,List.of());
        var replacementInput=new PortableArtifact(new ArtifactRef(portableKey,origin,"2",replacementDigest),1,contractPayload,List.of(artifact.ref()),replacementRequirements,contractCapabilities,List.of());
        var roots=restoreOld?List.of(contractInput.ref(),replacementInput.ref()):List.of(contractInput.ref());var bundleKey="native-pdf-"+id();var packageArtifacts=restoreOld?List.of(artifact,contractInput,replacementInput):List.of(artifact,contractInput);
        var bundle=new ReleaseBundle(2,bundleKey,roots,packageArtifacts,json.digestValue(Map.of("schemaVersion",2,"originBundleKey",bundleKey,"roots",roots,"artifacts",packageArtifacts)));
        var receipt=transactions.execute(status -> receptions.receive(access,receptions.resolveOrigin(access,origin),bundle,bundleKey,"native PDF"));
        attachments.receive(access,receipt.installationId(),digest,descriptor.logicalKey(),new ByteArrayInputStream(bytes));
        var target=attachments.materialize(access,receipt.installationId(),digest,descriptor.logicalKey(),owner);
        jdbc.update("update metadata_release_installation set state='INSTALLING',plan_revision=1,version_no=version_no+1 where app_id=? and id=?",app,receipt.installationId());
        var material=InstallationMaterial.create(id(),app,original.tenantId(),receipt.installationId(),1,artifact,owner,Map.of(),Map.of(),Map.of(descriptor.logicalKey(),target),access.actor(),access.actor(),Instant.now());
        transactions.executeWithoutResult(status -> installationMaterials.create(material,MetadataTypeDescriptor.PreparationMode.NATIVE_CANDIDATE));
        var preparation=contributor.prepare(new InstallScope(access,receipt.installationId(),1),new InstallInput(material,Optional.empty()));
        assertThat(preparation.validation().valid()).as(preparation.validation().toString()).isTrue();
        transactions.executeWithoutResult(status -> installationMaterials.recordPreparation(preparation,access.actor(),Instant.now()));
        var preparedDoc=documents.describePreparation(original,owner,material.nativeReference(),identity);
        var docContent=documents.preparedContent(original,preparedDoc);var mapping=docContent.mappings().getFirst();
        var entity=identities.createEntity(original,new CreateSigningEntityCommand("ENTITY_"+id(),"Test signing entity","Test registration","TEST","Test address"));
        var signer=identities.createSigner(original,new CreateSignerProfileCommand("SIGNER_"+id(),"Test signer","+8613800000000","signer@example.test"));
        var authorization=identities.authorize(original,new AuthorizeSignerCommand(entity.id(),signer.id(),ContractSigningCapacity.OPERATOR,null,null));
        var bindingScope=new io.saasforge.metadatarelease.core.model.BindingScope(access,owner,"metadata-release:binding:read");
        var bindings=Map.of(
                requirements.getFirst().logicalKey(),binding(json,bindingScope,requirements.getFirst(),new io.saasforge.metadatarelease.core.model.BindingValue.SigningReference(io.saasforge.metadatarelease.core.model.BindingValue.Kind.SIGNING_ENTITY,entity.id())),
                requirements.get(1).logicalKey(),binding(json,bindingScope,requirements.get(1),new io.saasforge.metadatarelease.core.model.BindingValue.SigningReference(io.saasforge.metadatarelease.core.model.BindingValue.Kind.SIGNING_SIGNER,authorization.id())));
        var contract=contractPortable.toDefinition(app,preparedDoc.templateId(),preparedDoc.revisionId(),mapping.id(),
                io.saasforge.metadatarelease.core.ArtifactBindingKeys.values(contractInput,bindings,Set.of("signing.entity.0","signing.signer.0")));
        var contractMaterial=InstallationMaterial.create(id(),app,original.tenantId(),receipt.installationId(),1,contractInput,owner,
                Map.of(artifact.ref(),preparation.reference()),bindings,Map.of(),access.actor(),access.actor(),Instant.now());
        transactions.executeWithoutResult(status->installationMaterials.create(contractMaterial,MetadataTypeDescriptor.PreparationMode.NATIVE_CANDIDATE));
        var installScope=new InstallScope(access,receipt.installationId(),1);
        var installedDocument=new io.saasforge.metadatarelease.core.model.InstalledArtifact(preparation.reference());
        var unsupportedCaps=List.of(io.saasforge.app.metadatarelease.adapter.ContractPortableArtifactExporter.previewCapability(DocumentTemplateType.DOCX_TEXT.name()));
        var changedCapsDigest=json.artifactDigest(portableKey,origin,"1",1,contractPayload,List.of(artifact.ref()),requirements,unsupportedCaps,List.of());
        var changedCaps=new PortableArtifact(new ArtifactRef(portableKey,origin,"1",changedCapsDigest),1,contractPayload,List.of(artifact.ref()),requirements,unsupportedCaps,List.of());
        assertThat(contractContributor.validate(installScope,new io.saasforge.metadatarelease.core.model.MetadataValidationInput(
                changedCaps,Map.of(artifact.ref(),installedDocument),bindings)).valid()).isFalse();
        var changedRequirements=List.of(requirement(json,requirements.getFirst().logicalKey(),"SIGNING_ENTITY",Map.of("schemaVersion",1,"jurisdiction","DIFFERENT")),requirements.get(1));
        var wrongJurisdictionDigest=json.artifactDigest(portableKey,origin,"1",1,contractPayload,List.of(artifact.ref()),changedRequirements,contractCapabilities,List.of());
        var wrongJurisdiction=new PortableArtifact(new ArtifactRef(portableKey,origin,"1",wrongJurisdictionDigest),1,contractPayload,List.of(artifact.ref()),changedRequirements,contractCapabilities,List.of());
        assertThat(contractContributor.validate(installScope,new io.saasforge.metadatarelease.core.model.MetadataValidationInput(
                wrongJurisdiction,Map.of(artifact.ref(),installedDocument),bindings)).valid()).isFalse();
        var genericPrepared=contractContributor.prepare(installScope,new InstallInput(contractMaterial,Optional.empty()));
        assertThat(genericPrepared.validation().valid()).as(genericPrepared.validation().toString()).isTrue();
        assertThat(genericPrepared.state(Instant.now())).isEqualTo(io.saasforge.metadatarelease.core.model.PreparationState.PREVIEW_REQUIRED);
        transactions.executeWithoutResult(status->installationMaterials.recordPreparation(genericPrepared,access.actor(),Instant.now()));
        var prepared=contracts.describePreparation(original,owner,contractMaterial.nativeReference(),contract.templateCode());
        var submission=previews.submit(original,prepared, access(original.appId()).requireExecutionFence());
        assertThat(proofs.successful(app,submission.requestId(),Instant.now())).isEmpty();
        assertThat(worker.runById(submission.jobId())).isTrue();
        var actual=jobs.findById(original.tenantId(),app,submission.jobId()).orElseThrow();
        assertThat(actual.status()).as(actual.lastError()).isEqualTo(io.saasforge.asynctask.core.AsyncJobStatus.SUCCEEDED);
        assertThat(actual.attempts()).isEqualTo(1);assertThat(actual.requestedBy().actorType()).isEqualTo(PrincipalType.SYS_USER);
        var proof=proofs.successful(app,submission.requestId(),Instant.now()).orElseThrow();
        var ready=contractContributor.prepare(installScope,new InstallInput(contractMaterial,Optional.of(genericPrepared)));
        assertThat(ready.state(Instant.now())).isEqualTo(io.saasforge.metadatarelease.core.model.PreparationState.READY);
        assertThat(ready.evidence()).filteredOn(value->value.kind()==io.saasforge.metadatarelease.core.model.GateEvidence.Kind.PREVIEW)
                .extracting(io.saasforge.metadatarelease.core.model.GateEvidence::id).contains(proof.id());
        transactions.executeWithoutResult(status->installationMaterials.recordPreparation(ready,access.actor(),Instant.now()));

        assertThat(proof.jobId()).isEqualTo(actual.jobId());assertThat(proof.attempt()).isEqualTo(actual.attempts());assertThat(proof.pageCount()).isEqualTo(1);
        assertThat(proofs.successful(app==1?2L:1L,submission.requestId(),Instant.now())).isEmpty();
        assertThat(proofs.successful(app,submission.requestId(),submission.expiresAt())).isEmpty();
        var asset=fileRows.findAssetByCode(original.tenantId(),proof.fileCode()).orElseThrow();
        assertThat(asset.createdById()).isNull();assertThat(asset.createdByType()).isEqualTo(io.saasforge.file.domain.FileActorType.SYSTEM);
        var binding=fileRows.findActiveBindingsByFileId(original.tenantId(),app,asset.fileId()).getFirst();
        assertThat(binding.boundById()).isNull();assertThat(binding.boundExecutionReference()).isEqualTo("async_job:"+actual.jobId());
        var expected=new io.saasforge.file.application.ExpectedFileBinding(ContractInstallationPreviewSubmissionService.BIZ_TYPE,submission.requestId().toString(),"CONTRACT_INSTALLATION_PREVIEW_PDF");
        var command=new io.saasforge.file.application.ReadOwnedFileContentCommand(original,original.tenantId(),proof.fileCode(),io.saasforge.file.application.FileAccessAction.PREVIEW,expected,Set.of("application/pdf"));
        try(var input=files.openOwnedContentForAccessBounded(command,16*1024*1024);var actualPdf=org.apache.pdfbox.Loader.loadPDF(input.readAllBytes())) {
            assertThat(actualPdf.getNumberOfPages()).isEqualTo(1);
        }
        try(var input=files.openOwnedContentForAccessBounded(new io.saasforge.file.application.ReadOwnedFileContentCommand(original.withSessionId(78L),original.tenantId(),proof.fileCode(),
                io.saasforge.file.application.FileAccessAction.PREVIEW,expected,Set.of("application/pdf")),16*1024*1024);
                var actualPdf=org.apache.pdfbox.Loader.loadPDF(input.readAllBytes())) {
            assertThat(actualPdf.getNumberOfPages()).isEqualTo(1);
        }
        assertThatThrownBy(()->files.openOwnedContentForAccessBounded(new io.saasforge.file.application.ReadOwnedFileContentCommand(context(app==1?2:1),original.tenantId(),proof.fileCode(),
                io.saasforge.file.application.FileAccessAction.PREVIEW,expected,Set.of("application/pdf")),16*1024*1024))
                .isInstanceOf(io.saasforge.file.application.FileAccessDeniedException.class);
        assertThat(documents.inspect(original,owner,identity).publishedRevisionId()).isNull();
        assertThat(contracts.inspect(original,owner,contract.templateCode()).root().currentPublishedVersionId()).isNull();
        if (publish) {
            var before=contracts.inspect(original,owner,contract.templateCode());
            assertThatThrownBy(()->transactions.execute(status -> publications.finalizeInstallationPublication(original,prepared,before,submission.requestId())))
                    .isInstanceOf(RuntimeException.class);
            assertThat(ordinaryVersions.findById(app,prepared.versionId())).isEmpty();
            org.mockito.Mockito.clearInvocations(storage);
            var docPlan=contributor.preview(access,receipt.installationId(),preparation,Map.of());
            var contractPlan=contractContributor.preview(access,receipt.installationId(),ready,Map.of(artifact.ref(),docPlan));
            assertThat(contractPlan.findings()).isEmpty();
            var documentApplied=transactions.execute(status->contributor.apply(access,receipt.installationId(),docPlan,contributor.lockHead(access,docPlan),Map.of()));
            var applied=transactions.execute(status->contractContributor.apply(access,receipt.installationId(),contractPlan,
                    contractContributor.lockHead(access,contractPlan),Map.of(artifact.ref(),documentApplied.nativeVersion())));
            var finalApplied=new io.saasforge.metadatarelease.core.application.MetadataApplicationModels.ApplicationView(
                    io.saasforge.metadatarelease.core.application.MetadataApplicationModels.Operation.APPLY,Map.of(contractInput.ref(),contractPlan),Map.of(),
                    Map.of(contractInput.ref(),applied.nativeVersion()),Map.of(contractPlan.key(),applied.after()));
            assertThat(contractContributor.validateFinalState(access,finalApplied).valid()).isTrue();
            assertThat(applied.before()).isEqualTo(contractPlan.expectedHead());
            assertThat(applied.nativeVersion().versionId()).isEqualTo(prepared.versionId());
            var after=contracts.inspect(original,owner,contract.templateCode());
            assertThat(after.root().currentPublishedVersionId()).isEqualTo(prepared.versionId());
            var published=ordinaryVersions.findById(app,prepared.versionId()).orElseThrow();
            assertThat(published.status()).isEqualTo(io.saasforge.contract.domain.ContractTemplateVersionStatus.PUBLISHED);
            assertThat(published.validationStatus()).isEqualTo("VALID");assertThat(published.previewPdfChecksum()).isEqualTo(proof.pdfChecksum());
            assertThat(published.publishedBy()).isEqualTo(original.actor().actorId());
            var source=contracts.describePublication(original,owner,contract.templateCode(),published.id());
            assertThat(source.content()).isEqualTo(contract);assertThat(source.actionId()).isPositive();
            assertThat(applied.nativeVersion().revision()).isEqualTo(new io.saasforge.metadata.installation.NativeMetadataRevision.Counter(published.rowVersionNo()));
            assertThat(contracts.describePublicationVersion(original,owner,contract.templateCode(),published.versionNo())).isEqualTo(source);
            var contractKey=new io.saasforge.metadatarelease.core.model.ArtifactKey("CONTRACT_TEMPLATE","APP",access.appCode(),null,contract.templateCode());
            var contractArtifact=exporter.export(access,new io.saasforge.metadatarelease.core.model.ExportRequest(contractKey,published.id(),origin));
            assertThat(exporter.exportDependency(access,contractArtifact.ref())).isEqualTo(contractArtifact);
            assertThat(contractArtifact.dependencies()).hasSize(1);
            var portable=io.saasforge.common.json.JsonContractSupport.strictMapper()
                    .rebuild().enable(tools.jackson.databind.DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS).build()
                    .readValue(contractArtifact.payloadJson(),io.saasforge.app.metadatarelease.adapter.ContractPortableContent.class);
            assertThat(portable.toDefinition(app,preparedDoc.templateId(),preparedDoc.revisionId(),mapping.id(),Map.of(
                    "signing.entity.0",new io.saasforge.metadatarelease.core.model.BindingValue.SigningReference(io.saasforge.metadatarelease.core.model.BindingValue.Kind.SIGNING_ENTITY,entity.id()),
                    "signing.signer.0",new io.saasforge.metadatarelease.core.model.BindingValue.SigningReference(io.saasforge.metadatarelease.core.model.BindingValue.Kind.SIGNING_SIGNER,authorization.id()))))
                    .isEqualTo(contract);
            assertThatThrownBy(()->portable.toDefinition(app,preparedDoc.templateId(),preparedDoc.revisionId(),mapping.id(),Map.of()))
                    .isInstanceOf(IllegalArgumentException.class);

            assertThat(contractArtifact.environmentRequirements()).extracting(io.saasforge.metadatarelease.core.model.EnvironmentRequirement::kind)
                    .containsExactlyInAnyOrder("SIGNING_ENTITY","SIGNING_SIGNER");
            assertThat(contractArtifact.payloadJson()).contains("Native PDF contract","signerSchema","signFieldSchema","signing.entity.0","signing.signer.0")
                    .doesNotContain("previewInputHash","publishedBy","documentTemplateId","signingAuthorizationId");
            assertThatThrownBy(()->exporter.export(access,new io.saasforge.metadatarelease.core.model.ExportRequest(contractKey,(long)published.versionNo(),origin)))
                    .isInstanceOf(RuntimeException.class);

            assertThatThrownBy(()->transactions.execute(status -> publications.finalizeInstallationPublication(original,prepared,before,submission.requestId())))
                    .isInstanceOf(RuntimeException.class);
            org.mockito.Mockito.verifyNoInteractions(storage);
            if (restoreOld) {
                var replacementBindings=Map.of(
                        replacementRequirements.getFirst().logicalKey(),binding(json,bindingScope,replacementRequirements.getFirst(),bindings.get(requirements.getFirst().logicalKey()).value()),
                        replacementRequirements.get(1).logicalKey(),binding(json,bindingScope,replacementRequirements.get(1),bindings.get(requirements.get(1).logicalKey()).value()));
                assertThat(replacementBindings.keySet()).doesNotContainAnyElementsOf(bindings.keySet());
                var replacementMaterial=InstallationMaterial.create(id(),app,original.tenantId(),receipt.installationId(),1,replacementInput,owner,
                        Map.of(artifact.ref(),preparation.reference()),replacementBindings,Map.of(),access.actor(),access.actor(),Instant.now());
                transactions.executeWithoutResult(status->installationMaterials.create(replacementMaterial,MetadataTypeDescriptor.PreparationMode.NATIVE_CANDIDATE));
                var replacementChecked=contractContributor.prepare(installScope,new InstallInput(replacementMaterial,Optional.empty()));
                assertThat(replacementChecked.state(Instant.now())).isEqualTo(io.saasforge.metadatarelease.core.model.PreparationState.PREVIEW_REQUIRED);
                var replacement=contracts.describePreparation(original,owner,replacementMaterial.nativeReference(),contract.templateCode());
                var replacementPreview=previews.submit(original,replacement, access(original.appId()).requireExecutionFence());
                assertThat(worker.runById(replacementPreview.jobId())).isTrue();
                var replacementReady=contractContributor.prepare(installScope,new InstallInput(replacementMaterial,Optional.of(replacementChecked)));
                assertThat(replacementReady.state(Instant.now())).isEqualTo(io.saasforge.metadatarelease.core.model.PreparationState.READY);
                transactions.executeWithoutResult(status->installationMaterials.recordPreparation(replacementReady,access.actor(),Instant.now()));
                var replacementPlan=contractContributor.preview(access,receipt.installationId(),replacementReady,Map.of());
                assertThat(replacementPlan.findings()).isEmpty();
                var replacementApplied=transactions.execute(status->contractContributor.apply(access,receipt.installationId(),replacementPlan,
                        contractContributor.lockHead(access,replacementPlan),Map.of(artifact.ref(),documentApplied.nativeVersion())));
                var pendingRestore=contractContributor.previewRevert(access,replacementApplied,replacementApplied.after(),Map.of(), java.util.Map.of());
                assertThat(pendingRestore.restoredDependencies()).hasSize(1);
                assertThat(pendingRestore.restoredDependencies().getFirst().versionId()).isEqualTo(preparedDoc.revisionId());
                assertThat(pendingRestore.restoredDependencies().getFirst().requiresCurrent()).isFalse();
                assertThat(pendingRestore.findings()).extracting(io.saasforge.metadatarelease.core.model.ValidationIssue::code)
                        .containsExactly("CONTRACT_RESTORATION_PREVIEW_REQUIRED");
                assertThat(ordinaryVersions.findById(app,published.id()).orElseThrow().status())
                        .isEqualTo(io.saasforge.contract.domain.ContractTemplateVersionStatus.RETIRED);
                assertThatThrownBy(()->transactions.execute(status -> publications.restoreInstallation(original,replacement,contracts.inspect(original,owner,contract.templateCode()),null)))
                        .isInstanceOf(RuntimeException.class);
                var restoration=previews.submitRestoration(original,replacement, access(original.appId()).requireExecutionFence());
                assertThat(restoration.requestId()).isNotEqualTo(replacementPreview.requestId());
                assertThat(worker.runById(restoration.jobId())).isTrue();
                var restorationJob=jobs.findById(original.tenantId(),app,restoration.jobId()).orElseThrow();
                assertThat(restorationJob.status()).as(restorationJob.lastError()).isEqualTo(io.saasforge.asynctask.core.AsyncJobStatus.SUCCEEDED);
                var restoredProof=proofs.successful(app,restoration.requestId(),Instant.now()).orElseThrow();
                org.mockito.Mockito.clearInvocations(storage);
                var qualifiedRestore=contractContributor.previewRevert(access,replacementApplied,replacementApplied.after(),Map.of(), java.util.Map.of());
                assertThat(qualifiedRestore.findings()).isEmpty();
                var oldRestored=transactions.execute(status->contractContributor.revert(access,receipt.installationId(),qualifiedRestore,
                        contractContributor.lockRevertHead(access,qualifiedRestore),Map.of()));
                var finalHistorical=new io.saasforge.metadatarelease.core.application.MetadataApplicationModels.ApplicationView(
                        io.saasforge.metadatarelease.core.application.MetadataApplicationModels.Operation.REVERT,Map.of(),Map.of(replacementInput.ref(),qualifiedRestore),
                        Map.of(replacementInput.ref(),oldRestored.nativeVersion()),Map.of(replacementPlan.key(),oldRestored.after()));
                assertThat(contractContributor.validateFinalState(access,finalHistorical).valid()).isTrue();
                assertThat(contracts.inspect(original,owner,contract.templateCode()).root().currentPublishedVersionId()).isEqualTo(published.id());
                var historical=ordinaryVersions.findById(app,published.id()).orElseThrow();
                assertThat(historical.status()).isEqualTo(io.saasforge.contract.domain.ContractTemplateVersionStatus.PUBLISHED);
                assertThat(historical.previewPdfChecksum()).isEqualTo(restoredProof.pdfChecksum());
                assertThat(historical.previewedAt()).isEqualTo(restoredProof.validatedAt());
                assertThat(ordinaryVersions.findById(app,replacement.versionId()).orElseThrow().status())
                        .isEqualTo(io.saasforge.contract.domain.ContractTemplateVersionStatus.RETIRED);
                assertThat(contracts.describePublication(original,owner,contract.templateCode(),published.id()).actionId()).isEqualTo(source.actionId());
                org.mockito.Mockito.verifyNoInteractions(storage);
                return;
            }
            var revertPlan=contractContributor.previewRevert(access,applied,applied.after(),Map.of(), java.util.Map.of());
            assertThat(revertPlan.findings()).isEmpty();
            var restorationView=new io.saasforge.metadatarelease.core.application.MetadataApplicationModels.ApplicationView(
                    io.saasforge.metadatarelease.core.application.MetadataApplicationModels.Operation.REVERT,Map.of(),Map.of(contractInput.ref(),revertPlan),
                    Map.of(contractInput.ref(),applied.nativeVersion()),Map.of(contractPlan.key(),applied.after()));
            assertThat(contractContributor.validateFinalState(access,restorationView).valid()).isFalse();
            var reverted=transactions.execute(status->contractContributor.revert(access,receipt.installationId(),revertPlan,
                    contractContributor.lockRevertHead(access,revertPlan),Map.of()));
            assertThat(reverted.nativeVersion().versionId()).isEqualTo(prepared.versionId());
            var finalRestored=new io.saasforge.metadatarelease.core.application.MetadataApplicationModels.ApplicationView(
                    io.saasforge.metadatarelease.core.application.MetadataApplicationModels.Operation.REVERT,Map.of(),Map.of(contractInput.ref(),revertPlan),
                    Map.of(contractInput.ref(),reverted.nativeVersion()),Map.of(contractPlan.key(),reverted.after()));
            assertThat(contractContributor.validateFinalState(access,finalRestored).valid()).isTrue();
            var restored=contracts.inspect(original,owner,contract.templateCode());
            assertThat(restored.root().currentPublishedVersionId()).isNull();
            assertThat(restored.root().status()).isEqualTo(before.root().status());
            assertThat(restored.root().templateName()).isEqualTo(before.root().templateName());
            assertThat(ordinaryVersions.findById(app,prepared.versionId()).orElseThrow().status())
                    .isEqualTo(io.saasforge.contract.domain.ContractTemplateVersionStatus.RETIRED);
            assertThat(contracts.describePublication(original,owner,contract.templateCode(),published.id()).actionId())
                    .isEqualTo(source.actionId());
            assertThatThrownBy(()->transactions.execute(status -> publications.restoreInstallation(original,prepared,restored,null)))
                    .isInstanceOf(RuntimeException.class);
            org.mockito.Mockito.verifyNoInteractions(storage);
            return;
        }
        jdbc.update("update async_job set attempts=2 where job_id=?",actual.jobId());
        assertThat(proofs.successful(app,submission.requestId(),Instant.now())).isEmpty();
        jdbc.update("update async_job set attempts=1,result_payload='{}'::jsonb where job_id=?",actual.jobId());
        assertThat(proofs.successful(app,submission.requestId(),Instant.now())).isEmpty();
        jdbc.update("update async_job set result_payload=?::jsonb where job_id=?",json.canonicalJson(actual.resultPayload()),actual.jobId());
        assertThat(proofs.successful(app,submission.requestId(),Instant.now())).contains(proof);
        assertThatThrownBy(()->jdbc.update("update contract_installation_preview_proof set page_count=2 where app_id=? and id=?",app,proof.id()))
                .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
        assertThatThrownBy(()->jdbc.update("delete from contract_installation_preview_proof where app_id=? and id=?",app,proof.id()))
                .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
        identities.disableEntity(original,entity.id(),entity.versionNo());
        try(var input=files.openOwnedContentForAccessBounded(command,16*1024*1024);var actualPdf=org.apache.pdfbox.Loader.loadPDF(input.readAllBytes())) {
            assertThat(actualPdf.getNumberOfPages()).isEqualTo(1);
        }
        var invalid=previews.submit(original,prepared, access(original.appId()).requireExecutionFence());assertThat(invalid.inputDigest()).isNotEqualTo(submission.inputDigest());
        var storedObjects=objects.size();assertThat(worker.runById(invalid.jobId())).isTrue();
        var failed=jobs.findById(original.tenantId(),app,invalid.jobId()).orElseThrow();
        assertThat(failed.status()).isEqualTo(io.saasforge.asynctask.core.AsyncJobStatus.FAILED);
        assertThat(failed.lastError()).isEqualTo("CONTRACT_INSTALLATION_TARGET_INVALID");
        assertThat(proofs.successful(app,invalid.requestId(),Instant.now())).isEmpty();
        assertThat(objects).hasSize(storedObjects);

    }
    static java.util.stream.Stream<org.junit.jupiter.params.provider.Arguments> cases() {
        return java.util.stream.Stream.of(
                org.junit.jupiter.params.provider.Arguments.of(1L,false,false),org.junit.jupiter.params.provider.Arguments.of(2L,false,false),
                org.junit.jupiter.params.provider.Arguments.of(1L,true,false),org.junit.jupiter.params.provider.Arguments.of(2L,true,false),
                org.junit.jupiter.params.provider.Arguments.of(1L,true,true),org.junit.jupiter.params.provider.Arguments.of(2L,true,true));
    }
    private static Long id() { return com.baomidou.mybatisplus.core.toolkit.IdWorker.getId(); }
    private static io.saasforge.metadatarelease.core.model.EnvironmentRequirement requirement(PortableArtifactJson json,String key,String kind,Map<String,Object> values) {
        var encoded=json.canonicalJson(values);return new io.saasforge.metadatarelease.core.model.EnvironmentRequirement(key,kind,encoded,json.digest(encoded));
    }
    private io.saasforge.metadatarelease.core.model.BindingSnapshot binding(PortableArtifactJson json,io.saasforge.metadatarelease.core.model.BindingScope scope,
            io.saasforge.metadatarelease.core.model.EnvironmentRequirement requirement,io.saasforge.metadatarelease.core.model.BindingValue value) {
        var resolved=bindingRegistry.resolve(scope,requirement,value);
        return new io.saasforge.metadatarelease.core.model.BindingSnapshot(id(),1,requirement.logicalKey(),resolved,json.digestValue(List.of(requirement,resolved)));
    }
}
