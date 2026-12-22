package io.saasforge.app.metadatarelease;

import io.saasforge.app.document.file.DocumentInstallationFileAdapter;
import io.saasforge.document.application.DocumentTemplateInstallationService;
import io.saasforge.document.port.DocumentInstallationPublicationFiles;
import io.saasforge.document.port.DocumentInstallationValidator;
import io.saasforge.document.port.DocumentTemplateInstallationRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import static org.assertj.core.api.Assertions.assertThat;

/** Actual migrated application, materials, file bindings and DOCX renderer; isolated object storage. */
@org.springframework.boot.autoconfigure.ImportAutoConfiguration({
        io.saasforge.app.metadatarelease.config.DocumentSourceConfiguration.class,
        io.saasforge.app.metadatarelease.config.DocumentContributorConfiguration.class})
class DocumentInstallationApplicationContextPostgresTest extends MetadataApplicationPostgresFixture {
    private static final io.saasforge.metadata.installation.NativeExecutionFence TEST_EXECUTION_FENCE = org.mockito.Mockito.mock(io.saasforge.metadata.installation.NativeExecutionFence.class, org.mockito.Mockito.CALLS_REAL_METHODS);
    @Autowired io.saasforge.contract.application.ContractTemplateInstallationService contracts;
    @Autowired io.saasforge.contract.port.ContractTemplateInstallationRepository contractCandidates;
    @Autowired io.saasforge.contract.port.ContractTemplateVersionRepository contractVersions;
    @Autowired io.saasforge.contract.application.ContractTemplateApplicationService contractAuthors;
    @Autowired io.saasforge.contract.application.ContractInstallationPreviewSubmissionService contractPreviews;
    @Autowired org.springframework.beans.factory.ObjectProvider<io.saasforge.contract.application.ContractInstallationPreviewExecutor> contractPreviewExecutor;
    @Autowired org.springframework.beans.factory.ObjectProvider<io.saasforge.contract.port.ContractInstallationPreviewFiles> contractPreviewFiles;
    @Autowired org.springframework.context.ConfigurableApplicationContext actualContext;
    @Autowired io.saasforge.asynctask.port.AsyncJobRepository nativeJobs;
    @Autowired io.saasforge.contract.port.ContractInstallationPreviewRepository previewRequests;
    @Autowired io.saasforge.contract.port.ContractInstallationPreviewProofRepository previewProofs;
    @Autowired DocumentInstallationFileAdapter adapter;
    @Autowired DocumentInstallationValidator validator;
    @Autowired DocumentInstallationPublicationFiles publicationFiles;
    @Autowired DocumentTemplateInstallationService service;
    @Autowired DocumentTemplateInstallationRepository repository;
    @Autowired io.saasforge.file.application.FileApplicationService files;
    @Autowired io.saasforge.file.port.FileRepository fileRepository;
    @Autowired io.saasforge.metadatarelease.core.ReleaseAttachmentService attachments;
    @Autowired io.saasforge.metadatarelease.port.ReleasePromotionRepository receptions;
    @Autowired io.saasforge.metadatarelease.port.ReleaseAttachmentRepository transfers;
    @Autowired io.saasforge.app.metadatarelease.adapter.DocumentPortableArtifactExporter exporter;
    @Autowired io.saasforge.app.metadatarelease.adapter.DocumentMetadataContributor contributor;
    @Autowired io.saasforge.document.application.DocumentInstallationRenderApplicationService plannedRenderer;
    @Autowired io.saasforge.document.application.DocumentPublishedContentReader publishedReader;

    @org.junit.jupiter.params.ParameterizedTest @org.junit.jupiter.params.provider.ValueSource(longs={1,2})
    void actualMaterialNativeFileAndRendererPublishAndRestoreWithTheOriginalCaller(long app) throws Exception {
        byte[] bytes;
        try(var document=new org.apache.poi.xwpf.usermodel.XWPFDocument();var output=new java.io.ByteArrayOutputStream()) {
            document.createParagraph().createRun().setText("SaaSForge ${name}");document.write(output);bytes=output.toByteArray();
        }
        var objects=new java.util.HashMap<String,byte[]>();
        org.mockito.Mockito.doAnswer(call -> {
            var request=call.getArgument(0,io.saasforge.file.port.PutObjectRequest.class);
            try(var input=request.inputStream()){objects.put(request.objectKey(),input.readAllBytes());}return null;
        }).when(storage).putObject(org.mockito.ArgumentMatchers.any());
        org.mockito.Mockito.when(storage.openObjectBounded(org.mockito.ArgumentMatchers.anyString(),org.mockito.ArgumentMatchers.anyInt()))
                .thenAnswer(call -> new java.io.ByteArrayInputStream(objects.get(call.getArgument(0,String.class))));
        var access=access(app);var original=access.securityContext();var owner=new io.saasforge.metadata.installation.NativeMetadataOwner(io.saasforge.metadata.MetadataScope.APP,app,null);
        var identity=new io.saasforge.document.domain.DocumentTemplateIdentity("document-"+com.baomidou.mybatisplus.core.toolkit.IdWorker.getId(),"business-v1");
        var json=new io.saasforge.metadatarelease.core.json.PortableArtifactJson();
        var descriptor=new io.saasforge.metadatarelease.core.model.PortableAttachment(DocumentInstallationFileAdapter.SOURCE_LOGICAL_KEY,DocumentInstallationFileAdapter.SOURCE_PURPOSE,
                "source.docx","application/vnd.openxmlformats-officedocument.wordprocessingml.document",bytes.length,io.saasforge.common.crypto.Sha256Digests.bytes(bytes));
        var key=new io.saasforge.metadatarelease.core.model.ArtifactKey("DOCUMENT_TEMPLATE","APP",access.appCode(),null,identity.resourceCode());
        var portable=new io.saasforge.document.domain.DocumentTemplatePortableContent(identity,"Target document",
                io.saasforge.document.domain.DocumentTemplateType.DOCX_TEXT,descriptor.contentType(),descriptor.checksumSha256(),
                io.saasforge.document.domain.DocumentTemplateStatus.ACTIVE,java.util.Map.of(),
                java.util.Arrays.stream(io.saasforge.document.domain.DocumentTemplateMappingStatus.values()).map(status ->
                        new io.saasforge.document.domain.DocumentTemplateDefinition.Mapping(status.name(),status.name(),status,
                                new io.saasforge.document.domain.DocumentTemplateMappingDefinition(java.util.List.of()))).toList());
        String payload=json.canonicalJson(portable);String origin="document-native-file-test";
        var capabilities=java.util.List.of(io.saasforge.app.metadatarelease.adapter.DocumentPortableArtifactExporter.renderer(portable.templateType()));
        var digest=json.artifactDigest(key,origin,"1",1,payload,java.util.List.of(),java.util.List.of(),capabilities,java.util.List.of(descriptor));
        var artifact=new io.saasforge.metadatarelease.core.model.PortableArtifact(new io.saasforge.metadatarelease.core.model.ArtifactRef(key,origin,"1",digest),1,payload,
                java.util.List.of(),java.util.List.of(),capabilities,java.util.List.of(descriptor));
        var roots=java.util.List.of(artifact.ref());String bundleKey="doc-file-bundle-"+com.baomidou.mybatisplus.core.toolkit.IdWorker.getId();
        var bundle=new io.saasforge.metadatarelease.core.model.ReleaseBundle(2,bundleKey,roots,java.util.List.of(artifact),
                json.digestValue(java.util.Map.of("schemaVersion",2,"originBundleKey",bundleKey,"roots",roots,"artifacts",java.util.List.of(artifact))));
        // Actual reception/material/file integration fixture; runtime registry admission and both coordinators are separate tests.
        var receipt=transactions.execute(status -> receptions.receive(access,receptions.resolveOrigin(access,origin),bundle,bundleKey,"document native files"));
        attachments.receive(access,receipt.installationId(),digest,descriptor.logicalKey(),new java.io.ByteArrayInputStream(bytes));
        var target=attachments.materialize(access,receipt.installationId(),digest,descriptor.logicalKey(),owner);
        var transfer=transfers.find(new io.saasforge.metadatarelease.core.model.AttachmentTransfer.Key(app,receipt.installationId(),digest,
                descriptor.logicalKey(),io.saasforge.metadatarelease.core.model.AttachmentTransfer.Purpose.MATERIALIZED,owner),false).orElseThrow();
        var materialRead=new io.saasforge.file.application.ReadOwnedFileContentCommand(original,target.tenantId(),target.fileCode(),
                io.saasforge.file.application.FileAccessAction.DOWNLOAD,new io.saasforge.file.application.ExpectedFileBinding(
                io.saasforge.app.metadatarelease.adapter.file.ReleaseAttachmentFileMutationGuard.BIZ_TYPE,transfer.id().toString(),
                io.saasforge.app.metadatarelease.adapter.file.ReleaseAttachmentFileMutationGuard.ROLE),java.util.Set.of(descriptor.contentType()));
        try(var input=files.openOwnedContentForAccessBounded(materialRead,16*1024*1024)){assertThat(input.readAllBytes()).containsExactly(bytes);}
        jdbc.update("update metadata_release_installation set state='INSTALLING',plan_revision=1,version_no=version_no+1 where app_id=? and id=?",app,receipt.installationId());
        var material=io.saasforge.metadatarelease.core.model.InstallationMaterial.create(com.baomidou.mybatisplus.core.toolkit.IdWorker.getId(),app,original.tenantId(),receipt.installationId(),1,
                artifact,owner,java.util.Map.of(),java.util.Map.of(),java.util.Map.of(descriptor.logicalKey(),target),access.actor(),access.actor(),java.time.Instant.now());
        transactions.executeWithoutResult(status -> installationMaterials.create(material,io.saasforge.metadatarelease.core.model.MetadataTypeDescriptor.PreparationMode.NATIVE_CANDIDATE));
        try(var input=files.openOwnedContentForAccessBounded(materialRead,16*1024*1024)){assertThat(input.readAllBytes()).containsExactly(bytes);}
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> files.openOwnedContentForAccessBounded(
                new io.saasforge.file.application.ReadOwnedFileContentCommand(access(app==1?2:1).securityContext(),target.tenantId(),target.fileCode(),
                        materialRead.action(),materialRead.expectedBinding(),materialRead.allowedContentTypes()),16*1024*1024))
                .isInstanceOf(io.saasforge.file.application.FileAccessDeniedException.class);
        var scope=new io.saasforge.metadatarelease.core.model.InstallScope(access,receipt.installationId(),1);
        var qualified=contributor.prepare(scope,new io.saasforge.metadatarelease.core.model.InstallInput(material,java.util.Optional.empty()));
        assertThat(qualified.validation().valid()).as(qualified.validation().toString()).isTrue();
        transactions.executeWithoutResult(status -> installationMaterials.recordPreparation(qualified,access.actor(),java.time.Instant.now()));
        assertThat(contributor.verify(scope,qualified).valid()).isTrue();
        var plan=contributor.preview(access,receipt.installationId(),qualified,java.util.Map.of());
        assertThat(plan.findings()).isEmpty();
        var prepared=service.describePreparation(original,owner,material.nativeReference(),identity);
        assertThat(service.describePreparation(original,owner,material.nativeReference(),identity)).isEqualTo(prepared);
        assertThat(service.preparedContent(original,prepared).template().id()).isEqualTo(prepared.templateId());
        var planned=service.preparedContent(original,prepared);
        assertThat(planned.mappings()).hasSize(3);
        var active=planned.mappings().stream().filter(mapping -> mapping.status()==io.saasforge.document.domain.DocumentTemplateMappingStatus.ACTIVE).findFirst().orElseThrow();
        assertThat(publishedReader.exactPublished(app,prepared.templateId(),prepared.revisionId())).isEmpty();
        var rendered=plannedRenderer.render(original,prepared,active.id(),java.util.Map.of("name","Alice"),access(app).requireExecutionFence());
        try(var document=new org.apache.poi.xwpf.usermodel.XWPFDocument(new java.io.ByteArrayInputStream(rendered.content()))) {
            assertThat(document.getParagraphs().getFirst().getText()).isEqualTo("SaaSForge Alice");
        }
        var draft=planned.mappings().stream().filter(mapping -> mapping.status()==io.saasforge.document.domain.DocumentTemplateMappingStatus.DRAFT).findFirst().orElseThrow();
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> plannedRenderer.render(original,prepared,draft.id(),java.util.Map.of("name","Alice"),access(app).requireExecutionFence())).isInstanceOf(RuntimeException.class);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> plannedRenderer.render(access(app==1?2:1).securityContext(),prepared,active.id(),java.util.Map.of("name","Alice"),access(app).requireExecutionFence())).isInstanceOf(RuntimeException.class);
        // Native Contract preparation; full portable Contract material admission/async preview is tested separately.
        var contractDefinition=new io.saasforge.contract.domain.ContractTemplateDefinition("CT_"+prepared.templateId(),"Target contract","GENERIC","Complete content","v1",
                new io.saasforge.contract.domain.ContractTemplateDefinition.DocumentPin(app,prepared.templateId(),prepared.revisionId(),active.id()),
                java.util.Map.of("properties",java.util.Map.of("name",java.util.Map.of("type","string"))),java.util.List.of(),java.util.List.of(),
                java.util.Map.of("name","Alice","amount",new java.math.BigDecimal("12345678901234567890.1234567890123456789")),"Native candidate",null,
                new io.saasforge.contract.domain.ContractTemplateDefinition.TargetOptions(java.util.List.of(),java.util.List.of(),java.util.List.of()));
        var authorRoot=contractAuthors.createTemplate(original,new io.saasforge.contract.application.command.CreateContractTemplateCommand(
                contractDefinition.templateCode(),"Existing author name","GENERIC","Author description"));
        var authorDraft=contractAuthors.createDraft(original,authorRoot.id(),"Existing author draft","Preserved",prepared.templateId(),prepared.revisionId(),active.id());
        var contractReference=new io.saasforge.metadata.installation.NativeInstallationReference(material.installationId(),material.planRevision(),contracts.contentDigest(contractDefinition));
        var contract=contracts.prepare(original,owner,contractReference,contractDefinition,prepared, access(original.appId()).requireExecutionFence());
        assertThat(contracts.prepare(original,owner,contractReference,contractDefinition,prepared, access(original.appId()).requireExecutionFence())).isEqualTo(contract);
        contracts.verifyPreparation(original,contract);
        var renamedActor=new io.saasforge.security.SecurityActor(original.actor().actorType(),original.actor().actorId(),"Renamed display","INTERNAL");
        var renamed=new io.saasforge.security.SecurityContext(original.tenantContext(),original.appContext(),original.tenantIds(),renamedActor,
                original.roleCodes(),original.permissionCodes(),original.dataScopes(),original.primaryOrgId(),original.orgIds(),original.positionIds(),
                original.traceId(),original.authMethod(),original.sessionId(),original.executionReference());
        contracts.verifyPreparation(renamed,contract);
        var currentCaller = newSession(app, original.tenantId());
        assertThat(currentCaller.sessionId()).isNotEqualTo(original.sessionId());
        contracts.verifyPreparation(currentCaller, contract);
        assertThat(contracts.candidate(currentCaller, contract).original()).isEqualTo(original);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> liveAuthorization.admit(
                new io.saasforge.metadatarelease.core.model.ReleaseAccess(app, original.appCode(), original.tenantId(), access.actor(),
                        currentCaller.withSessionId(78L)), io.saasforge.metadatarelease.core.ReleasePreflightService.INSTALL_PERMISSION))
                .isInstanceOf(RuntimeException.class);
        assertThat(contractVersions.findById(app,authorDraft.id()).orElseThrow()).isEqualTo(authorDraft);
        assertThat(contracts.inspect(original,owner,contractDefinition.templateCode()).root().templateName()).isEqualTo("Existing author name");
        var nativeContract=contracts.candidate(original,contract);
        assertThat(nativeContract.definition()).isEqualTo(contractDefinition);
        assertThat(nativeContract.original()).isEqualTo(original);assertThat(nativeContract.plannedDocument()).isEqualTo(prepared);
        assertThat(contractVersions.findById(app,contract.versionId())).isEmpty();
        assertThat(contractCandidates.find(app,contractDefinition.templateCode(),contractReference)).isPresent();
        assertThat(contractCandidates.find(app==1?2L:1L,contractDefinition.templateCode(),contractReference)).isEmpty();
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> contracts.verifyPreparation(access(app==1?2:1).securityContext(),contract)).isInstanceOf(RuntimeException.class);
        var submission=contractPreviews.submit(original,contract, access(original.appId()).requireExecutionFence());
        assertThat(contractPreviews.submit(original,contract, access(original.appId()).requireExecutionFence())).isEqualTo(submission);
        var nativeJob=nativeJobs.findById(original.tenantId(),app,submission.jobId()).orElseThrow();
        assertThat(nativeJob.sourceAppId()).isEqualTo(app);assertThat(nativeJob.tenantId()).isEqualTo(original.tenantId());
        assertThat(nativeJob.requestedBy().actorType()).isEqualTo(io.saasforge.security.PrincipalType.SYS_USER);
        assertThat(nativeJob.requestedBy().actorId()).isEqualTo(original.actor().actorId());
        assertThat(nativeJob.executionScope()).isEqualTo(io.saasforge.security.ExecutionScope.APP);
        assertThat(nativeJob.bizId()).isEqualTo(submission.requestId().toString());
        var previewRequest=previewRequests.find(app,submission.requestId()).orElseThrow();
        assertThat(previewRequest.jobId()).isEqualTo(nativeJob.jobId());assertThat(previewRequest.candidateVersionId()).isEqualTo(contract.versionId());
        assertThat(previewRequest.sessionId()).isEqualTo(original.sessionId());
        assertThat(previewRequest.expiresAt()).isEqualTo(previewRequest.requestedAt().plusSeconds(600));
        assertThat(previewRequests.find(app==1?2L:1L,submission.requestId())).isEmpty();
        assertThat(previewRequests.findByJob(app,nativeJob.jobId())).contains(previewRequest);
        assertThat(previewRequests.findByJob(app==1?2L:1L,nativeJob.jobId())).isEmpty();
        assertThat(previewProofs.successful(app,submission.requestId(),java.time.Instant.now())).isEmpty();
        assertThat(previewProofs.successful(app==1?2L:1L,submission.requestId(),java.time.Instant.now())).isEmpty();
        assertThat(nativeJob.payload().get("previewRequestId")).isEqualTo(submission.requestId().toString());
        assertThat(nativeJobs.findById(original.tenantId(),app==1?2L:1L,submission.jobId())).isEmpty();
        assertThat(contractVersions.findById(app,contract.versionId())).isEmpty();
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> contractPreviews.submit(access(app==1?2:1).securityContext(),contract, TEST_EXECUTION_FENCE)).isInstanceOf(RuntimeException.class);
        var before=service.inspect(original,owner,identity);
        org.mockito.Mockito.clearInvocations(storage);
        var applied=transactions.execute(status -> contributor.apply(access,receipt.installationId(),plan,contributor.lockHead(access,plan),MetadataPreviousItemsFixture.unrelated(access)));
        assertThat(service.inspect(original,owner,identity).publishedRevisionId()).isEqualTo(prepared.revisionId());
        var applyView=new io.saasforge.metadatarelease.core.application.MetadataApplicationModels.ApplicationView(
                io.saasforge.metadatarelease.core.application.MetadataApplicationModels.Operation.APPLY,java.util.Map.of(artifact.ref(),plan),java.util.Map.of(),
                java.util.Map.of(artifact.ref(),applied.nativeVersion()),java.util.Map.of(plan.key(),applied.after()));
        assertThat(contributor.validateFinalState(access,applyView).valid()).isTrue();
        var source=service.describePublication(original,owner,identity,prepared.revisionId());
        assertThat(service.describePublicationById(original,owner,prepared.templateId(),prepared.revisionId())).isEqualTo(source);
        assertThat(service.describePublicationVersion(original,owner,identity,source.revision().revisionNo())).isEqualTo(source);
        assertThat(source.content()).isEqualTo(service.preparedContent(original,prepared));
        assertThat(prepared.templateId()).isNotEqualTo(prepared.revisionId());
        var bindings=fileRepository.findOwnedMetadataBindings(app,target.fileCode(),"DOCUMENT_TEMPLATE",prepared.templateId().toString(),"SOURCE_FILE");
        assertThat(bindings).hasSize(1);assertThat(bindings.getFirst().boundById()).isEqualTo(original.actor().actorId());
        assertThat(bindings.getFirst().tenantId()).isEqualTo(target.tenantId());
        var expectedFileRole = new io.saasforge.file.application.ExpectedFileBinding("DOCUMENT_TEMPLATE", prepared.templateId().toString(), "SOURCE_FILE");
        var exactFile = files.describeOwnedContentSource(original, target.fileId(), expectedFileRole);
        assertThat(exactFile.metadata().fileId()).isEqualTo(target.fileId());
        assertThat(exactFile.metadata().fileCode()).isEqualTo(target.fileCode());
        assertThat(exactFile.command().context()).isSameAs(original);
        assertThat(exactFile.command().ownerTenantId()).isEqualTo(target.tenantId());
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> files.describeOwnedContentSource(original, target.fileId(),
                new io.saasforge.file.application.ExpectedFileBinding("DOCUMENT_TEMPLATE", prepared.revisionId().toString(), "SOURCE_FILE")))
                .isInstanceOf(io.saasforge.file.application.FileAccessDeniedException.class);
        assertThat(fileRepository.findOwnedMetadataBindings(app,target.fileCode(),"DOCUMENT_TEMPLATE",prepared.revisionId().toString(),"SOURCE_FILE")).isEmpty();
        org.mockito.Mockito.verifyNoInteractions(storage);
        var publishedRender=plannedRenderer.renderPublished(original,owner,prepared.templateId(),prepared.revisionId(),active.id(),java.util.Map.of("name","Alice"),access(app).requireExecutionFence());
        try(var document=new org.apache.poi.xwpf.usermodel.XWPFDocument(new java.io.ByteArrayInputStream(publishedRender.content()))) {
            assertThat(document.getParagraphs().getFirst().getText()).isEqualTo("SaaSForge Alice");
        }
        var command=files.resolveOwnedContentAccess(original,target.fileCode(),new io.saasforge.file.application.ExpectedFileBinding("DOCUMENT_TEMPLATE",prepared.templateId().toString(),"SOURCE_FILE"),java.util.Set.of(descriptor.contentType()));
        assertThat(command.command().context()).isSameAs(original);
        try(var input=files.openOwnedContentForAccessBounded(command.command(),16*1024*1024)){assertThat(input.readAllBytes()).containsExactly(bytes);}
        var exported=exporter.export(access,new io.saasforge.metadatarelease.core.model.ExportRequest(key,prepared.revisionId(),origin));
        assertThat(exporter.exportDependency(access,exported.ref())).isEqualTo(exported);
        assertThat(exported.payloadJson()).isEqualTo(payload);
        assertThat(exporter.resolveSource(access,exported.ref(),descriptor.logicalKey()).ownerTenantId()).isEqualTo(target.tenantId());
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> exporter.export(access,
                new io.saasforge.metadatarelease.core.model.ExportRequest(key,source.revision().revisionNo(),origin))).isInstanceOf(RuntimeException.class);
        assertThat(contributor.resourceType()).isEqualTo("DOCUMENT_TEMPLATE");
        assertThat(contributor.descriptor().scopes()).containsExactly("APP");
        var revert=contributor.previewRevert(access,applied,applied.after(),java.util.Map.of(), java.util.Map.of());
        assertThat(service.describeRestoration(original,prepared)).isNotNull();
        org.mockito.Mockito.clearInvocations(storage);
        var restored=transactions.execute(status -> contributor.revert(access,receipt.installationId(),revert,contributor.lockRevertHead(access,revert),MetadataPreviousItemsFixture.unrelated(access)));
        var revertView=new io.saasforge.metadatarelease.core.application.MetadataApplicationModels.ApplicationView(
                io.saasforge.metadatarelease.core.application.MetadataApplicationModels.Operation.REVERT,java.util.Map.of(),java.util.Map.of(artifact.ref(),revert),
                java.util.Map.of(artifact.ref(),restored.nativeVersion()),java.util.Map.of(plan.key(),restored.after()));
        assertThat(contributor.validateFinalState(access,revertView).valid()).isTrue();
        var currentContractRoot=contracts.inspect(original,owner,contractDefinition.templateCode()).root();
        contractAuthors.updateTemplate(original,new io.saasforge.contract.application.command.UpdateContractTemplateCommand(currentContractRoot.id(),
                currentContractRoot.versionNo(),"Updated author name","GENERIC","Updated author description"));
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> contracts.verifyPreparation(original,contract)).isInstanceOf(RuntimeException.class);
        assertThat(contracts.candidate(original,contract).definition()).isEqualTo(contractDefinition);
        assertThat(contractVersions.findById(app,authorDraft.id()).orElseThrow()).isEqualTo(authorDraft);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> contributor.revalidateRevert(access,receipt.installationId(),revert, java.util.Map.of())).isInstanceOf(RuntimeException.class);
        org.mockito.Mockito.verifyNoInteractions(storage);
        assertThat(service.inspect(original,owner,identity).publishedRevisionId()).isNull();
        assertThat(service.describePublicationById(original,owner,prepared.templateId(),prepared.revisionId())).isEqualTo(source);
        var historicalRender=plannedRenderer.renderPublished(original,owner,prepared.templateId(),prepared.revisionId(),active.id(),java.util.Map.of("name","Historical"),access(app).requireExecutionFence());
        try(var document=new org.apache.poi.xwpf.usermodel.XWPFDocument(new java.io.ByteArrayInputStream(historicalRender.content()))) {
            assertThat(document.getParagraphs().getFirst().getText()).isEqualTo("SaaSForge Historical");
        }
        assertThat(fileRepository.findOwnedMetadataBindings(app,target.fileCode(),"DOCUMENT_TEMPLATE",prepared.templateId().toString(),"SOURCE_FILE")).hasSize(1);
        try(var input=files.openOwnedContentForAccessBounded(command.command(),16*1024*1024)){assertThat(input.readAllBytes()).containsExactly(bytes);}
    }
    @Test void exposesActualNativeServiceAndPublicationFileAdapterAfterOrderedConfiguration() {
        assertThat(contractPreviewFiles.getIfAvailable()).isNotNull();
        assertThat(contractPreviewExecutor.getIfAvailable()).withFailMessage(() -> {
            var report=org.springframework.boot.autoconfigure.condition.ConditionEvaluationReport.get(actualContext.getBeanFactory()).getConditionAndOutcomesBySource();
            var diagnostic=new StringBuilder();
            for(var key:java.util.List.of("io.saasforge.contract.autoconfigure.ContractInstallationPreviewExecutionAutoConfiguration",
                    "io.saasforge.contract.autoconfigure.ContractEsignAdapterAutoConfiguration#contractPdfConversionPort",
                    "io.saasforge.esign.autoconfigure.EsignRuntimeAutoConfiguration#esignDocumentConversionApplicationService")) {
                var outcomes=report.get(key);if(outcomes!=null)for(var item:outcomes)diagnostic.append(key).append(": ").append(item.getOutcome()).append("\n");
            }
            return diagnostic.toString();
        }).isNotNull();
        assertThat(service).isNotNull(); assertThat(repository).isNotNull();
        assertThat(validator).isSameAs(adapter); assertThat(publicationFiles).isSameAs(adapter);
        assertThat(jdbc.queryForObject("select to_regclass('document_template_installation_candidate') is not null",Boolean.class)).isTrue();
    }
}
