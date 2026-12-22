package io.saasforge.app.metadatarelease;

import io.saasforge.metadata.MetadataScope;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.asynctask.core.AsyncJobRequester;
import io.saasforge.asynctask.core.AsyncJobService;
import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.asynctask.core.AsyncJobWorker;
import io.saasforge.asynctask.core.SubmitAsyncJobCommand;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.contract.application.ContractInstallationPreviewSubmissionService;
import io.saasforge.contract.application.ContractSigningIdentityApplicationService;
import io.saasforge.contract.application.ContractSigningSelectionResolver;
import io.saasforge.contract.application.ContractTemplateApplicationService;
import io.saasforge.contract.application.ContractTemplateInstallationService;
import io.saasforge.contract.application.ContractTemplatePreviewApplicationService;
import io.saasforge.contract.application.ContractTemplatePreviewJobView;
import io.saasforge.contract.application.command.AuthorizeSignerCommand;
import io.saasforge.contract.application.command.ContractTemplateVersionActionCommand;
import io.saasforge.contract.application.command.CreateContractTemplateCommand;
import io.saasforge.contract.application.command.CreateContractTemplatePreviewJobCommand;
import io.saasforge.contract.application.command.CreateSignerProfileCommand;
import io.saasforge.contract.application.command.CreateSigningEntityCommand;
import io.saasforge.contract.application.command.ResolveContractSigningSelectionCommand;
import io.saasforge.contract.application.command.SaveContractTemplateVersionCommand;
import io.saasforge.contract.domain.ContractSignFieldDefinition;
import io.saasforge.contract.domain.ContractSignerDefinition;
import io.saasforge.contract.domain.ContractSigningCapacity;
import io.saasforge.contract.domain.ContractTemplateStatus;
import io.saasforge.contract.domain.ContractTemplateVersion;
import io.saasforge.contract.domain.ContractTemplateVersionStatus;
import io.saasforge.contract.port.ContractDocumentRenderPort;
import io.saasforge.contract.port.ContractDocumentRenderPort.ContractRenderRequest;
import io.saasforge.contract.port.ContractInstallationPreviewProofRepository;
import io.saasforge.contract.port.ContractInstallationPreviewRepository;
import io.saasforge.contract.port.ContractTemplateInstallationRepository;
import io.saasforge.contract.port.ContractTemplateVersionRepository;
import io.saasforge.document.application.DocumentPublishedContentReader;
import io.saasforge.document.application.DocumentTemplateManagementApplicationService;
import io.saasforge.document.application.DocumentTemplateManagementApplicationService.SaveDocumentTemplateCommand;
import io.saasforge.document.application.DocumentTemplateManagementApplicationService.SaveDocumentTemplateMappingCommand;
import io.saasforge.document.application.DocumentTemplateManagementApplicationService.TemplateFileUpload;
import io.saasforge.document.application.DocumentTemplatePublicationService;
import io.saasforge.document.domain.DocumentFieldMappingRule;
import io.saasforge.document.domain.DocumentFieldMappingType;
import io.saasforge.document.domain.DocumentTemplate;
import io.saasforge.document.domain.DocumentTemplateContent;
import io.saasforge.document.domain.DocumentTemplateMapping;
import io.saasforge.document.domain.DocumentTemplateMappingDefinition;
import io.saasforge.document.domain.DocumentTemplateMappingStatus;
import io.saasforge.document.domain.DocumentTemplateStatus;
import io.saasforge.document.domain.DocumentTemplateType;
import io.saasforge.document.domain.DocumentValueTransform;
import io.saasforge.document.port.DocumentTemplateMappingRepository;
import io.saasforge.document.port.DocumentTemplateRepository;
import io.saasforge.document.port.DocumentTemplateRevisionRepository;
import io.saasforge.esign.domain.EsignSignAction;
import io.saasforge.esign.domain.EsignSignFieldPositionType;
import io.saasforge.esign.domain.EsignSignMode;
import io.saasforge.esign.domain.EsignSignerType;
import io.saasforge.file.application.ExpectedFileBinding;
import io.saasforge.file.application.FileAccessAction;
import io.saasforge.file.application.FileApplicationService;
import io.saasforge.file.application.ReadOwnedFileContentCommand;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.metadatarelease.adapter.async.MetadataReleaseInstallJobHandler;
import io.saasforge.metadatarelease.core.ReleasePreflightService;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.Receipt;
import io.saasforge.metadatarelease.core.model.ArtifactKey;
import io.saasforge.metadatarelease.core.model.ExportRequest;
import io.saasforge.metadatarelease.core.model.InstallationState;
import io.saasforge.security.ExecutionScope;
import io.saasforge.security.PrincipalType;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.interactive.form.PDAcroForm;
import org.apache.pdfbox.pdmodel.interactive.form.PDTextField;
import org.junit.jupiter.api.Test;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Real PDF authoring/preview and target candidate proof. External eSign flow execution is outside this test. */
@Testcontainers
class TwoEnvironmentContractNativeAcceptanceTest {
    @Container static final PostgreSQLContainer SOURCE = new PostgreSQLContainer("postgres:16-alpine");
    @Container static final PostgreSQLContainer TARGET = new PostgreSQLContainer("postgres:16-alpine");
    private static final String DOCUMENT_CODE = "NATIVE_CONTRACT_DOCUMENT";
    private static final String CONTRACT_CODE = "NATIVE_CONTRACT";
    private static final String MAPPING_CODE = "customer";
    private static final String PDF_CONTENT_TYPE = "application/pdf";
    private static final DocumentTemplateMappingDefinition MAPPING = new DocumentTemplateMappingDefinition(List.of(
            new DocumentFieldMappingRule("customerName", "customer.name", DocumentFieldMappingType.TEXT, true, null,
                    List.of(DocumentValueTransform.TRIM), null, null, false)));
    private static final List<ContractSignerDefinition> SIGNERS = List.of(new ContractSignerDefinition("our-side",
            Set.of(EsignSignerType.PERSON), "Operator", "OUR_SIDE", 1, true));
    private static final List<ContractSignFieldDefinition> SIGN_FIELDS = List.of(new ContractSignFieldDefinition("signature",
            "our-side", Map.of(EsignSignerType.PERSON, EsignSignAction.PERSON_SIGNATURE), EsignSignFieldPositionType.COORDINATE,
            1, "100", "100", "100", "30", null, null, null, null, null,
            ContractSignFieldDefinition.CoordinateOrigin.PDF_BOTTOM_LEFT));

    @Test
    void ordinaryContractAndDocumentClosurePublishesWithActualTargetPreviewAndSigningAdmission() throws Exception {
        try (var fixture = new TwoEnvironmentMetadataReleaseFixture(SOURCE, TARGET)) {
            var sources = List.of(
                    createPublishedSource(fixture, fixture.source.appId, fixture.target.appId, "App one"),
                    createPublishedSource(fixture, fixture.source.otherAppId, fixture.target.otherAppId, "App two"));
            var installed = new ArrayList<Installed>();
            for (var source : sources) {
                var identities = createSigningIdentities(fixture.target, source.targetApp(), source.label());
                assertThat(fixture.source.jdbc.queryForObject("select count(*) from audit_log where source_app_id=? and action like 'contract.%'", Long.class,
                        source.sourceApp())).isZero();
                assertThat(fixture.target.jdbc.queryForObject("select count(*) from audit_log where source_app_id=? and action like 'contract.%'", Long.class,
                        source.targetApp())).isZero();

                var access = fixture.source.access(source.sourceApp(), 1L);
                var promotion = fixture.promote(List.of(new ExportRequest(new ArtifactKey("CONTRACT_TEMPLATE", "APP",
                        access.appCode(), null, CONTRACT_CODE), source.version().id(), "contract")),
                        "contract-native:" + source.sourceApp(), source.sourceApp(), source.targetApp());
                var installationId = fixture.bindAll(promotion, source.sourceApp(), source.targetApp());
                // The actual first preparation creates an independent Contract candidate and queues its PDF preview.
                assertThat(fixture.target.prepare(installationId, source.targetApp())).isEqualTo(InstallationState.PREVIEW_REQUIRED);
                var proof = runTargetPreview(fixture, source, installationId);
                assertThat(resumePreparation(fixture, source.targetApp(), installationId)).isEqualTo(InstallationState.READY);
                var receipt = fixture.target.apply(installationId, "contract-native-apply:" + source.sourceApp(), source.targetApp());
                assertThat(receipt.items()).hasSize(2);
                var contract = receipt.items().stream().filter(value -> value.nativeVersion().key().resourceType().equals("CONTRACT_TEMPLATE"))
                        .findFirst().orElseThrow().nativeVersion();
                var document = receipt.items().stream().filter(value -> value.nativeVersion().key().resourceType().equals("DOCUMENT_TEMPLATE"))
                        .findFirst().orElseThrow().nativeVersion();
                var version = fixture.target.bean(ContractTemplateApplicationService.class).findCurrentPublished(source.targetApp(), CONTRACT_CODE);
                assertThat(version.id()).isEqualTo(contract.versionId()).isNotEqualTo(source.version().id());
                assertThat(version.templateId()).isEqualTo(contract.resourceId()).isNotEqualTo(source.version().templateId());
                assertThat(version.appId()).isEqualTo(source.targetApp());
                assertThat(version.documentTemplateId()).isEqualTo(document.resourceId()).isNotEqualTo(source.document().id());
                assertThat(version.documentRevisionId()).isEqualTo(document.versionId()).isNotEqualTo(source.documentContent().revisionId());
                assertThat(version.documentMappingId()).isNotEqualTo(source.mapping().id());
                assertThat(version.status()).isEqualTo(ContractTemplateVersionStatus.PUBLISHED);
                assertThat(version.validationStatus()).isEqualTo("VALID");
                assertThat(version.previewPdfChecksum()).isEqualTo(proof.pdfChecksum());
                assertThat(version.previewPageCount()).isEqualTo(1);
                assertThat(version.publishedBy()).isEqualTo(1L);
                var content = fixture.target.bean(DocumentPublishedContentReader.class)
                        .exactPublished(source.targetApp(), version.documentTemplateId(), version.documentRevisionId()).orElseThrow();
                assertThat(content.mappings()).anySatisfy(value -> {
                    assertThat(value.id()).isEqualTo(version.documentMappingId());
                    assertThat(value.mappingCode()).isEqualTo(MAPPING_CODE);
                    assertThat(value.definition()).isEqualTo(MAPPING);
                });
                installed.add(new Installed(source, receipt, version, identities, content));
            }
            for (var selection : installed) {
                assertTargetRuntime(fixture, selection);
                long otherApp = selection.source().targetApp() == fixture.target.appId ? fixture.target.otherAppId : fixture.target.appId;
                assertThat(fixture.target.bean(ContractTemplateVersionRepository.class).findById(otherApp, selection.version().id())).isEmpty();
                assertThatThrownBy(() -> fixture.target.bean(ContractSigningSelectionResolver.class).resolve(
                        new ResolveContractSigningSelectionCommand(fixture.target.caller(otherApp, 1L), selection.version().id(), null, null, null)))
                        .isInstanceOf(io.saasforge.contract.application.ContractException.class);
                assertSourceUnchanged(fixture, selection.source());
            }
            var firstSession=fixture.target.caller(installed.getFirst().source().targetApp(),1L).sessionId();
            var renewed=fixture.target.renewCaller(installed.getFirst().source().targetApp(),1L,1L);
            assertThat(renewed.sessionId()).isNotEqualTo(firstSession);
            restoreAndAssertWithdrawn(fixture, installed.getFirst());
            assertTargetRuntime(fixture, installed.getLast());
            long secondApp=installed.getLast().source().targetApp();
            var admin=fixture.target.caller(secondApp,1L);
            var otherAdmin=fixture.target.bean(io.saasforge.iam.application.IamUserManagementService.class).createUser(
                    new io.saasforge.iam.application.CreateIamUserCommand(admin,io.saasforge.iam.core.user.IamUserType.INTERNAL,
                            "other-native-contract-admin",null,null,"native-other-admin-password","Other native administrator"));
            var roleIds=fixture.target.bean(io.saasforge.iam.port.IamAccessRepository.class).findRolesByUserId(1L,1L)
                    .stream().map(role -> role.roleId()).toList();
            fixture.target.bean(io.saasforge.iam.application.IamAccessManagementService.class).replaceUserRoles(
                    new io.saasforge.iam.application.ReplaceUserRolesCommand(1L,otherAdmin.userId(),roleIds));
            var delegated=fixture.target.renewCaller(secondApp,1L,otherAdmin.userId());
            assertThat(delegated.actor().actorId()).isNotEqualTo(admin.actor().actorId());
            assertThat(delegated.hasPermission(io.saasforge.metadatarelease.core.application.MetadataApplicationPermissions.REVERT)).isTrue();
            restoreAndAssertWithdrawn(fixture, installed.getLast());
            for (var source : sources) assertSourceUnchanged(fixture, source);
        }
    }

    @Test
    void anotherCurrentSessionCanPreviewAndRestoreAnExistingPublishedContract() throws Exception {
        try (var sourceDb = new PostgreSQLContainer("postgres:16-alpine");
                var targetDb = new PostgreSQLContainer("postgres:16-alpine")) {
            sourceDb.start();
            targetDb.start();
            try (var fixture = new TwoEnvironmentMetadataReleaseFixture(sourceDb, targetDb)) {
                var source = createPublishedSource(fixture, fixture.source.appId, fixture.target.appId, "Replacement");
                var baseline = createPublished(fixture.target, fixture.target.appId, fixture.target.appId, "Target baseline");
                var access = fixture.source.access(source.sourceApp(), 1L);
                var promotion = fixture.promote(List.of(new ExportRequest(new ArtifactKey("CONTRACT_TEMPLATE", "APP",
                        access.appCode(), null, CONTRACT_CODE), source.version().id(), "replacement")), "contract-existing-target");
                var installation = fixture.bindAll(promotion, source.sourceApp(), source.targetApp());
                assertThat(fixture.target.prepare(installation)).isEqualTo(InstallationState.PREVIEW_REQUIRED);
                runTargetPreview(fixture, source, installation, baseline);
                assertThat(resumePreparation(fixture, fixture.target.appId, installation)).isEqualTo(InstallationState.READY);
                var receipt = fixture.target.apply(installation, "contract-existing-apply");
                var preparationOrigin = fixture.target.jdbc.queryForMap("""
                        select * from contract_template_installation_candidate where app_id=? and installation_id=?
                        """, fixture.target.appId, installation);
                var oldSession = fixture.target.caller(fixture.target.appId, 1L).sessionId();
                var current = fixture.target.renewCaller(fixture.target.appId, 1L, 1L);
                assertThat(current.sessionId()).isNotEqualTo(oldSession);
                var applications = fixture.target.bean(io.saasforge.metadatarelease.core.application.MetadataApplicationService.class);
                var preliminary = applications.previewRevert(fixture.target.access(fixture.target.appId, 1L), receipt.id());
                assertThat(preliminary.reverts().stream().flatMap(item -> item.findings().stream()).map(issue -> issue.code()))
                        .contains("CONTRACT_RESTORATION_PREVIEW_REQUIRED");
                var requests = fixture.target.jdbc.queryForList("""
                        select r.id, r.async_job_id, r.requested_by, r.session_id, r.operation_tenant_id,
                            r.candidate_version_id, r.target_version_id, r.purpose
                        from contract_installation_preview_request r
                        join contract_template_installation_candidate c on c.app_id=r.app_id and c.version_id=r.candidate_version_id
                        where r.app_id=? and c.installation_id=? and r.purpose='RESTORE_PUBLISHED'
                        """, fixture.target.appId, installation);
                assertThat(requests).hasSize(1);
                var request = requests.getFirst();
                assertThat(request.get("requested_by")).isEqualTo(current.actor().actorId());
                assertThat(request.get("session_id")).isEqualTo(current.sessionId());
                assertThat(request.get("operation_tenant_id")).isEqualTo(current.tenantId());
                assertThat(request.get("candidate_version_id")).isEqualTo(preparationOrigin.get("version_id"));
                assertThat(request.get("target_version_id")).isEqualTo(baseline.version().id());
                assertThat(request.get("purpose")).isEqualTo("RESTORE_PUBLISHED");
                Long jobId = ((Number) request.get("async_job_id")).longValue();
                fixture.target.bean(AsyncJobWorker.class).runById(jobId);
                org.awaitility.Awaitility.await().atMost(Duration.ofSeconds(30)).untilAsserted(() ->
                        assertThat(fixture.target.bean(AsyncJobRepository.class).findById(1L, fixture.target.appId, jobId)
                                .orElseThrow().status()).isEqualTo(AsyncJobStatus.SUCCEEDED));
                var proof = fixture.target.bean(ContractInstallationPreviewProofRepository.class)
                        .successful(fixture.target.appId, ((Number) request.get("id")).longValue(),
                                fixture.target.bean(Clock.class).instant()).orElseThrow();
                assertThat(proof.pageCount()).isEqualTo(1);
                assertThat(proof.requestId()).isEqualTo(request.get("id"));
                assertThat(proof.jobId()).isEqualTo(jobId);
                var execution = fixture.target.jdbc.queryForMap("""
                        select executed_by_type, executed_by_id, execution_reference
                        from contract_installation_preview_proof where app_id=? and id=?
                        """, fixture.target.appId, proof.id());
                assertThat(execution.get("executed_by_type")).isEqualTo("SYSTEM");
                assertThat(execution.get("executed_by_id")).isNull();
                assertThat(execution.get("execution_reference")).isEqualTo("async_job:" + jobId);
                assertThat(fixture.target.jdbc.queryForMap("""
                        select * from contract_template_installation_candidate where app_id=? and installation_id=?
                        """, fixture.target.appId, installation)).isEqualTo(preparationOrigin);
                assertThat(preparationOrigin.get("session_id")).isEqualTo(oldSession);
                fixture.target.restore(receipt, "contract-existing-restore");
                var restored = fixture.target.bean(ContractTemplateApplicationService.class)
                        .findCurrentPublished(fixture.target.appId, CONTRACT_CODE);
                assertThat(restored.id()).isEqualTo(baseline.version().id());
                assertThat(restored.status()).isEqualTo(ContractTemplateVersionStatus.PUBLISHED);
                var rendered = fixture.target.bean(ContractDocumentRenderPort.class).render(new ContractRenderRequest(
                        fixture.target.appId, restored.documentTemplateId(), restored.documentRevisionId(),
                        restored.documentMappingId(), restored.sampleData()));
                assertCustomerPdf(rendered.content(), "Target baseline");
                assertSourceUnchanged(fixture, source);
            }
        }
    }

    static Source createPublishedSource(TwoEnvironmentMetadataReleaseFixture fixture, long app, long targetApp, String label) throws Exception {
        return createPublished(fixture.source, app, targetApp, label);
    }

    private static Source createPublished(TwoEnvironmentMetadataReleaseFixture.Environment environment,
            long app, long targetApp, String label) throws Exception {
        var caller = environment.caller(app, 1L);
        var identities = createSigningIdentities(environment, app, label);
        byte[] bytes = pdfTemplate();
        var documents = environment.bean(DocumentTemplateManagementApplicationService.class);
        var created = documents.create(caller, new SaveDocumentTemplateCommand(null, DOCUMENT_CODE, "v1", label + " document",
                DocumentTemplateType.PDF_ACROFORM, DocumentTemplateStatus.ACTIVE, Map.of()),
                new TemplateFileUpload("template.pdf", PDF_CONTENT_TYPE, (long) bytes.length, new ByteArrayInputStream(bytes)));
        documents.createMapping(caller, created.template().id(), new SaveDocumentTemplateMappingCommand(null, MAPPING_CODE,
                label + " mapping", DocumentTemplateMappingStatus.ACTIVE, MAPPING));
        var documentPublication = environment.bean(DocumentTemplatePublicationService.class);
        var draftId = documentPublication.head(app, created.template().id()).draftRevisionId();
        var draft = environment.bean(DocumentTemplateRevisionRepository.class).find(app, created.template().id(), draftId).orElseThrow();
        documentPublication.publish(caller, created.template().id(), draftId, draft.digest());
        var document = environment.bean(DocumentTemplateRepository.class).findById(app, created.template().id()).orElseThrow();
        var mappings = environment.bean(DocumentTemplateMappingRepository.class).findByAppIdAndTemplateId(app, document.id());
        var mapping = mappings.stream().filter(value -> value.mappingCode().equals(MAPPING_CODE)).findFirst().orElseThrow();
        var content = environment.bean(DocumentPublishedContentReader.class).findPublished(app, document.id()).orElseThrow();
        var contracts = environment.bean(ContractTemplateApplicationService.class);
        var template = contracts.createTemplate(caller, new CreateContractTemplateCommand(CONTRACT_CODE, label + " contract", "GENERIC", "Native acceptance"));
        var version = contracts.createDraft(caller, template.id(), "v1", "Ordinary source", document.id(), content.revisionId(), mapping.id());
        var sample = Map.<String, Object>of("customer", Map.of("name", " " + label + " customer "));
        var previews = environment.bean(ContractTemplatePreviewApplicationService.class);
        var preview = previews.submit(caller, template.id(), version.id(), new CreateContractTemplatePreviewJobCommand(version.rowVersionNo(),
                document.id(), content.revisionId(), mapping.id(), sample, SIGN_FIELDS));
        environment.bean(AsyncJobWorker.class).runById(preview.jobId());
        org.awaitility.Awaitility.await().atMost(Duration.ofSeconds(30)).untilAsserted(() ->
                assertThat(previews.get(caller, template.id(), version.id(), preview.jobId()).status())
                        .isEqualTo(ContractTemplatePreviewJobView.Status.SUCCEEDED));
        var proof = previews.get(caller, template.id(), version.id(), preview.jobId());
        assertThat(proof.status()).as(proof.errorCode()).isEqualTo(ContractTemplatePreviewJobView.Status.SUCCEEDED);
        assertThat(proof.pageCount()).isEqualTo(1);
        var json = environment.bean(ObjectMapper.class);
        var saved = contracts.saveDraft(caller, new SaveContractTemplateVersionCommand(version.id(), version.rowVersionNo(), "v1",
                document.id(), content.revisionId(), mapping.id(), json.writeValueAsString(Map.of("type", "object")),
                json.writeValueAsString(SIGNERS), json.writeValueAsString(SIGN_FIELDS), json.writeValueAsString(sample), EsignSignMode.PARALLEL,
                7, false, List.of(new SaveContractTemplateVersionCommand.EntityOptionInput(identities.entityId(), true)),
                List.of(new SaveContractTemplateVersionCommand.SignerOptionInput(identities.authorizationId(), true)), List.of(),
                "Ordinary source", proof.previewId(), proof.pdfChecksum()));
        assertThat(contracts.validate(caller, new ContractTemplateVersionActionCommand(saved.id(), saved.rowVersionNo(), "Validate")).valid()).isTrue();
        var validated = environment.bean(ContractTemplateVersionRepository.class).findById(app, saved.id()).orElseThrow();
        contracts.publish(caller, new ContractTemplateVersionActionCommand(validated.id(), validated.rowVersionNo(), "Publish"));
        var published = environment.bean(ContractTemplateVersionRepository.class).findById(app, validated.id()).orElseThrow();
        var nativeState = environment.bean(ContractTemplateInstallationService.class).inspect(caller, new NativeMetadataOwner(MetadataScope.APP, app, null), CONTRACT_CODE);
        return new Source(app, targetApp, label, document, mappings, mapping, content, published, nativeState);
    }

    static Identities createSigningIdentities(TwoEnvironmentMetadataReleaseFixture.Environment environment, long app, String label) {
        var service = environment.bean(ContractSigningIdentityApplicationService.class);
        var caller = environment.caller(app, 1L);
        var entity = service.createEntity(caller, new CreateSigningEntityCommand("ENTITY_NATIVE", label + " entity", "Test registration", "TEST", "Test address"));
        var signer = service.createSigner(caller, new CreateSignerProfileCommand("SIGNER_NATIVE", label + " signer", "+8613800000000", "native@example.test"));
        var authorization = service.authorize(caller, new AuthorizeSignerCommand(entity.id(), signer.id(), ContractSigningCapacity.OPERATOR, null, null));
        return new Identities(entity.id(), signer.id(), authorization.id());
    }

    private static ContractInstallationPreviewProofRepository.Proof runTargetPreview(TwoEnvironmentMetadataReleaseFixture fixture, Source source, Long installation) throws IOException {
        return runTargetPreview(fixture, source, installation, null);
    }

    private static ContractInstallationPreviewProofRepository.Proof runTargetPreview(TwoEnvironmentMetadataReleaseFixture fixture,
            Source source, Long installation, Source baseline) throws IOException {
        var app = source.targetApp();
        var rows = fixture.target.jdbc.queryForList("""
                select r.id, r.async_job_id from contract_installation_preview_request r
                join contract_template_installation_candidate c on c.app_id=r.app_id and c.version_id=r.candidate_version_id
                where r.app_id=? and c.installation_id=? and r.purpose='INSTALL' order by r.id
                """, app, installation);
        assertThat(rows).hasSize(1);
        Long requestId = ((Number) rows.getFirst().get("id")).longValue();
        Long jobId = ((Number) rows.getFirst().get("async_job_id")).longValue();
        var requests = fixture.target.bean(ContractInstallationPreviewRepository.class);
        var request = requests.find(app, requestId).orElseThrow();
        assertThat(fixture.target.bean(ContractTemplateInstallationRepository.class).findById(app, request.candidateVersionId())).isPresent();
        assertThat(fixture.target.bean(ContractTemplateVersionRepository.class).findById(app, request.candidateVersionId())).isEmpty();
        if (baseline == null) {
            assertThat(fixture.target.bean(DocumentPublishedContentReader.class).findByKey(app, DOCUMENT_CODE, "v1")).isEmpty();
            assertThatThrownBy(() -> fixture.target.bean(ContractTemplateApplicationService.class).findCurrentPublished(app, CONTRACT_CODE))
                    .isInstanceOf(io.saasforge.contract.application.ContractException.class);
        } else {
            assertThat(fixture.target.bean(DocumentPublishedContentReader.class).findByKey(app, DOCUMENT_CODE, "v1"))
                    .contains(baseline.documentContent().content());
            assertThat(fixture.target.bean(ContractTemplateApplicationService.class).findCurrentPublished(app, CONTRACT_CODE).id())
                    .isEqualTo(baseline.version().id());
        }
        assertThat(request.sessionId()).isEqualTo(fixture.target.caller(app, 1L).sessionId());
        assertThat(request.requestedBy()).isEqualTo(1L);
        assertThat(fixture.target.bean(ContractInstallationPreviewProofRepository.class)
                .successful(app, requestId, fixture.target.bean(Clock.class).instant())).isEmpty();
        fixture.target.bean(AsyncJobWorker.class).runById(jobId);
        org.awaitility.Awaitility.await().atMost(Duration.ofSeconds(30)).untilAsserted(() ->
                assertThat(fixture.target.bean(AsyncJobRepository.class).findById(1L, app, jobId).orElseThrow().status())
                        .isEqualTo(AsyncJobStatus.SUCCEEDED));
        var job = fixture.target.bean(AsyncJobRepository.class).findById(1L, app, jobId).orElseThrow();
        assertThat(job.status()).as(job.lastError()).isEqualTo(AsyncJobStatus.SUCCEEDED);
        assertThat(job.jobType()).isEqualTo(ContractInstallationPreviewSubmissionService.JOB_TYPE);
        assertThat(job.requestedBy().actorType()).isEqualTo(PrincipalType.SYS_USER);
        var proof = fixture.target.bean(ContractInstallationPreviewProofRepository.class)
                .successful(app, requestId, fixture.target.bean(Clock.class).instant()).orElseThrow();
        assertThat(proof.jobId()).isEqualTo(jobId);
        assertThat(proof.attempt()).isEqualTo(job.attempts());
        assertThat(proof.pageCount()).isEqualTo(1);
        var command = new ReadOwnedFileContentCommand(fixture.target.caller(app, 1L), 1L, proof.fileCode(), FileAccessAction.PREVIEW,
                new ExpectedFileBinding(ContractInstallationPreviewSubmissionService.BIZ_TYPE, requestId.toString(), "CONTRACT_INSTALLATION_PREVIEW_PDF"),
                Set.of(PDF_CONTENT_TYPE));
        try (var input = fixture.target.bean(FileApplicationService.class).openOwnedContentForAccessBounded(command, 10 * 1024 * 1024)) {
            byte[] pdf = input.readAllBytes();
            assertThat(Sha256Digests.bytes(pdf)).isEqualTo(proof.pdfChecksum());
            assertCustomerPdf(pdf, source.label());
        }
        return proof;
    }

    private static InstallationState resumePreparation(TwoEnvironmentMetadataReleaseFixture fixture, long app, Long installationId) {
        var access = fixture.target.access(app, 1L);
        var preflight = fixture.target.bean(ReleasePreflightService.class);
        long plan = preflight.installation(access, installationId).planRevision();
        // Resume the existing plan through a new genuine task; running another preflight would replace the candidates.
        var job = fixture.target.bean(AsyncJobService.class).submitOrGet(new SubmitAsyncJobCommand(1L, app,
                MetadataReleaseInstallJobHandler.JOB_TYPE, MetadataReleaseInstallJobHandler.BIZ_TYPE, installationId.toString(),
                Map.of("planRevision", Long.toString(plan), "requesterSessionId", access.securityContext().sessionId().toString()), 3,
                "native-contract-resume:" + installationId + ":" + plan, AsyncJobTriggerMode.SCHEDULED, 0, Duration.ofMinutes(10),
                null, true, ExecutionScope.APP), new AsyncJobRequester(PrincipalType.SYS_USER, 1L));
        return fixture.target.completePreparationJob(installationId, app, job.jobId());
    }

    private static void assertTargetRuntime(TwoEnvironmentMetadataReleaseFixture fixture, Installed installed) throws IOException {
        var version = fixture.target.bean(ContractTemplateApplicationService.class).findCurrentPublished(installed.source().targetApp(), CONTRACT_CODE);
        assertThat(version).isEqualTo(installed.version());
        var signing = fixture.target.bean(ContractSigningSelectionResolver.class).resolve(new ResolveContractSigningSelectionCommand(
                fixture.target.caller(version.appId(), 1L), version.id(), null, null, null));
        assertThat(signing.signingEntityId()).isEqualTo(installed.identities().entityId());
        assertThat(signing.signerProfileId()).isEqualTo(installed.identities().signerId());
        assertThat(signing.authorizationId()).isEqualTo(installed.identities().authorizationId());
        assertThat(signing.sealProfileId()).isNull();
        var rendered = fixture.target.bean(ContractDocumentRenderPort.class).render(new ContractRenderRequest(version.appId(),
                version.documentTemplateId(), version.documentRevisionId(), version.documentMappingId(), version.sampleData()));
        assertThat(rendered.contentType()).isEqualTo(PDF_CONTENT_TYPE);
        assertCustomerPdf(rendered.content(), installed.source().label());
    }

    private static void restoreAndAssertWithdrawn(TwoEnvironmentMetadataReleaseFixture fixture, Installed installed) {
        long app = installed.source().targetApp();
        var owner = new NativeMetadataOwner(MetadataScope.APP, app, null);
        var contracts = fixture.target.bean(ContractTemplateInstallationService.class);
        var before = contracts.inspect(fixture.target.caller(app, 1L), owner, CONTRACT_CODE);
        fixture.target.restore(installed.receipt(), "contract-native-restore:" + installed.source().sourceApp(), app);
        var after = contracts.inspect(fixture.target.caller(app, 1L), owner, CONTRACT_CODE);
        assertThat(after.root().currentPublishedVersionId()).isNull();
        assertThat(after.root().status()).isEqualTo(ContractTemplateStatus.DRAFT);
        assertThat(after.root().createdBy()).isEqualTo(before.root().createdBy());
        assertThat(after.root().createdAt()).isEqualTo(before.root().createdAt());
        var version = fixture.target.bean(ContractTemplateVersionRepository.class).findById(app, installed.version().id()).orElseThrow();
        assertThat(version.status()).isEqualTo(ContractTemplateVersionStatus.RETIRED);
        assertThat(version.publishedBy()).isEqualTo(installed.version().publishedBy());
        assertThat(version.publishedAt()).isEqualTo(installed.version().publishedAt());
        assertThatThrownBy(() -> fixture.target.bean(ContractTemplateApplicationService.class).findCurrentPublished(app, CONTRACT_CODE))
                .isInstanceOf(io.saasforge.contract.application.ContractException.class);
        assertThatThrownBy(() -> fixture.target.bean(ContractSigningSelectionResolver.class).resolve(
                new ResolveContractSigningSelectionCommand(fixture.target.caller(app, 1L), version.id(), null, null, null)))
                .isInstanceOf(io.saasforge.contract.application.ContractException.class);
        assertThat(fixture.target.bean(DocumentPublishedContentReader.class).findByKey(app, DOCUMENT_CODE, "v1")).isEmpty();
        assertThat(fixture.target.bean(DocumentPublishedContentReader.class)
                .exactPublished(app, version.documentTemplateId(), version.documentRevisionId())).contains(installed.document());
        assertSourceUnchanged(fixture, installed.source());
    }

    private static void assertSourceUnchanged(TwoEnvironmentMetadataReleaseFixture fixture, Source source) {
        assertThat(fixture.source.bean(ContractTemplateInstallationService.class).inspect(fixture.source.caller(source.sourceApp(), 1L),
                new NativeMetadataOwner(MetadataScope.APP, source.sourceApp(), null), CONTRACT_CODE)).isEqualTo(source.nativeState());
        assertThat(fixture.source.bean(ContractTemplateVersionRepository.class).findById(source.sourceApp(), source.version().id())).contains(source.version());
        assertThat(fixture.source.bean(DocumentTemplateRepository.class).findById(source.sourceApp(), source.document().id())).contains(source.document());
        assertThat(fixture.source.bean(DocumentTemplateMappingRepository.class).findByAppIdAndTemplateId(source.sourceApp(), source.document().id()))
                .containsExactlyElementsOf(source.mappings());
        assertThat(fixture.source.bean(DocumentPublishedContentReader.class).findPublished(source.sourceApp(), source.document().id())).contains(source.documentContent());
    }

    private static byte[] pdfTemplate() throws IOException {
        try (var document = new PDDocument(); var output = new ByteArrayOutputStream()) {
            var page = new PDPage(PDRectangle.A4);
            document.addPage(page);
            var form = new PDAcroForm(document);
            document.getDocumentCatalog().setAcroForm(form);
            var field = new PDTextField(form);
            field.setPartialName("customerName");
            form.getFields().add(field);
            var widget = field.getWidgets().getFirst();
            widget.setRectangle(new PDRectangle(50, 750, 300, 20));
            widget.setPage(page);
            page.getAnnotations().add(widget);
            document.save(output);
            return output.toByteArray();
        }
    }

    private static void assertCustomerPdf(byte[] bytes, String label) throws IOException {
        try (var document = Loader.loadPDF(bytes)) {
            assertThat(document.getNumberOfPages()).isEqualTo(1);
            assertThat(document.getDocumentCatalog().getAcroForm().getField("customerName").getValueAsString())
                    .isEqualTo(label + " customer");
        }
    }

    record Identities(Long entityId, Long signerId, Long authorizationId) { }
    record Source(long sourceApp, long targetApp, String label, DocumentTemplate document, List<DocumentTemplateMapping> mappings,
            DocumentTemplateMapping mapping, DocumentPublishedContentReader.Published documentContent, ContractTemplateVersion version,
            ContractTemplateInstallationRepository.State nativeState) { }
    private record Installed(Source source, Receipt receipt, ContractTemplateVersion version, Identities identities, DocumentTemplateContent document) { }
}
