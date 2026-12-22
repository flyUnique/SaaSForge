package io.saasforge.contract.application;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.contract.application.ContractTemplatePreviewApplicationService.SavePreviewProof;
import io.saasforge.contract.application.command.ContractTemplateVersionActionCommand;
import io.saasforge.contract.application.command.CreateContractTemplateCommand;
import io.saasforge.contract.application.command.SaveContractTemplateVersionCommand;
import io.saasforge.contract.application.command.SaveContractTemplateVersionCommand.EntityOptionInput;
import io.saasforge.contract.application.command.SaveContractTemplateVersionCommand.SealOptionInput;
import io.saasforge.contract.application.command.SaveContractTemplateVersionCommand.SignerOptionInput;
import io.saasforge.contract.application.command.UpdateContractTemplateCommand;
import io.saasforge.contract.domain.ContractSignFieldDefinition;
import io.saasforge.contract.domain.ContractSignFieldDefinition.CoordinateOrigin;
import io.saasforge.contract.domain.ContractTemplate;
import io.saasforge.contract.domain.ContractTemplateStatus;
import io.saasforge.contract.domain.ContractTemplateVersion;
import io.saasforge.contract.domain.ContractTemplateVersionStatus;
import io.saasforge.contract.port.ContractInstanceRepository;
import io.saasforge.contract.port.ContractDocumentRenderPort;
import io.saasforge.contract.port.ContractTemplateOptionRepository;
import io.saasforge.contract.port.ContractTemplateRepository;
import io.saasforge.contract.port.ContractTemplateRepository.ContractTemplateChange;
import io.saasforge.contract.port.ContractTemplateVersionRepository;
import io.saasforge.esign.domain.EsignSignAction;
import io.saasforge.esign.domain.EsignSignFieldPositionType;
import io.saasforge.esign.domain.EsignSignMode;
import io.saasforge.esign.domain.EsignSignerType;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ContractTemplateApplicationServiceTest {

    private static final Instant NOW = Instant.parse("2026-08-09T08:00:00Z");
    private static final String PREVIEW_ID = "ctpa-" + "b".repeat(64);
    private static final String PDF_CHECKSUM = "a".repeat(64);

    private final TemplateRepository templates = new TemplateRepository();
    private final VersionRepository versions = new VersionRepository();
    private final OptionRepository options = new OptionRepository(versions);
    private final ContractTemplateValidationService validator = mock(ContractTemplateValidationService.class);
    private final ContractTemplatePreviewApplicationService previewService =
            mock(ContractTemplatePreviewApplicationService.class);
    private final ContractInstanceRepository instances = mock(ContractInstanceRepository.class);
    private final AtomicLong ids = new AtomicLong(2000L);

    private ContractTemplateApplicationService service;

    @BeforeEach
    void setUp() {
        when(validator.validateForSave(any())).thenReturn(ContractTemplateValidationResult.validResult());
        when(validator.validate(any())).thenReturn(ContractTemplateValidationResult.validResult());
        service = new ContractTemplateApplicationService(
                templates,
                versions,
                options,
                validator,

               ids::incrementAndGet,
                Clock.fixed(NOW, ZoneOffset.UTC),
                new tools.jackson.databind.json.JsonMapper(),
                previewService,
                new ContractPdfLayoutValidator(),
                instances
        );
    }

    @Test
    void publishingNewVersionRetiresOldVersionAndMovesCurrentPointerAtomically() {
        ContractTemplate template = service.createTemplate(
                context(),
                new CreateContractTemplateCommand(
                        "SERVICE_AGREEMENT", "Service Agreement", "SERVICE_REQUEST", "Agreement"
                )
        );
        ContractTemplateVersion firstDraft = service.createDraft(
                context(), template.id(), "v1", "initial", 8101L, 7101L, 9101L
        );
        ContractTemplateVersion firstSaved = saveWithProof(firstDraft);
        service.validate(
                context(),
                new ContractTemplateVersionActionCommand(firstDraft.id(), firstSaved.rowVersionNo(), "validate v1")
        );
        ContractTemplateVersion firstValidated = versions.findById(1L, firstDraft.id()).orElseThrow();
        ContractTemplateVersion firstPublished = service.publish(
                context(),
                new ContractTemplateVersionActionCommand(
                        firstDraft.id(), firstValidated.rowVersionNo(), "publish v1")
        );

        ContractTemplateVersion secondDraft = service.createDraft(
                context(), template.id(), "v2", "updated"
        );
        ContractTemplateVersion secondSaved = saveWithProof(secondDraft);
        service.validate(
                context(),
                new ContractTemplateVersionActionCommand(secondDraft.id(), secondSaved.rowVersionNo(), "validate v2")
        );
        ContractTemplateVersion secondValidated = versions.findById(1L, secondDraft.id()).orElseThrow();
        ContractTemplateVersion secondPublished = service.publish(
                context(),
                new ContractTemplateVersionActionCommand(
                        secondDraft.id(), secondValidated.rowVersionNo(), "publish v2")
        );

        var publication = templates.changes.stream().filter(change -> change.action().equals("PUBLISH")
                && change.versionId().equals(firstPublished.id())).findFirst().orElseThrow();
        assertThat(publication.snapshot()).containsKey("publicationContent");
        var frozen = new tools.jackson.databind.json.JsonMapper().convertValue(publication.snapshot().get("publicationContent"),
                io.saasforge.contract.domain.ContractTemplateDefinition.class);
        assertThat(frozen.templateName()).isEqualTo("Service Agreement");
        assertThat(frozen.description()).isEqualTo("Agreement");
        assertThat(frozen.versionName()).isEqualTo(firstPublished.versionName());
        assertThat(frozen.document().revisionId()).isEqualTo(firstPublished.documentRevisionId());
        assertThat(frozen.variableSchema()).isEqualTo(firstPublished.variableSchema());
        assertThat(frozen.sampleData()).isEqualTo(firstPublished.sampleData());
        assertThat(firstPublished.status()).isEqualTo(ContractTemplateVersionStatus.PUBLISHED);
        assertThat(versions.findById(1L, firstDraft.id()).orElseThrow().status())
                .isEqualTo(ContractTemplateVersionStatus.RETIRED);
        assertThat(secondPublished.status()).isEqualTo(ContractTemplateVersionStatus.PUBLISHED);
        ContractTemplate current = templates.findById(1L, template.id()).orElseThrow();
        assertThat(current.status()).isEqualTo(ContractTemplateStatus.ACTIVE);
        assertThat(current.currentPublishedVersionId()).isEqualTo(secondDraft.id());
        assertThat(templates.changes)
                .extracting(ContractTemplateChange::action)
                .contains("PUBLISH", "RETIRE");
    }

    @Test
    void restoringHistoricalVersionMakesItCurrentAndRetiresFormerCurrentVersion() {
        ContractTemplate template = service.createTemplate(
                context(),
                new CreateContractTemplateCommand(
                        "SERVICE_AGREEMENT", "Service Agreement", "SERVICE_REQUEST", "Agreement"
                )
        );
        ContractTemplateVersion firstDraft = service.createDraft(
                context(), template.id(), "v1", "initial", 8101L, 7101L, 9101L
        );
        ContractTemplateVersion firstSaved = saveWithProof(firstDraft);
        service.validate(
                context(),
                new ContractTemplateVersionActionCommand(firstDraft.id(), firstSaved.rowVersionNo(), "validate v1")
        );
        ContractTemplateVersion firstValidated = versions.findById(1L, firstDraft.id()).orElseThrow();
        service.publish(
                context(),
                new ContractTemplateVersionActionCommand(
                        firstDraft.id(), firstValidated.rowVersionNo(), "publish v1")
        );
        ContractTemplateVersion secondDraft = service.createDraft(
                context(), template.id(), "v2", "updated"
        );
        ContractTemplateVersion secondSaved = saveWithProof(secondDraft);
        service.validate(
                context(),
                new ContractTemplateVersionActionCommand(secondDraft.id(), secondSaved.rowVersionNo(), "validate v2")
        );
        ContractTemplateVersion secondValidated = versions.findById(1L, secondDraft.id()).orElseThrow();
        service.publish(
                context(),
                new ContractTemplateVersionActionCommand(
                        secondDraft.id(), secondValidated.rowVersionNo(), "publish v2")
        );
        ContractTemplateVersion historical = versions.findById(1L, firstDraft.id()).orElseThrow();

        ContractTemplateVersion restored = service.restoreHistoricalVersion(
                context(),
                template.id(),
                new ContractTemplateVersionActionCommand(
                        historical.id(), historical.rowVersionNo(), "rollback to v1"
                )
        );

        assertThat(restored.status()).isEqualTo(ContractTemplateVersionStatus.PUBLISHED);
        assertThat(restored.id()).isEqualTo(firstDraft.id());
        assertThat(restored.retiredAt()).isNull();
        assertThat(versions.findById(1L, secondDraft.id()).orElseThrow().status())
                .isEqualTo(ContractTemplateVersionStatus.RETIRED);
        ContractTemplate current = templates.findById(1L, template.id()).orElseThrow();
        assertThat(current.currentPublishedVersionId()).isEqualTo(firstDraft.id());
        assertThat(templates.changes)
                .extracting(ContractTemplateChange::action)
                .contains("RESTORE_PUBLISHED", "RETIRE");
    }

    @Test
    void restoringVersionRejectsNonHistoricalVersions() {
        ContractTemplate template = service.createTemplate(
                context(),
                new CreateContractTemplateCommand(
                        "SERVICE_AGREEMENT", "Service Agreement", "SERVICE_REQUEST", "Agreement"
                )
        );
        ContractTemplateVersion draft = service.createDraft(
                context(), template.id(), "v1", "initial", 8101L, 7101L, 9101L
        );

        assertThatThrownBy(() -> service.restoreHistoricalVersion(
                context(),
                template.id(),
                new ContractTemplateVersionActionCommand(draft.id(), draft.rowVersionNo(), "not historical")
        ))
                .isInstanceOf(ContractException.class)
                .extracting(error -> ((ContractException) error).errorCode())
                .isEqualTo("CONTRACT_TEMPLATE_VERSION_IMMUTABLE");
        assertThat(templates.findById(1L, template.id()).orElseThrow().currentPublishedVersionId()).isNull();
    }

    @Test
    void updatesTemplateMetadataWithoutChangingTemplateCodeOrPublishedPointer() {
        ContractTemplate template = service.createTemplate(
                context(),
                new CreateContractTemplateCommand(
                        "SERVICE_AGREEMENT", "Service Agreement", "SERVICE_REQUEST", "Agreement"
                )
        );

        ContractTemplate updated = service.updateTemplate(
                context(),
                new UpdateContractTemplateCommand(
                        template.id(), template.versionNo(), "服务协议", "SERVICE_REQUEST", "新版说明"
                )
        );

        assertThat(updated.templateCode()).isEqualTo("SERVICE_AGREEMENT");
        assertThat(updated.templateName()).isEqualTo("服务协议");
        assertThat(updated.description()).isEqualTo("新版说明");
        assertThat(updated.versionNo()).isEqualTo(template.versionNo() + 1);
        assertThat(templates.changes).extracting(ContractTemplateChange::action).contains("UPDATE_TEMPLATE");
    }

    @Test
    void disablesAndEnablesTemplatesWithOptimisticVersionChecks() {
        ContractTemplate template = service.createTemplate(
                context(),
                new CreateContractTemplateCommand(
                        "SERVICE_AGREEMENT", "Service Agreement", "SERVICE_REQUEST", "Agreement"
                )
        );

        ContractTemplate disabled = service.disableTemplate(context(), template.id(), template.versionNo(), "pause");
        ContractTemplate enabled = service.enableTemplate(context(), template.id(), disabled.versionNo(), "resume");

        assertThat(disabled.status()).isEqualTo(ContractTemplateStatus.DISABLED);
        assertThat(enabled.status()).isEqualTo(ContractTemplateStatus.DRAFT);
        assertThatThrownBy(() -> service.disableTemplate(context(), template.id(), template.versionNo(), "stale"))
                .isInstanceOf(ContractException.class)
                .extracting(error -> ((ContractException) error).errorCode())
                .isEqualTo("CONTRACT_TEMPLATE_VERSION_CONFLICT");
        assertThat(templates.changes).extracting(ContractTemplateChange::action)
                .contains("DISABLE_TEMPLATE", "ENABLE_TEMPLATE");
    }

    @Test
    void deletesOnlyDraftVersionsAndRejectsPublishedVersionDeletion() {
        ContractTemplate template = service.createTemplate(
                context(),
                new CreateContractTemplateCommand(
                        "SERVICE_AGREEMENT", "Service Agreement", "SERVICE_REQUEST", "Agreement"
                )
        );
        ContractTemplateVersion draft = service.createDraft(
                context(), template.id(), "v1", "initial", 8101L, 7101L, 9101L
        );

        service.deleteDraftVersion(context(), template.id(), draft.id(), draft.rowVersionNo(), "operator cleanup");

        assertThat(versions.findById(1L, draft.id())).isEmpty();
        assertThat(options.deletedVersionIds).containsExactly(draft.id());
        assertThat(templates.changes).extracting(ContractTemplateChange::action).contains("DELETE_DRAFT");

        ContractTemplateVersion published = service.createDraft(
                context(), template.id(), "v2", "replacement", 8101L, 7101L, 9101L
        );
        ContractTemplateVersion publishedVersion = published.markValidation(List.of(), 7001L, NOW).publish(7001L, NOW);
        versions.values.put(key(published.appId(), published.id()), publishedVersion);

        assertThatThrownBy(() -> service.deleteDraftVersion(
                context(), template.id(), published.id(), publishedVersion.rowVersionNo(), "cannot delete published"
        ))
                .isInstanceOf(ContractException.class)
                .extracting(error -> ((ContractException) error).errorCode())
                .isEqualTo("CONTRACT_TEMPLATE_VERSION_IMMUTABLE");
        assertThat(versions.findById(1L, published.id())).isPresent();
    }

    @Test
    void deletionPreservesGenuinePublicationActionsEvenAfterTheTemplateIsDisabled() {
        var template=service.createTemplate(context(),new CreateContractTemplateCommand("RETAIN_PUBLICATION","Retain publication","GENERIC","History"));
        var draft=service.createDraft(context(),template.id(),"v1","initial",8101L,7101L,9101L);
        var saved=saveWithProof(draft);
        service.validate(context(),new ContractTemplateVersionActionCommand(draft.id(),saved.rowVersionNo(),"validate"));
        var validated=versions.findById(1L,draft.id()).orElseThrow();
        var published=service.publish(context(),new ContractTemplateVersionActionCommand(validated.id(),validated.rowVersionNo(),"publish"));
        var current=templates.findById(1L,template.id()).orElseThrow();
        var disabled=service.disableTemplate(context(),current.id(),current.versionNo(),"disable");
        when(instances.countBySourceAppAndTemplate(1L,template.id())).thenReturn(0L);
        var history=List.copyOf(templates.changes);
        assertThatThrownBy(()->service.deleteTemplate(context(),template.id(),disabled.versionNo(),"delete"))
                .isInstanceOf(ContractException.class).extracting(error -> ((ContractException)error).errorCode())
                .isEqualTo("CONTRACT_TEMPLATE_HISTORY_RETAINED");
        assertThat(templates.findById(1L,template.id())).contains(disabled);
        assertThat(versions.findById(1L,published.id())).contains(published);
        assertThat(templates.changes).containsExactlyElementsOf(history);
    }

    @Test
    void deletesDisabledTemplateWhenNoBusinessInstanceReferencesIt() {
        ContractTemplate template = service.createTemplate(
                context(),
                new CreateContractTemplateCommand(
                        "SERVICE_AGREEMENT", "Service Agreement", "SERVICE_REQUEST", "Agreement"
                )
        );
        ContractTemplateVersion draft = service.createDraft(
                context(), template.id(), "v1", "initial", 8101L, 7101L, 9101L
        );
        ContractTemplate disabled = service.disableTemplate(context(), template.id(), template.versionNo(), "pause");
        when(instances.countBySourceAppAndTemplate(disabled.appId(), disabled.id())).thenReturn(0L);

        service.deleteTemplate(context(), disabled.id(), disabled.versionNo(), "cleanup disabled template");

        assertThat(templates.findById(1L, disabled.id())).isEmpty();
        assertThat(versions.findById(1L, draft.id())).isEmpty();
        assertThat(options.deletedVersionIds).contains(draft.id());
        assertThat(templates.deletedTemplateIds).containsExactly(disabled.id());
    }

    @Test
    void deleteTemplateRejectsActiveTemplatesAndDisabledTemplatesWithBusinessReferences() {
        ContractTemplate template = service.createTemplate(
                context(),
                new CreateContractTemplateCommand(
                        "SERVICE_AGREEMENT", "Service Agreement", "SERVICE_REQUEST", "Agreement"
                )
        );

        assertThatThrownBy(() -> service.deleteTemplate(context(), template.id(), template.versionNo(), "not disabled"))
                .isInstanceOf(ContractException.class)
                .extracting(error -> ((ContractException) error).errorCode())
                .isEqualTo("CONTRACT_TEMPLATE_VERSION_IMMUTABLE");

        ContractTemplate disabled = service.disableTemplate(context(), template.id(), template.versionNo(), "pause");
        when(instances.countBySourceAppAndTemplate(disabled.appId(), disabled.id())).thenReturn(1L);
        assertThatThrownBy(() -> service.deleteTemplate(
                context(), disabled.id(), disabled.versionNo(), "referenced"
        ))
                .isInstanceOf(ContractException.class)
                .extracting(error -> ((ContractException) error).errorCode())
                .isEqualTo("CONTRACT_TEMPLATE_IN_USE");
        assertThat(templates.findById(1L, disabled.id())).contains(disabled);
    }

    @Test
    void saveDraftRejectsUnknownSignerPropertiesIncludingProviderFields() {
        ContractTemplate template = service.createTemplate(
                context(),
                new CreateContractTemplateCommand("SERVICE_AGREEMENT", "Agreement", "SERVICE", null)
        );
        ContractTemplateVersion draft = service.createDraft(
                context(), template.id(), "v1", null, 8101L, 7101L, 9101L
        );
        SaveContractTemplateVersionCommand command = new SaveContractTemplateVersionCommand(
                draft.id(),
                draft.rowVersionNo(),
                draft.versionName(),
                8101L,
                7101L,
                9101L,
                "{\"type\":\"object\"}",
                "[{\"signerKey\":\"ourSide\",\"allowedSignerTypes\":[\"ORGANIZATION\"],"
                        + "\"signerRole\":\"OUR_SIDE_SIGNER\",\"source\":\"OUR_SIDE\","
                        + "\"signOrder\":1,\"required\":true,\"providerAccountId\":\"forbidden\"}]",
                "[]",
                "{}",
                EsignSignMode.SEQUENTIAL,
                7,
                true,
                List.of(new EntityOptionInput(1101L, true)),
                List.of(new SignerOptionInput(1301L, true)),
                List.of(new SealOptionInput(1401L, true)),
                "configured",
                null,
                null
        );

        assertThatThrownBy(() -> service.saveDraft(context(), command))
                .isInstanceOf(ContractException.class)
                .extracting(error -> ((ContractException) error).errorCode())
                .isEqualTo("CONTRACT_TEMPLATE_SCHEMA_INVALID");
    }

    @Test
    void saveDraftRequiresExplicitOccurrenceAndPdfBottomLeftOriginForNewSchema() {
        ContractTemplate template = service.createTemplate(
                context(), new CreateContractTemplateCommand("SERVICE_AGREEMENT", "Agreement", "SERVICE", null)
        );
        ContractTemplateVersion draft = service.createDraft(
                context(), template.id(), "v1", null, 8101L, 7101L, 9101L
        );

        assertThatThrownBy(() -> service.saveDraft(context(), saveCommandWithSchema(
                draft,
                keywordSchema().replace(",\"keywordOccurrence\":2", "")
        )))
                .isInstanceOf(ContractException.class)
                .extracting(error -> ((ContractException) error).errorCode())
                .isEqualTo("CONTRACT_TEMPLATE_SCHEMA_INVALID");

        assertThatThrownBy(() -> service.saveDraft(context(), saveCommandWithSchema(
                draft,
                "[{\"fieldKey\":\"seal\",\"signerKey\":\"ourSide\","
                        + "\"actionsBySignerType\":{\"ORGANIZATION\":\"ORG_SEAL\"},"
                        + "\"positionType\":\"COORDINATE\",\"pageNo\":1,\"x\":\"100\",\"y\":\"200\","
                        + "\"width\":\"120\",\"height\":\"60\",\"sealPurpose\":\"COMPANY_SEAL\"}]"
        )))
                .isInstanceOf(ContractException.class)
                .extracting(error -> ((ContractException) error).errorCode())
                .isEqualTo("CONTRACT_TEMPLATE_SCHEMA_INVALID");

        assertThatThrownBy(() -> service.saveDraft(context(), saveCommandWithSchema(
                draft,
                "[{\"fieldKey\":\"seal\",\"signerKey\":\"ourSide\","
                        + "\"actionsBySignerType\":{\"ORGANIZATION\":\"ORG_SEAL\"},"
                        + "\"positionType\":\"COORDINATE\",\"pageNo\":1,\"x\":\"100\",\"y\":\"200\","
                        + "\"width\":\"120\",\"height\":\"60\",\"sealPurpose\":\"COMPANY_SEAL\","
                        + "\"keywordOccurrence\":null,\"coordinateOrigin\":\"UNSUPPORTED\"}]"
        )))
                .isInstanceOf(ContractException.class)
                .extracting(error -> ((ContractException) error).errorCode())
                .isEqualTo("CONTRACT_TEMPLATE_SCHEMA_INVALID");
    }

    @Test
    void saveDraftPreservesExplicitKeywordOccurrence() {
        ContractTemplate template = service.createTemplate(
                context(), new CreateContractTemplateCommand("SERVICE_AGREEMENT", "Agreement", "SERVICE", null)
        );
        ContractTemplateVersion draft = service.createDraft(
                context(), template.id(), "v1", null, 8101L, 7101L, 9101L
        );

        ContractTemplateVersion saved = saveWithProof(draft);

        assertThat(saved.signFieldSchema()).singleElement().satisfies(field -> {
            assertThat(field.keywordOccurrence()).isEqualTo(2);
            assertThat(field.coordinateOrigin()).isNull();
        });
    }

    @Test
    void saveDraftAcceptsExplicitPdfBottomLeftOrigin() {
        ContractTemplate template = service.createTemplate(
                context(), new CreateContractTemplateCommand("SERVICE_AGREEMENT", "Agreement", "SERVICE", null)
        );
        ContractTemplateVersion draft = service.createDraft(
                context(), template.id(), "v1", null, 8101L, 7101L, 9101L
        );

        SaveContractTemplateVersionCommand command = saveCommandWithSchema(
                draft,
                "[{\"fieldKey\":\"seal\",\"signerKey\":\"ourSide\","
                        + "\"actionsBySignerType\":{\"ORGANIZATION\":\"ORG_SEAL\"},"
                        + "\"positionType\":\"COORDINATE\",\"pageNo\":1,\"x\":\"100\",\"y\":\"200\","
                        + "\"width\":\"120\",\"height\":\"60\",\"sealPurpose\":\"COMPANY_SEAL\","
                        + "\"keywordOccurrence\":null,\"coordinateOrigin\":\"PDF_BOTTOM_LEFT\"}]"
        );
        stubProof(draft, command, coordinateProof(draft, command, "a".repeat(64)));
        ContractTemplateVersion saved = service.saveDraft(context(), command);

        assertThat(saved.signFieldSchema()).singleElement().satisfies(field -> {
            assertThat(field.keywordOccurrence()).isNull();
            assertThat(field.coordinateOrigin()).isEqualTo(CoordinateOrigin.PDF_BOTTOM_LEFT);
        });
    }

    @Test
    void validPreviewProofNormalizesLayoutAndPersistsCompleteBaselineAndVersionName() {
        ContractTemplate template = service.createTemplate(
                context(), new CreateContractTemplateCommand("SERVICE_AGREEMENT", "Agreement", "SERVICE", null)
        );
        ContractTemplateVersion draft = service.createDraft(
                context(), template.id(), "v1", null, 8101L, 7101L, 9101L
        );
        SaveContractTemplateVersionCommand command = saveCommand(
                draft, "v1 reviewed", PREVIEW_ID, PDF_CHECKSUM
        );
        SavePreviewProof proof = keywordProof(draft, command, PDF_CHECKSUM);
        stubProof(draft, command, proof);

        ContractTemplateVersion saved = service.saveDraft(context(), command);

        assertThat(saved.versionName()).isEqualTo("v1 reviewed");
        assertThat(saved.previewInputHash()).isEqualTo(proof.inputHash());
        assertThat(saved.previewPdfChecksum()).isEqualTo(PDF_CHECKSUM);
        assertThat(saved.previewPageCount()).isEqualTo(1);
        assertThat(saved.previewedAt()).isEqualTo(NOW);
        assertThat(saved.signFieldSchema()).singleElement()
                .extracting(ContractSignFieldDefinition::keywordOccurrence)
                .isEqualTo(2);
    }

    @Test
    void soleKeywordMatchIsSavedAsExplicitOccurrenceOne() {
        ContractTemplate template = service.createTemplate(
                context(), new CreateContractTemplateCommand("SERVICE_AGREEMENT", "Agreement", "SERVICE", null)
        );
        ContractTemplateVersion draft = service.createDraft(
                context(), template.id(), "v1", null, 8101L, 7101L, 9101L
        );
        SaveContractTemplateVersionCommand command = saveCommandWithSchema(
                draft,
                keywordSchema().replace("\"keywordOccurrence\":2", "\"keywordOccurrence\":1")
        );
        stubProof(draft, command, keywordProof(draft, command, PDF_CHECKSUM, 1, 1));

        ContractTemplateVersion saved = service.saveDraft(context(), command);

        assertThat(saved.signFieldSchema()).singleElement()
                .extracting(ContractSignFieldDefinition::keywordOccurrence)
                .isEqualTo(1);
    }

    @Test
    void templateVersionRejectsPartialOrMalformedPreviewBaselines() {
        ContractTemplateVersion draft = ContractTemplateVersion.draft(
                3201L, 1L, 3101L, 1, "v1", 8101L, 7101L, 9101L, 7001L, NOW
        );

        assertThatThrownBy(() -> copyWithBaseline(draft, PDF_CHECKSUM, null, 1, NOW))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> copyWithBaseline(draft, "ABC", PDF_CHECKSUM, 1, NOW))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> copyWithBaseline(draft, PDF_CHECKSUM, "A".repeat(64), 1, NOW))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> copyWithBaseline(draft, PDF_CHECKSUM, PDF_CHECKSUM, 0, NOW))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> copyWithBaseline(draft, PDF_CHECKSUM, PDF_CHECKSUM, 1, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(draft.hasPreviewBaseline()).isFalse();
        assertThat(copyWithBaseline(draft, PDF_CHECKSUM, PDF_CHECKSUM, 1, NOW).hasPreviewBaseline()).isTrue();
    }

    @Test
    void metadataOnlySavePreservesBaselineWithoutPreviewLookup() {
        ContractTemplate template = service.createTemplate(
                context(), new CreateContractTemplateCommand("SERVICE_AGREEMENT", "Agreement", "SERVICE", null)
        );
        ContractTemplateVersion draft = service.createDraft(
                context(), template.id(), "v1", null, 8101L, 7101L, 9101L
        );
        ContractTemplateVersion baseline = saveWithProof(draft);
        clearInvocations(previewService);

        SaveContractTemplateVersionCommand metadataOnly = new SaveContractTemplateVersionCommand(
                baseline.id(), baseline.rowVersionNo(), "metadata changed", 8101L, 7101L, 9101L,
                "{\"type\":\"object\",\"title\":\"changed\"}",
                "[{\"signerKey\":\"ourSide2\",\"allowedSignerTypes\":[\"PERSON\"],"
                        + "\"signerRole\":\"APPROVER\",\"source\":\"OUR_SIDE\","
                        + "\"signOrder\":2,\"required\":false}]",
                keywordSchema()
                        .replace("\"signerKey\":\"ourSide\"", "\"signerKey\":\"ourSide2\"")
                        .replace("\"ORGANIZATION\":\"ORG_SEAL\"", "\"PERSON\":\"PERSON_SIGNATURE\"")
                        .replace("\"sealPurpose\":\"COMPANY_SEAL\"", "\"sealPurpose\":\"APPROVAL\""),
                "{}", EsignSignMode.PARALLEL, 14, false,
                List.of(new EntityOptionInput(1102L, true)),
                List.of(new SignerOptionInput(1302L, true)),
                List.of(new SealOptionInput(1402L, true)),
                "metadata and policy changed", null, null
        );

        ContractTemplateVersion saved = service.saveDraft(context(), metadataOnly);

        assertThat(saved.versionName()).isEqualTo("metadata changed");
        assertThat(saved.previewInputHash()).isEqualTo(baseline.previewInputHash());
        assertThat(saved.previewPdfChecksum()).isEqualTo(baseline.previewPdfChecksum());
        assertThat(saved.previewPageCount()).isEqualTo(baseline.previewPageCount());
        assertThat(saved.previewedAt()).isEqualTo(baseline.previewedAt());
        assertThat(saved.signingPolicy().signMode()).isEqualTo(EsignSignMode.PARALLEL);
        assertThat(saved.signerSchema()).singleElement()
                .extracting(io.saasforge.contract.domain.ContractSignerDefinition::signerKey)
                .isEqualTo("ourSide2");
        verify(previewService, never()).requireAvailableForSave(any(), any(), any(), anyLong(), any());
    }

    @Test
    void metadataOnlySaveStillRunsStructuralAndOptionValidationBeforeWriting() {
        ContractTemplate template = service.createTemplate(
                context(), new CreateContractTemplateCommand("SERVICE_AGREEMENT", "Agreement", "SERVICE", null)
        );
        ContractTemplateVersion draft = service.createDraft(
                context(), template.id(), "v1", null, 8101L, 7101L, 9101L
        );
        ContractTemplateVersion baseline = saveWithProof(draft);
        clearInvocations(previewService);
        when(validator.validateForSave(any())).thenReturn(ContractTemplateValidationResult.invalid(List.of(
                "signing option belongs to another App"
        )));

        assertThatThrownBy(() -> service.saveDraft(
                context(), saveCommand(baseline, "metadata changed", null, null)
        ))
                .isInstanceOf(ContractException.class)
                .extracting(error -> ((ContractException) error).errorCode())
                .isEqualTo("CONTRACT_TEMPLATE_SCHEMA_INVALID");

        assertThat(versions.findById(1L, baseline.id()).orElseThrow()).isEqualTo(baseline);
        verify(previewService, never()).requireAvailableForSave(any(), any(), any(), anyLong(), any());
    }

    @Test
    void layoutChangeAndPartialProofAreRejectedBeforeAnyWrite() {
        ContractTemplate template = service.createTemplate(
                context(), new CreateContractTemplateCommand("SERVICE_AGREEMENT", "Agreement", "SERVICE", null)
        );
        ContractTemplateVersion draft = service.createDraft(
                context(), template.id(), "v1", null, 8101L, 7101L, 9101L
        );

        assertThatThrownBy(() -> service.saveDraft(
                context(), saveCommand(draft, "v1", null, null)
        ))
                .isInstanceOf(ContractException.class)
                .extracting(error -> ((ContractException) error).errorCode())
                .isEqualTo("CONTRACT_TEMPLATE_PREVIEW_STALE");
        assertThat(versions.findById(1L, draft.id()).orElseThrow().rowVersionNo()).isZero();

        assertThatThrownBy(() -> service.saveDraft(
                context(), saveCommand(draft, "v1", PREVIEW_ID, null)
        ))
                .isInstanceOf(ContractException.class)
                .extracting(error -> ((ContractException) error).errorCode())
                .isEqualTo("CONTRACT_TEMPLATE_PREVIEW_STALE");
        verify(previewService, never()).requireAvailableForSave(any(), any(), any(), anyLong(), any());
    }

    @Test
    void staleRowIsRejectedBeforePreviewOrAnyWrite() {
        ContractTemplate template = service.createTemplate(
                context(), new CreateContractTemplateCommand("SERVICE_AGREEMENT", "Agreement", "SERVICE", null)
        );
        ContractTemplateVersion draft = service.createDraft(
                context(), template.id(), "v1", null, 8101L, 7101L, 9101L
        );
        SaveContractTemplateVersionCommand stale = copyCommand(
                saveCommand(draft, "v1", PREVIEW_ID, PDF_CHECKSUM),
                draft.id(),
                draft.rowVersionNo() + 1,
                draft.versionName(),
                draft.documentTemplateId(),
                draft.documentMappingId(),
                "{}",
                keywordSchema(),
                PREVIEW_ID,
                PDF_CHECKSUM
        );

        assertThatThrownBy(() -> service.saveDraft(context(), stale))
                .isInstanceOf(ContractException.class)
                .extracting(error -> ((ContractException) error).errorCode())
                .isEqualTo("CONTRACT_TEMPLATE_VERSION_CONFLICT");
        assertThat(versions.findById(1L, draft.id()).orElseThrow()).isEqualTo(draft);
        verify(previewService, never()).requireAvailableForSave(any(), any(), any(), anyLong(), any());
    }

    @Test
    void coordinateOnlyChangeUsesServerPagesEvenWhenDigestIsUnchanged() {
        ContractTemplate template = service.createTemplate(
                context(), new CreateContractTemplateCommand("SERVICE_AGREEMENT", "Agreement", "SERVICE", null)
        );
        ContractTemplateVersion draft = service.createDraft(
                context(), template.id(), "v1", null, 8101L, 7101L, 9101L
        );
        SaveContractTemplateVersionCommand first = saveCommandWithSchema(
                draft, coordinateSchema("100")
        );
        SavePreviewProof firstProof = coordinateProof(draft, first, PDF_CHECKSUM);
        stubProof(draft, first, firstProof);
        ContractTemplateVersion baseline = service.saveDraft(context(), first);

        SaveContractTemplateVersionCommand changed = saveCommandWithSchema(
                baseline, coordinateSchema("500")
        );
        SavePreviewProof staleGeometryProof = new SavePreviewProof(
                101L, 1L, template.id(), baseline.id(), baseline.rowVersionNo(), 9901L, PREVIEW_ID,
                firstProof.inputHash(), PDF_CHECKSUM, 1,
                List.of(new ContractPdfDocument.Page(1, "595", "842", 0)),
                List.of(), NOW.minusSeconds(60), NOW.minusSeconds(60), NOW.plusSeconds(3600)
        );
        stubProof(baseline, changed, staleGeometryProof);

        assertThatThrownBy(() -> service.saveDraft(context(), changed))
                .isInstanceOf(ContractException.class)
                .extracting(error -> ((ContractException) error).errorCode())
                .isEqualTo("CONTRACT_SIGN_FIELD_OUT_OF_BOUNDS");
        assertThat(versions.findById(1L, baseline.id()).orElseThrow()).isEqualTo(baseline);
    }

    @Test
    void malformedNonContinuousProofPagesAreRejectedBeforeAnyWrite() {
        ContractTemplate template = service.createTemplate(
                context(), new CreateContractTemplateCommand("SERVICE_AGREEMENT", "Agreement", "SERVICE", null)
        );
        ContractTemplateVersion draft = service.createDraft(
                context(), template.id(), "v1", null, 8101L, 7101L, 9101L
        );
        SaveContractTemplateVersionCommand command = saveCommand(
                draft, draft.versionName(), PREVIEW_ID, PDF_CHECKSUM
        );
        SavePreviewProof valid = keywordProof(draft, command, PDF_CHECKSUM);
        SavePreviewProof malformed = new SavePreviewProof(
                valid.tenantId(), valid.appId(), valid.templateId(), valid.templateVersionId(),
                valid.templateRowVersionNo(), valid.jobId(), valid.previewId(), valid.inputHash(),
                valid.pdfChecksum(), 1,
                List.of(new ContractPdfDocument.Page(2, "595", "842", 0)),
                List.of(new ContractPdfDocument.FieldKeywordMatches(
                        "seal", "Company Seal", List.of(
                                new ContractPdfDocument.KeywordMatch(1, 2, "50", "200"),
                                new ContractPdfDocument.KeywordMatch(2, 2, "100", "200")
                        )
                )),
                valid.finishedAt(), valid.boundAt(), valid.expiresAt()
        );
        stubProof(draft, command, malformed);

        assertThatThrownBy(() -> service.saveDraft(context(), command))
                .isInstanceOf(ContractException.class)
                .extracting(error -> ((ContractException) error).errorCode())
                .isEqualTo("CONTRACT_PREVIEW_PDF_INVALID");
        assertThat(versions.findById(1L, draft.id()).orElseThrow()).isEqualTo(draft);
    }

    @Test
    void everyLayoutInputRequiresProofWhenChangedEvenIfTheDigestIgnoresCoordinates() {
        ContractTemplate keywordTemplate = service.createTemplate(
                context(), new CreateContractTemplateCommand("KEYWORD_AGREEMENT", "Keyword", "SERVICE", null)
        );
        ContractTemplateVersion keywordDraft = service.createDraft(
                context(), keywordTemplate.id(), "v1", null, 8101L, 7101L, 9101L
        );
        ContractTemplateVersion keywordBaseline = saveWithProof(keywordDraft);
        SaveContractTemplateVersionCommand keyword = saveCommand(
                keywordBaseline, keywordBaseline.versionName(), null, null
        );
        List<SaveContractTemplateVersionCommand> keywordChanges = List.of(
                copyCommand(keyword, 8102L, keyword.documentMappingId(), keyword.sampleDataJson(),
                        keyword.signFieldSchemaJson(), null, null),
                copyCommand(keyword, keyword.documentTemplateId(), 9102L, keyword.sampleDataJson(),
                        keyword.signFieldSchemaJson(), null, null),
                copyCommand(keyword, keyword.documentTemplateId(), keyword.documentMappingId(),
                        "{\"customer\":\"changed\"}", keyword.signFieldSchemaJson(), null, null),
                copyCommand(keyword, keyword.documentTemplateId(), keyword.documentMappingId(),
                        keyword.sampleDataJson(), keyword.signFieldSchemaJson().replace("\"120\"", "\"121\""),
                        null, null),
                copyCommand(keyword, keyword.documentTemplateId(), keyword.documentMappingId(),
                        keyword.sampleDataJson(), keyword.signFieldSchemaJson().replace("\"60\"", "\"61\""),
                        null, null),
                copyCommand(keyword, keyword.documentTemplateId(), keyword.documentMappingId(),
                        keyword.sampleDataJson(), keyword.signFieldSchemaJson().replace("Company Seal", "Seal Here"),
                        null, null),
                copyCommand(keyword, keyword.documentTemplateId(), keyword.documentMappingId(),
                        keyword.sampleDataJson(), keyword.signFieldSchemaJson()
                                .replace("\"keywordOffsetX\":\"0\"", "\"keywordOffsetX\":\"1\""), null, null),
                copyCommand(keyword, keyword.documentTemplateId(), keyword.documentMappingId(),
                        keyword.sampleDataJson(), keyword.signFieldSchemaJson()
                                .replace("\"keywordOffsetY\":\"0\"", "\"keywordOffsetY\":\"1\""), null, null),
                copyCommand(keyword, keyword.documentTemplateId(), keyword.documentMappingId(),
                        keyword.sampleDataJson(), keyword.signFieldSchemaJson()
                                .replace("\"keywordOccurrence\":2", "\"keywordOccurrence\":1"), null, null),
                copyCommand(keyword, keyword.documentTemplateId(), keyword.documentMappingId(),
                        keyword.sampleDataJson(), coordinateSchema("100"), null, null)
        );
        clearInvocations(previewService);
        keywordChanges.forEach(command -> assertPreviewStale(command, keywordBaseline));
        verify(previewService, never()).requireAvailableForSave(any(), any(), any(), anyLong(), any());

        ContractTemplate coordinateTemplate = service.createTemplate(
                context(), new CreateContractTemplateCommand("COORDINATE_AGREEMENT", "Coordinate", "SERVICE", null)
        );
        ContractTemplateVersion coordinateDraft = service.createDraft(
                context(), coordinateTemplate.id(), "v1", null, 8101L, 7101L, 9101L
        );
        SaveContractTemplateVersionCommand initialCoordinate = saveCommandWithSchema(
                coordinateDraft, coordinateSchema("100")
        );
        stubProof(
                coordinateDraft,
                initialCoordinate,
                coordinateProof(coordinateDraft, initialCoordinate, PDF_CHECKSUM)
        );
        ContractTemplateVersion coordinateBaseline = service.saveDraft(context(), initialCoordinate);
        SaveContractTemplateVersionCommand coordinate = copyCommand(
                initialCoordinate,
                coordinateBaseline.id(),
                coordinateBaseline.rowVersionNo(),
                coordinateBaseline.versionName(),
                coordinateBaseline.documentTemplateId(),
                coordinateBaseline.documentMappingId(),
                coordinateBaseline.sampleData().isEmpty() ? "{}" : initialCoordinate.sampleDataJson(),
                coordinateSchema("100"),
                null,
                null
        );
        List<SaveContractTemplateVersionCommand> coordinateChanges = List.of(
                copyCommand(coordinate, coordinate.documentTemplateId(), coordinate.documentMappingId(),
                        coordinate.sampleDataJson(), coordinate.signFieldSchemaJson().replace("\"pageNo\":1", "\"pageNo\":2"),
                        null, null),
                copyCommand(coordinate, coordinate.documentTemplateId(), coordinate.documentMappingId(),
                        coordinate.sampleDataJson(), coordinateSchema("101"), null, null),
                copyCommand(coordinate, coordinate.documentTemplateId(), coordinate.documentMappingId(),
                        coordinate.sampleDataJson(), coordinate.signFieldSchemaJson().replace("\"y\":\"200\"", "\"y\":\"201\""),
                        null, null),
                copyCommand(coordinate, coordinate.documentTemplateId(), coordinate.documentMappingId(),
                        coordinate.sampleDataJson(), coordinate.signFieldSchemaJson().replace("\"width\":\"120\"", "\"width\":\"121\""),
                        null, null),
                copyCommand(coordinate, coordinate.documentTemplateId(), coordinate.documentMappingId(),
                        coordinate.sampleDataJson(), coordinate.signFieldSchemaJson().replace("\"height\":\"60\"", "\"height\":\"61\""),
                        null, null)
        );
        clearInvocations(previewService);
        coordinateChanges.forEach(command -> assertPreviewStale(command, coordinateBaseline));

        ContractTemplateVersion changedCoordinate = copyWithSignFields(
                coordinateBaseline,
                List.of(new ContractSignFieldDefinition(
                        "seal", "ourSide", Map.of(EsignSignerType.ORGANIZATION, EsignSignAction.ORG_SEAL),
                        EsignSignFieldPositionType.COORDINATE, 1, "101", "200", "120", "60",
                        null, null, null, "COMPANY_SEAL", null, CoordinateOrigin.PDF_BOTTOM_LEFT
                ))
        );
        versions.values.put(key(changedCoordinate.appId(), changedCoordinate.id()), changedCoordinate);
        assertPreviewStale(coordinate, changedCoordinate);
        verify(previewService, never()).requireAvailableForSave(any(), any(), any(), anyLong(), any());
    }

    @Test
    void completeProofInitializesAnUnchangedDraftWithoutABaseline() {
        ContractTemplate template = service.createTemplate(
                context(), new CreateContractTemplateCommand("SERVICE_AGREEMENT", "Agreement", "SERVICE", null)
        );
        ContractTemplateVersion draft = service.createDraft(
                context(), template.id(), "v1", null, 8101L, 7101L, 9101L
        );
        ContractTemplateVersion first = saveWithProof(draft);
        ContractTemplateVersion unpreviewed = copyWithBaseline(first, null, null, null, null);
        versions.values.put(key(unpreviewed.appId(), unpreviewed.id()), unpreviewed);
        SaveContractTemplateVersionCommand command = saveCommand(
                unpreviewed, "reviewed", PREVIEW_ID, "b".repeat(64)
        );
        SavePreviewProof proof = keywordProof(unpreviewed, command, "b".repeat(64));
        stubProof(unpreviewed, command, proof);

        ContractTemplateVersion refreshed = service.saveDraft(context(), command);

        assertThat(refreshed.previewInputHash()).isEqualTo(proof.inputHash());
        assertThat(refreshed.previewPdfChecksum()).isEqualTo("b".repeat(64));
        assertThat(refreshed.previewPageCount()).isEqualTo(1);
        assertThat(refreshed.versionName()).isEqualTo("reviewed");
    }

    @Test
    void staleHashWrongChecksumAndExpiredPreviewRejectAtomically() {
        ContractTemplate template = service.createTemplate(
                context(), new CreateContractTemplateCommand("SERVICE_AGREEMENT", "Agreement", "SERVICE", null)
        );
        ContractTemplateVersion draft = service.createDraft(
                context(), template.id(), "v1", null, 8101L, 7101L, 9101L
        );
        SaveContractTemplateVersionCommand command = saveCommand(
                draft, draft.versionName(), PREVIEW_ID, PDF_CHECKSUM
        );
        SavePreviewProof valid = keywordProof(draft, command, PDF_CHECKSUM);
        SavePreviewProof staleHash = copyProof(valid, "b".repeat(64), valid.pdfChecksum());
        stubProof(draft, command, staleHash);
        assertPreviewStale(command, draft);

        SaveContractTemplateVersionCommand wrongChecksum = copyCommand(
                command, command.documentTemplateId(), command.documentMappingId(), command.sampleDataJson(),
                command.signFieldSchemaJson(), PREVIEW_ID, "b".repeat(64)
        );
        stubProof(draft, wrongChecksum, valid);
        assertPreviewStale(wrongChecksum, draft);

        when(previewService.requireAvailableForSave(
                context(), draft.templateId(), draft.id(), draft.rowVersionNo(), PREVIEW_ID
        )).thenThrow(ContractException.templatePreviewExpired());
        assertThatThrownBy(() -> service.saveDraft(context(), command))
                .isInstanceOf(ContractException.class)
                .extracting(error -> ((ContractException) error).errorCode())
                .isEqualTo("CONTRACT_TEMPLATE_PREVIEW_EXPIRED");
        assertThat(versions.findById(1L, draft.id()).orElseThrow()).isEqualTo(draft);
    }

    @Test
    void proofDependentSaveReportsUnavailableButMetadataSaveDoesNotNeedPreviewBean() {
        ContractTemplate template = service.createTemplate(
                context(), new CreateContractTemplateCommand("SERVICE_AGREEMENT", "Agreement", "SERVICE", null)
        );
        ContractTemplateVersion draft = service.createDraft(
                context(), template.id(), "v1", null, 8101L, 7101L, 9101L
        );
        ContractTemplateVersion baseline = saveWithProof(draft);
        ContractTemplateApplicationService withoutPreview = new ContractTemplateApplicationService(
                templates, versions, options, validator, ids::incrementAndGet,
                Clock.fixed(NOW, ZoneOffset.UTC), new tools.jackson.databind.json.JsonMapper()
        );

        ContractTemplateVersion metadata = withoutPreview.saveDraft(
                context(), saveCommand(baseline, "metadata without preview", null, null)
        );
        SaveContractTemplateVersionCommand proofDependent = copyCommand(
                saveCommand(metadata, metadata.versionName(), PREVIEW_ID, PDF_CHECKSUM),
                8102L,
                metadata.documentMappingId(),
                "{}",
                keywordSchema(),
                PREVIEW_ID,
                PDF_CHECKSUM
        );

        assertThat(metadata.versionName()).isEqualTo("metadata without preview");
        assertThatThrownBy(() -> withoutPreview.saveDraft(context(), proofDependent))
                .isInstanceOf(ContractException.class)
                .extracting(error -> ((ContractException) error).errorCode())
                .isEqualTo("CONTRACT_PDF_CONVERSION_UNAVAILABLE");
        assertThat(versions.findById(1L, metadata.id()).orElseThrow()).isEqualTo(metadata);
    }

    @Test
    void proofDependentSaveReportsUnavailableWithLegacySynchronousPreviewBean() {
        ContractTemplatePreviewApplicationService synchronousPreview =
                new ContractTemplatePreviewApplicationService(
                        templates, versions, mock(ContractDocumentRenderPort.class)
                );
        ContractTemplateApplicationService withSynchronousPreview = new ContractTemplateApplicationService(
                templates,
                versions,
                options,
                validator,

               ids::incrementAndGet,
                Clock.fixed(NOW, ZoneOffset.UTC),
                new tools.jackson.databind.json.JsonMapper(),
                synchronousPreview,
                new ContractPdfLayoutValidator(),
                instances
        );
        ContractTemplate template = withSynchronousPreview.createTemplate(
                context(), new CreateContractTemplateCommand("SERVICE_AGREEMENT", "Agreement", "SERVICE", null)
        );
        ContractTemplateVersion draft = withSynchronousPreview.createDraft(
                context(), template.id(), "v1", null, 8101L, 7101L, 9101L
        );

        assertThatThrownBy(() -> withSynchronousPreview.saveDraft(
                context(), saveCommand(draft, "v1", PREVIEW_ID, PDF_CHECKSUM)
        ))
                .isInstanceOf(ContractException.class)
                .extracting(error -> ((ContractException) error).errorCode())
                .isEqualTo("CONTRACT_PDF_CONVERSION_UNAVAILABLE");
        assertThat(versions.findById(1L, draft.id()).orElseThrow()).isEqualTo(draft);
    }

    @Test
    void validateAndPublishRequireCurrentCompleteBaselineWithoutExternalLookup() {
        ContractTemplate template = service.createTemplate(
                context(), new CreateContractTemplateCommand("SERVICE_AGREEMENT", "Agreement", "SERVICE", null)
        );
        ContractTemplateVersion draft = service.createDraft(
                context(), template.id(), "v1", null, 8101L, 7101L, 9101L
        );

        assertThatThrownBy(() -> service.validate(
                context(), new ContractTemplateVersionActionCommand(draft.id(), draft.rowVersionNo(), "validate")
        ))
                .isInstanceOf(ContractException.class)
                .extracting(error -> ((ContractException) error).errorCode())
                .isEqualTo("CONTRACT_TEMPLATE_PREVIEW_STALE");

        ContractTemplateVersion saved = saveWithProof(draft);
        clearInvocations(previewService);
        assertThat(service.validate(
                context(), new ContractTemplateVersionActionCommand(saved.id(), saved.rowVersionNo(), "validate")
        ).valid()).isTrue();
        ContractTemplateVersion validated = versions.findById(1L, saved.id()).orElseThrow();
        ContractTemplateVersion published = service.publish(
                context(), new ContractTemplateVersionActionCommand(
                        validated.id(), validated.rowVersionNo(), "publish")
        );

        assertThat(published.status()).isEqualTo(ContractTemplateVersionStatus.PUBLISHED);
        verify(previewService, never()).requireAvailableForSave(any(), any(), any(), anyLong(), any());
    }

    @Test
    void publishRequiresLatestSuccessfulValidationAndValidateRejectsStaleBaselineDigest() {
        ContractTemplate template = service.createTemplate(
                context(), new CreateContractTemplateCommand("SERVICE_AGREEMENT", "Agreement", "SERVICE", null)
        );
        ContractTemplateVersion draft = service.createDraft(
                context(), template.id(), "v1", null, 8101L, 7101L, 9101L
        );
        ContractTemplateVersion saved = saveWithProof(draft);

        assertThatThrownBy(() -> service.publish(
                context(), new ContractTemplateVersionActionCommand(saved.id(), saved.rowVersionNo(), "publish")
        ))
                .isInstanceOf(ContractException.class)
                .extracting(error -> ((ContractException) error).errorCode())
                .isEqualTo("CONTRACT_TEMPLATE_VALIDATION_FAILED");

        ContractTemplateVersion stale = copyWithBaseline(
                saved, "b".repeat(64), saved.previewPdfChecksum(), saved.previewPageCount(), saved.previewedAt()
        );
        versions.values.put(key(stale.appId(), stale.id()), stale);
        assertThatThrownBy(() -> service.validate(
                context(), new ContractTemplateVersionActionCommand(stale.id(), stale.rowVersionNo(), "validate")
        ))
                .isInstanceOf(ContractException.class)
                .extracting(error -> ((ContractException) error).errorCode())
                .isEqualTo("CONTRACT_TEMPLATE_PREVIEW_STALE");
        assertThat(versions.findById(1L, stale.id()).orElseThrow()).isEqualTo(stale);
    }

    @Test
    void historicalPublishedVersionWithoutBaselineRemainsReadableAndCloneStartsFresh() {
        ContractTemplate template = service.createTemplate(
                context(), new CreateContractTemplateCommand("SERVICE_AGREEMENT", "Agreement", "SERVICE", null)
        );
        ContractTemplateVersion draft = service.createDraft(
                context(), template.id(), "v1", null, 8101L, 7101L, 9101L
        );
        ContractTemplateVersion saved = saveWithProof(draft);
        service.validate(
                context(), new ContractTemplateVersionActionCommand(saved.id(), saved.rowVersionNo(), "validate")
        );
        ContractTemplateVersion validated = versions.findById(1L, saved.id()).orElseThrow();
        ContractTemplateVersion published = service.publish(
                context(), new ContractTemplateVersionActionCommand(
                        validated.id(), validated.rowVersionNo(), "publish")
        );
        ContractTemplateVersion historical = copyWithBaseline(published, null, null, null, null);
        versions.values.put(key(historical.appId(), historical.id()), historical);

        assertThat(versions.findCurrentPublished(1L, template.id())).contains(historical);
        ContractTemplateVersion clone = service.createDraft(
                context(), template.id(), "v2", "operator clone"
        );
        assertThat(clone.status()).isEqualTo(ContractTemplateVersionStatus.DRAFT);
        assertThat(clone.documentTemplateId()).isEqualTo(historical.documentTemplateId());
        assertThat(clone.documentRevisionId()).isEqualTo(historical.documentRevisionId());
        assertThat(clone.signFieldSchema()).isEqualTo(historical.signFieldSchema());
        assertThat(clone.hasPreviewBaseline()).isFalse();

        assertThatThrownBy(() -> service.saveDraft(
                context(), saveCommand(historical, historical.versionName(), null, null)
        )).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> service.publish(
                context(), new ContractTemplateVersionActionCommand(
                        historical.id(), historical.rowVersionNo(), "republish")
        ))
                .isInstanceOf(ContractException.class)
                .extracting(error -> ((ContractException) error).errorCode())
                .isEqualTo("CONTRACT_TEMPLATE_PREVIEW_STALE");
    }

    @Test
    void newDraftWithoutDocumentPairClonesLatestDraftWhenTemplateHasNoPublishedVersionYet() {
        ContractTemplate template = service.createTemplate(
                context(), new CreateContractTemplateCommand("NEW_AGREEMENT", "Agreement", "SERVICE", null)
        );
        ContractTemplateVersion firstDraft = service.createDraft(
                context(), template.id(), "v1", "initial", 8101L, 7101L, 9101L
        );
        ContractTemplateVersion configured = saveWithProof(firstDraft);

        ContractTemplateVersion clone = service.createDraft(
                context(), template.id(), "v2", "inherit draft"
        );

        assertThat(clone.status()).isEqualTo(ContractTemplateVersionStatus.DRAFT);
        assertThat(clone.versionNo()).isEqualTo(2);
        assertThat(clone.documentTemplateId()).isEqualTo(configured.documentTemplateId());
        assertThat(clone.documentMappingId()).isEqualTo(configured.documentMappingId());
        assertThat(clone.signerSchema()).isEqualTo(configured.signerSchema());
        assertThat(clone.signFieldSchema()).isEqualTo(configured.signFieldSchema());
        assertThat(clone.sampleData()).isEqualTo(configured.sampleData());
        assertThat(clone.hasPreviewBaseline()).isFalse();
    }

    @Test
    void queriesTemplatesVersionsAndDocumentOptionsWithinCurrentApp() {
        ContractTemplate template = service.createTemplate(
                context(),
                new CreateContractTemplateCommand("SERVICE_AGREEMENT", "Agreement", "SERVICE", null)
        );
        ContractTemplateVersion version = service.createDraft(
                context(), template.id(), "v1", null, 8101L, 7101L, 9101L
        );
        ContractDocumentOptionCatalog options = new ContractDocumentOptionCatalog(List.of());
        var viewer = context();
        when(validator.documentOptions(viewer)).thenReturn(options);

        assertThat(service.listTemplates(context(), 1, 20).items()).containsExactly(template);
        assertThat(service.listVersions(context(), template.id(), 1, 20).items()).containsExactly(version);
        assertThat(service.documentOptions(viewer)).isSameAs(options);
        verify(validator).documentOptions(viewer);
    }

    @Test
    void versionActionsRejectMismatchedTemplateResourcePath() {
        ContractTemplate first = service.createTemplate(
                context(), new CreateContractTemplateCommand("FIRST_AGREEMENT", "First", "SERVICE", null)
        );
        ContractTemplate second = service.createTemplate(
                context(), new CreateContractTemplateCommand("SECOND_AGREEMENT", "Second", "SERVICE", null)
        );
        ContractTemplateVersion version = service.createDraft(
                context(), first.id(), "v1", null, 8101L, 7101L, 9101L
        );

        assertThatThrownBy(() -> service.saveDraft(context(), second.id(), saveCommand(version)))
                .isInstanceOf(ContractException.class)
                .extracting(error -> ((ContractException) error).errorCode())
                .isEqualTo("CONTRACT_TEMPLATE_NOT_FOUND");
    }

    private static SaveContractTemplateVersionCommand saveCommand(ContractTemplateVersion version) {
        return saveCommand(version, version.versionName(), null, null);
    }

    private static SaveContractTemplateVersionCommand saveCommand(
            ContractTemplateVersion version,
            String versionName,
            String previewId,
            String previewPdfChecksum
    ) {
        return saveCommandWithSchema(
                version, keywordSchema(), versionName, previewId, previewPdfChecksum
        );
    }

    private static SaveContractTemplateVersionCommand saveCommandWithSchema(
            ContractTemplateVersion version,
            String signFieldSchema
    ) {
        return saveCommandWithSchema(
                version, signFieldSchema, version.versionName(), PREVIEW_ID, PDF_CHECKSUM
        );
    }

    private static SaveContractTemplateVersionCommand saveCommandWithSchema(
            ContractTemplateVersion version,
            String signFieldSchema,
            String versionName,
            String previewId,
            String previewPdfChecksum
    ) {
        return new SaveContractTemplateVersionCommand(
                version.id(),
                version.rowVersionNo(),
                versionName,
                8101L,
                7101L,
                9101L,
                "{\"type\":\"object\"}",
                "[{\"signerKey\":\"ourSide\",\"allowedSignerTypes\":[\"ORGANIZATION\"],"
                        + "\"signerRole\":\"OUR_SIDE_SIGNER\",\"source\":\"OUR_SIDE\","
                        + "\"signOrder\":1,\"required\":true}]",
                signFieldSchema,
                "{}",
                EsignSignMode.SEQUENTIAL,
                7,
                true,
                List.of(new EntityOptionInput(1101L, true)),
                List.of(new SignerOptionInput(1301L, true)),
                List.of(new SealOptionInput(1401L, true)),
                "configured",
                previewId,
                previewPdfChecksum
        );
    }

    private static SaveContractTemplateVersionCommand copyCommand(
            SaveContractTemplateVersionCommand source,
            Long documentTemplateId,
            Long documentMappingId,
            String sampleDataJson,
            String signFieldSchemaJson,
            String previewId,
            String previewPdfChecksum
    ) {
        return copyCommand(
                source,
                source.versionId(),
                source.rowVersionNo(),
                source.versionName(),
                documentTemplateId,
                documentMappingId,
                sampleDataJson,
                signFieldSchemaJson,
                previewId,
                previewPdfChecksum
        );
    }

    private static SaveContractTemplateVersionCommand copyCommand(
            SaveContractTemplateVersionCommand source,
            Long versionId,
            long rowVersionNo,
            String versionName,
            Long documentTemplateId,
            Long documentMappingId,
            String sampleDataJson,
            String signFieldSchemaJson,
            String previewId,
            String previewPdfChecksum
    ) {
        return new SaveContractTemplateVersionCommand(
                versionId,
                rowVersionNo,
                versionName,
                documentTemplateId,
                7101L,
                documentMappingId,
                source.variableSchemaJson(),
                source.signerSchemaJson(),
                signFieldSchemaJson,
                sampleDataJson,
                source.signMode(),
                source.signDeadlineDays(),
                source.allowRuntimeSelection(),
                source.entityOptions(),
                source.signerOptions(),
                source.sealOptions(),
                source.changeSummary(),
                previewId,
                previewPdfChecksum
        );
    }

    private ContractTemplateVersion saveWithProof(ContractTemplateVersion version) {
        SaveContractTemplateVersionCommand command = saveCommand(
                version, version.versionName(), PREVIEW_ID, PDF_CHECKSUM
        );
        stubProof(version, command, keywordProof(version, command, PDF_CHECKSUM));
        return service.saveDraft(context(), command);
    }

    private void stubProof(
            ContractTemplateVersion version,
            SaveContractTemplateVersionCommand command,
            SavePreviewProof proof
    ) {
        when(previewService.requireAvailableForSave(
                context(), version.templateId(), version.id(), version.rowVersionNo(), command.previewId()
        )).thenReturn(proof);
    }

    private void assertPreviewStale(
            SaveContractTemplateVersionCommand command,
            ContractTemplateVersion expectedStored
    ) {
        assertThatThrownBy(() -> service.saveDraft(context(), command))
                .isInstanceOf(ContractException.class)
                .extracting(error -> ((ContractException) error).errorCode())
                .isEqualTo("CONTRACT_TEMPLATE_PREVIEW_STALE");
        assertThat(versions.findById(expectedStored.appId(), expectedStored.id()).orElseThrow())
                .isEqualTo(expectedStored);
    }

    private static SavePreviewProof keywordProof(
            ContractTemplateVersion version,
            SaveContractTemplateVersionCommand command,
            String checksum
    ) {
        return keywordProof(version, command, checksum, 2, 2);
    }

    private static SavePreviewProof keywordProof(
            ContractTemplateVersion version,
            SaveContractTemplateVersionCommand command,
            String checksum,
            int occurrence,
            int matchCount
    ) {
        ContractSignFieldDefinition field = keywordField(occurrence);
        List<ContractPdfDocument.KeywordMatch> matches = java.util.stream.IntStream
                .rangeClosed(1, matchCount)
                .mapToObj(index -> new ContractPdfDocument.KeywordMatch(
                        index, 1, Integer.toString(index * 50), "200"))
                .toList();
        return new SavePreviewProof(
                101L,
                1L,
                version.templateId(),
                version.id(),
                version.rowVersionNo(),
                9901L,
                command.previewId(),
                ContractTemplatePreviewDigest.calculate(
                        1L, version.templateId(), version.id(), 8101L, 7101L, 9101L,
                        Map.of(), List.of(field)
                ),
                checksum,
                1,
                List.of(new ContractPdfDocument.Page(1, "595", "842", 0)),
                List.of(new ContractPdfDocument.FieldKeywordMatches(
                        "seal", "Company Seal", matches
                )),
                NOW.minusSeconds(60),
                NOW.minusSeconds(60),
                NOW.plusSeconds(3600)
        );
    }

    private static SavePreviewProof coordinateProof(
            ContractTemplateVersion version,
            SaveContractTemplateVersionCommand command,
            String checksum
    ) {
        return new SavePreviewProof(
                101L,
                1L,
                version.templateId(),
                version.id(),
                version.rowVersionNo(),
                9901L,
                command.previewId(),
                ContractTemplatePreviewDigest.calculate(
                        1L, version.templateId(), version.id(), 8101L, 7101L, 9101L,
                        Map.of(), List.of(coordinateField("100"))
                ),
                checksum,
                1,
                List.of(new ContractPdfDocument.Page(1, "595", "842", 0)),
                List.of(),
                NOW.minusSeconds(60),
                NOW.minusSeconds(60),
                NOW.plusSeconds(3600)
        );
    }

    private static SavePreviewProof copyProof(
            SavePreviewProof source,
            String inputHash,
            String pdfChecksum
    ) {
        return new SavePreviewProof(
                source.tenantId(), source.appId(), source.templateId(), source.templateVersionId(),
                source.templateRowVersionNo(), source.jobId(), source.previewId(), inputHash, pdfChecksum,
                source.pageCount(), source.pages(), source.keywordMatches(), source.finishedAt(),
                source.boundAt(), source.expiresAt()
        );
    }

    private static ContractSignFieldDefinition keywordField(int occurrence) {
        return new ContractSignFieldDefinition(
                "seal", "ourSide", Map.of(EsignSignerType.ORGANIZATION, EsignSignAction.ORG_SEAL),
                EsignSignFieldPositionType.KEYWORD, null, null, null, "120", "60",
                "Company Seal", "0", "0", "COMPANY_SEAL", occurrence, null
        );
    }

    private static ContractSignFieldDefinition coordinateField(String x) {
        return new ContractSignFieldDefinition(
                "seal", "ourSide", Map.of(EsignSignerType.ORGANIZATION, EsignSignAction.ORG_SEAL),
                EsignSignFieldPositionType.COORDINATE, 1, x, "200", "120", "60",
                null, null, null, "COMPANY_SEAL", null, CoordinateOrigin.PDF_BOTTOM_LEFT
        );
    }

    private static ContractTemplateVersion copyWithBaseline(
            ContractTemplateVersion source,
            String inputHash,
            String pdfChecksum,
            Integer pageCount,
            Instant previewedAt
    ) {
        return new ContractTemplateVersion(
                source.id(), source.appId(), source.templateId(), source.versionNo(), source.versionName(),
                source.status(), source.documentTemplateId(), 7101L, source.documentMappingId(), source.variableSchema(),
                source.signerSchema(), source.signFieldSchema(), source.sampleData(), source.validationStatus(),
                source.validationErrors(), source.changeSummary(), source.createdBy(), source.updatedBy(),
                source.submittedBy(), source.publishedBy(), source.retiredBy(), source.createdAt(), source.updatedAt(),
                source.submittedAt(), source.publishedAt(), source.retiredAt(), source.rowVersionNo(),
                inputHash, pdfChecksum, pageCount, previewedAt, source.signingPolicy(), source.signingOptions()
        );
    }

    private static ContractTemplateVersion copyWithSignFields(
            ContractTemplateVersion source,
            List<ContractSignFieldDefinition> fields
    ) {
        return new ContractTemplateVersion(
                source.id(), source.appId(), source.templateId(), source.versionNo(), source.versionName(),
                source.status(), source.documentTemplateId(), 7101L, source.documentMappingId(), source.variableSchema(),
                source.signerSchema(), fields, source.sampleData(), source.validationStatus(),
                source.validationErrors(), source.changeSummary(), source.createdBy(), source.updatedBy(),
                source.submittedBy(), source.publishedBy(), source.retiredBy(), source.createdAt(), source.updatedAt(),
                source.submittedAt(), source.publishedAt(), source.retiredAt(), source.rowVersionNo(),
                source.previewInputHash(), source.previewPdfChecksum(), source.previewPageCount(), source.previewedAt(),
                source.signingPolicy(), source.signingOptions()
        );
    }

    private static String keywordSchema() {
        return "[{\"fieldKey\":\"seal\",\"signerKey\":\"ourSide\","
                + "\"actionsBySignerType\":{\"ORGANIZATION\":\"ORG_SEAL\"},"
                + "\"positionType\":\"KEYWORD\",\"pageNo\":null,\"x\":null,\"y\":null,"
                + "\"width\":\"120\",\"height\":\"60\",\"keyword\":\"Company Seal\","
                + "\"keywordOffsetX\":\"0\",\"keywordOffsetY\":\"0\","
                + "\"sealPurpose\":\"COMPANY_SEAL\",\"keywordOccurrence\":2,\"coordinateOrigin\":null}]";
    }

    private static String coordinateSchema(String x) {
        return "[{\"fieldKey\":\"seal\",\"signerKey\":\"ourSide\","
                + "\"actionsBySignerType\":{\"ORGANIZATION\":\"ORG_SEAL\"},"
                + "\"positionType\":\"COORDINATE\",\"pageNo\":1,\"x\":\"" + x + "\","
                + "\"y\":\"200\",\"width\":\"120\",\"height\":\"60\","
                + "\"sealPurpose\":\"COMPANY_SEAL\",\"keywordOccurrence\":null,"
                + "\"coordinateOrigin\":\"PDF_BOTTOM_LEFT\"}]";
    }

    private static SecurityContext context() {
        return new SecurityContext(
                new TenantContext(101L, "tenant-101", "ADMIN", "Tenant 101", 0),
                new AppContext(1L, "platform", "Platform Console", 0),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 7001L, "Admin", "INTERNAL"),
                Set.of("CONTRACT_ADMIN"),
                Set.of("contract:template:manage"),
                List.of(),
                "trace-contract-template"
        );
    }

    private static String key(Long appId, Long id) {
        return appId + ":" + id;
    }

    private static final class TemplateRepository implements ContractTemplateRepository {
        private final Map<String, ContractTemplate> values = new LinkedHashMap<>();
        private final List<ContractTemplateChange> changes = new ArrayList<>();
        private final List<Long> deletedTemplateIds = new ArrayList<>();

        @Override
        public Optional<ContractTemplate> findById(Long appId, Long templateId) {
            return Optional.ofNullable(values.get(key(appId, templateId)));
        }

        @Override
        public Optional<ContractTemplate> findByCode(Long appId, String templateCode) {
            return values.values().stream()
                    .filter(value -> value.appId().equals(appId) && value.templateCode().equals(templateCode))
                    .findFirst();
        }

        @Override
        public List<ContractTemplate> findPage(Long appId, long offset, int limit) {
            return values.values().stream()
                    .filter(value -> value.appId().equals(appId))
                    .skip(offset)
                    .limit(limit)
                    .toList();
        }

        @Override
        public long count(Long appId) {
            return values.values().stream().filter(value -> value.appId().equals(appId)).count();
        }

        @Override
        public void insert(ContractTemplate template) {
            values.put(key(template.appId(), template.id()), template);
        }

        @Override
        public boolean update(ContractTemplate template, long expectedVersionNo) {
            ContractTemplate current = values.get(key(template.appId(), template.id()));
            if (current == null || current.versionNo() != expectedVersionNo) {
                return false;
            }
            values.put(key(template.appId(), template.id()), template);
            return true;
        }

        @Override
        public void appendChange(ContractTemplateChange change) {
            changes.add(change);
        }

        @Override
        public void detachChangeVersion(Long appId, Long templateId, Long versionId) {
            changes.replaceAll(change -> change.appId().equals(appId)
                    && change.templateId().equals(templateId)
                    && versionId.equals(change.versionId())
                    ? new ContractTemplateChange(
                            change.id(),
                            change.appId(),
                            change.templateId(),
                            null,
                            change.action(),
                            change.operatorId(),
                            change.snapshot(),
                            change.reason(),
                            change.createdAt()
                    )
                    : change);
        }

        @Override
        public boolean detachCurrentPublishedVersion(Long appId, Long templateId, long expectedVersionNo) {
            ContractTemplate current = values.get(key(appId, templateId));
            if (current == null || current.versionNo() != expectedVersionNo) {
                return false;
            }
            values.put(key(appId, templateId), new ContractTemplate(
                    current.id(),
                    current.appId(),
                    current.templateCode(),
                    current.templateName(),
                    current.bizScene(),
                    current.status(),
                    null,
                    current.description(),
                    current.createdBy(),
                    current.updatedBy(),
                    current.createdAt(),
                    current.updatedAt(),
                    current.versionNo()
            ));
            return true;
        }

        @Override
        public boolean hasRetainedHistory(Long appId, Long templateId) {
            return changes.stream().anyMatch(value -> value.appId().equals(appId) && value.templateId().equals(templateId)
                    && Set.of("PUBLISH", "RESTORE_PUBLISHED").contains(value.action()));
        }

        @Override
        public void deleteChanges(Long appId, Long templateId) {
            changes.removeIf(change -> change.appId().equals(appId) && change.templateId().equals(templateId));
        }

        @Override
        public boolean deleteTemplate(Long appId, Long templateId, long expectedVersionNo) {
            ContractTemplate current = values.get(key(appId, templateId));
            if (current == null || current.versionNo() != expectedVersionNo) {
                return false;
            }
            values.remove(key(appId, templateId));
            deletedTemplateIds.add(templateId);
            return true;
        }
    }

    private static final class VersionRepository implements ContractTemplateVersionRepository {
        private final Map<String, ContractTemplateVersion> values = new LinkedHashMap<>();

        @Override
        public Optional<ContractTemplateVersion> findById(Long appId, Long versionId) {
            return Optional.ofNullable(values.get(key(appId, versionId)));
        }

        @Override
        public Optional<ContractTemplateVersion> findCurrentPublished(Long appId, Long templateId) {
            return values.values().stream()
                    .filter(value -> value.appId().equals(appId) && value.templateId().equals(templateId))
                    .filter(value -> value.status() == ContractTemplateVersionStatus.PUBLISHED)
                    .findFirst();
        }

        @Override
        public List<ContractTemplateVersion> findPage(Long appId, Long templateId, long offset, int limit) {
            return values.values().stream()
                    .filter(value -> value.appId().equals(appId) && value.templateId().equals(templateId))
                    .skip(offset)
                    .limit(limit)
                    .toList();
        }

        @Override
        public long count(Long appId, Long templateId) {
            return values.values().stream()
                    .filter(value -> value.appId().equals(appId) && value.templateId().equals(templateId))
                    .count();
        }

        @Override
        public int findLatestVersionNo(Long appId, Long templateId) {
            return values.values().stream()
                    .filter(value -> value.appId().equals(appId) && value.templateId().equals(templateId))
                    .mapToInt(ContractTemplateVersion::versionNo)
                    .max()
                    .orElse(0);
        }

        @Override
        public void insert(ContractTemplateVersion version) {
            values.put(key(version.appId(), version.id()), version);
        }

        @Override
        public boolean update(ContractTemplateVersion version, long expectedRowVersionNo) {
            ContractTemplateVersion current = values.get(key(version.appId(), version.id()));
            if (current == null || current.rowVersionNo() != expectedRowVersionNo) {
                return false;
            }
            values.put(key(version.appId(), version.id()), version);
            return true;
        }

        @Override
        public boolean deleteDraft(Long appId, Long versionId, long expectedRowVersionNo) {
            ContractTemplateVersion current = values.get(key(appId, versionId));
            if (current == null || current.rowVersionNo() != expectedRowVersionNo
                    || current.status() != ContractTemplateVersionStatus.DRAFT) {
                return false;
            }
            values.remove(key(appId, versionId));
            return true;
        }

        @Override
        public void deleteByTemplate(Long appId, Long templateId) {
            values.values().removeIf(value -> value.appId().equals(appId) && value.templateId().equals(templateId));
        }
    }

    private static final class OptionRepository implements ContractTemplateOptionRepository {
        private final VersionRepository versions;
        private final List<Long> deletedVersionIds = new ArrayList<>();

        private OptionRepository(VersionRepository versions) {
            this.versions = versions;
        }

        @Override
        public void replaceDraftOptions(ContractTemplateVersion version) {
            versions.values.put(key(version.appId(), version.id()), version);
        }

        @Override
        public void deleteDraftOptions(Long appId, Long versionId) {
            deletedVersionIds.add(versionId);
        }

        @Override
        public void deleteTemplateOptions(Long appId, Long templateId) {
            versions.values.values().stream()
                    .filter(version -> version.appId().equals(appId) && version.templateId().equals(templateId))
                    .map(ContractTemplateVersion::id)
                    .forEach(deletedVersionIds::add);
        }
    }
}
