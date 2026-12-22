package io.saasforge.contract.application;

import io.saasforge.contract.domain.ContractSealProfile;
import io.saasforge.contract.domain.ContractSignerDefinition;
import io.saasforge.contract.domain.ContractSignerProfile;
import io.saasforge.contract.domain.ContractSignFieldDefinition;
import io.saasforge.contract.domain.ContractSignFieldDefinition.CoordinateOrigin;
import io.saasforge.contract.domain.ContractTemplateSigningPolicy;
import io.saasforge.contract.domain.ContractTemplateVersion;
import io.saasforge.contract.domain.ContractTemplateVersion.ContractTemplateEntityOption;
import io.saasforge.contract.domain.ContractTemplateVersion.ContractTemplateSealOption;
import io.saasforge.contract.domain.ContractTemplateVersion.ContractTemplateSignerOption;
import io.saasforge.contract.domain.ContractTemplateVersion.SigningOptions;
import io.saasforge.contract.domain.ContractSigningAuthorization;
import io.saasforge.contract.domain.ContractSigningCapacity;
import io.saasforge.contract.domain.ContractSigningEntity;
import io.saasforge.contract.port.ContractSealProfileRepository;
import io.saasforge.contract.port.ContractSignerProfileRepository;
import io.saasforge.contract.port.ContractSigningAuthorizationRepository;
import io.saasforge.contract.port.ContractSigningEntityRepository;
import io.saasforge.document.application.DocumentTemplateVariableExtractionService;
import io.saasforge.document.domain.DocumentFieldMappingRule;
import io.saasforge.document.domain.DocumentFieldMappingType;
import io.saasforge.document.domain.DocumentTemplate;
import io.saasforge.metadata.installation.MetadataMaintenanceActor;
import io.saasforge.document.domain.DocumentTemplateAudit;
import io.saasforge.document.domain.DocumentTemplateMapping;
import io.saasforge.document.domain.DocumentTemplateMappingDefinition;
import io.saasforge.document.domain.DocumentTemplateMappingStatus;
import io.saasforge.document.domain.DocumentTemplateSource;
import io.saasforge.document.domain.DocumentTemplateStatus;
import io.saasforge.document.domain.DocumentTemplateType;
import io.saasforge.document.domain.DocumentTemplateContent;
import io.saasforge.document.application.DocumentPublishedContentReader;
import io.saasforge.esign.domain.EsignSignAction;
import io.saasforge.esign.domain.EsignSignFieldPositionType;
import io.saasforge.esign.domain.EsignSignMode;
import io.saasforge.esign.domain.EsignSignerType;
import io.saasforge.security.PrincipalType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.security.MessageDigest;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ContractTemplateValidationServiceTest {

    private static final Instant NOW = Instant.parse("2026-08-09T08:00:00Z");

    private final DocumentPublishedContentReader publishedDocuments = mock(DocumentPublishedContentReader.class);
    private final ContractSigningEntityRepository entities = mock(ContractSigningEntityRepository.class);
    private final ContractSignerProfileRepository signers = mock(ContractSignerProfileRepository.class);
    private final ContractSigningAuthorizationRepository authorizations =
            mock(ContractSigningAuthorizationRepository.class);
    private final ContractSealProfileRepository seals = mock(ContractSealProfileRepository.class);
    private final DocumentTemplateVariableExtractionService variableExtraction =
            mock(DocumentTemplateVariableExtractionService.class);

    private ContractTemplateValidationService validator;

    @BeforeEach
    void setUp() {
        validator = new ContractTemplateValidationService(
                publishedDocuments,
                entities,
                signers,
                authorizations,
                seals,
                variableExtraction,
                java.time.Clock.fixed(NOW,java.time.ZoneOffset.UTC)
        );
        DocumentTemplate document = document(DocumentTemplateStatus.ACTIVE);
        DocumentTemplateMapping mapping = new DocumentTemplateMapping(
                9101L, 1L, 8101L, "DEFAULT", "Default mapping", DocumentTemplateMappingStatus.ACTIVE,
                new DocumentTemplateMappingDefinition(List.of()), 0L, documentAudit());
        DocumentTemplateContent content = DocumentTemplateContent.from(document, List.of(mapping));
        when(publishedDocuments.listPublished(1L)).thenReturn(List.of(new DocumentPublishedContentReader.Published(7101L, content)));
        when(publishedDocuments.exactPublished(1L, 8101L, 7101L)).thenReturn(Optional.of(content));
        when(entities.findById(1L, 1101L)).thenReturn(Optional.of(entity()));
        when(signers.findById(1L, 1201L)).thenReturn(Optional.of(signer()));
        when(authorizations.findById(1L, 1301L)).thenReturn(Optional.of(authorization()));
        when(seals.findById(1L, 1401L)).thenReturn(Optional.of(seal()));
    }

    @Test
    void documentOptionsExposeMappingDefinitionAndExtractedDocxVariables() {
        DocumentTemplate document = new DocumentTemplate(
                8101L,
                1L,
                "SERVICE_AGREEMENT",
                "v1",
                "服务协议",
                DocumentTemplateType.DOCX_TEXT,
                DocumentTemplateSource.fileAsset(1L, "doc-file-1"),
                "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                "a".repeat(64),
                DocumentTemplateStatus.ACTIVE,
                Map.of()
        , 0L, io.saasforge.document.domain.DocumentTemplateAudit.created(new io.saasforge.metadata.installation.MetadataMaintenanceActor(io.saasforge.security.PrincipalType.SYS_USER, 71L, null), java.time.Instant.EPOCH));
        DocumentTemplateMappingDefinition definition = new DocumentTemplateMappingDefinition(List.of(
                new DocumentFieldMappingRule(
                        "contractNo", "contractNo", DocumentFieldMappingType.TEXT,
                        true, null, List.of(), null, null, false
                ),
                new DocumentFieldMappingRule(
                        "partyBName", "partyBName", DocumentFieldMappingType.TEXT,
                        false, null, List.of(), null, null, false
                )
        ));
        DocumentTemplateMapping mapping = new DocumentTemplateMapping(
                9101L,
                1L,
                8101L,
                "DIRECT_FIELDS",
                "直通字段",
                DocumentTemplateMappingStatus.ACTIVE,
                definition
        , 0L, io.saasforge.document.domain.DocumentTemplateAudit.created(new io.saasforge.metadata.installation.MetadataMaintenanceActor(io.saasforge.security.PrincipalType.SYS_USER, 71L, null), java.time.Instant.EPOCH));
        DocumentTemplateContent content = DocumentTemplateContent.from(document, List.of(mapping));
        when(publishedDocuments.listPublished(1L)).thenReturn(List.of(new DocumentPublishedContentReader.Published(7101L, content)));
        when(publishedDocuments.exactPublished(1L, 8101L, 7101L)).thenReturn(Optional.of(content));
        when(variableExtraction.extract(content.template())).thenReturn(List.of("contractNo", "partyBEmail"));

        ContractDocumentOptionCatalog catalog = validator.documentOptions(1L);

        ContractDocumentOptionCatalog.DocumentOption option = catalog.documents().getFirst();
        assertThat(option.documentTemplateId()).isEqualTo(8101L);
        assertThat(option.placeholders()).containsExactly("contractNo", "partyBEmail");
        assertThat(option.mappings()).hasSize(1);
        assertThat(option.mappings().getFirst().definition()).isEqualTo(definition);
    }

    @Test
    void preparedDocumentValidationIsExplicitAndOrdinaryValidationStillRequiresPublishedContent() {
        var document = new DocumentTemplate(8101L,1L,"DOC","v1","Document",io.saasforge.document.domain.DocumentTemplateType.DOCX_TEXT,
                io.saasforge.document.domain.DocumentTemplateSource.fileAsset(9L,"qualified"),"application/docx","a".repeat(64),DocumentTemplateStatus.ACTIVE,Map.of(),1L, io.saasforge.document.domain.DocumentTemplateAudit.created(new io.saasforge.metadata.installation.MetadataMaintenanceActor(io.saasforge.security.PrincipalType.SYS_USER, 71L, null), java.time.Instant.EPOCH));
        var mapping = new DocumentTemplateMapping(9101L,1L,8101L,"ACTIVE","Active",DocumentTemplateMappingStatus.ACTIVE,
                new io.saasforge.document.domain.DocumentTemplateMappingDefinition(List.of()), 0L, io.saasforge.document.domain.DocumentTemplateAudit.created(new io.saasforge.metadata.installation.MetadataMaintenanceActor(io.saasforge.security.PrincipalType.SYS_USER, 71L, null), java.time.Instant.EPOCH));
        var content = DocumentTemplateContent.from(document,List.of(mapping));
        var candidate = configuredVersion();
        when(publishedDocuments.exactPublished(1L,8101L,7101L)).thenReturn(Optional.empty());
        assertThat(validator.validatePrepared(candidate,content).valid()).isTrue();
        assertThat(validator.validate(candidate).valid()).isFalse();
        var otherApp = DocumentTemplateContent.from(new DocumentTemplate(8101L,2L,"DOC","v1","Document",document.templateType(),document.source(),
                document.contentType(),document.checksumSha256(),DocumentTemplateStatus.ACTIVE,Map.of(),1L, io.saasforge.document.domain.DocumentTemplateAudit.created(new io.saasforge.metadata.installation.MetadataMaintenanceActor(io.saasforge.security.PrincipalType.SYS_USER, 71L, null), java.time.Instant.EPOCH)),List.of());
        assertThat(validator.validatePrepared(candidate,otherApp).valid()).isFalse();
    }

    @Test
    void catalogAndValidationRejectSnapshotsAlreadyRetiredWhilePreservingActiveHistoricalPins() {
        DocumentTemplate retired = document(DocumentTemplateStatus.RETIRED);
        var retiredContent = DocumentTemplateContent.from(retired, List.of());
        when(publishedDocuments.listPublished(1L)).thenReturn(List.of(new DocumentPublishedContentReader.Published(7102L, retiredContent)));
        assertThat(validator.documentOptions(1L).documents()).isEmpty();
        // Existing exact ACTIVE pin remains valid even though the current catalog head is retired.
        assertThat(validator.validate(validVersion()).valid()).isTrue();
        when(publishedDocuments.exactPublished(1L, 8101L, 7101L)).thenReturn(Optional.of(retiredContent));
        assertThat(validator.validate(validVersion()).errors()).contains("pinned document template is not active");
    }

    @Test
    void catalogAndValidationRejectMappingsRetiredInTheSelectedSnapshot() {
        DocumentTemplate template = document(DocumentTemplateStatus.ACTIVE);
        var mapping = new DocumentTemplateMapping(9101L, 1L, 8101L, "RETIRED", "Retired mapping",
                DocumentTemplateMappingStatus.RETIRED, new DocumentTemplateMappingDefinition(List.of()), 0L, io.saasforge.document.domain.DocumentTemplateAudit.created(new io.saasforge.metadata.installation.MetadataMaintenanceActor(io.saasforge.security.PrincipalType.SYS_USER, 71L, null), java.time.Instant.EPOCH));
        var content = DocumentTemplateContent.from(template, List.of(mapping));
        when(publishedDocuments.listPublished(1L)).thenReturn(List.of(new DocumentPublishedContentReader.Published(7101L, content)));
        when(publishedDocuments.exactPublished(1L, 8101L, 7101L)).thenReturn(Optional.of(content));
        assertThat(validator.documentOptions(1L).documents().getFirst().mappings()).isEmpty();
        assertThat(validator.validate(validVersion()).errors()).contains("active document mapping does not belong to the pinned revision");
    }

    @Test
    void publishedVersionRequiresExactlyOneDefaultEntityAndOneDefaultSignerPerEntity() {
        ContractTemplateVersion invalid = version(new SigningOptions(
                List.of(new ContractTemplateEntityOption(3101L, 1101L, true)),
                List.of(new ContractTemplateSignerOption(3201L, 1301L, false)),
                List.of(new ContractTemplateSealOption(3301L, 1401L, true))
        ), List.of());

        ContractTemplateValidationResult result = validator.validate(invalid);

        assertThat(result.valid()).isFalse();
        assertThat(result.errors()).contains(
                "entity 1101 must have exactly one default signer",
                "OUR_SIDE required signer must have at least one compatible sign field"
        );
    }

    @Test
    void providerBindingDoesNotBlockBusinessTemplatePublication() {
        ContractTemplateValidationResult result = validator.validate(validVersion());

        assertThat(result.valid()).isTrue();
    }

    @Test
    void consumedPreviewPageCountBoundsSavedCoordinatePages() {
        ContractTemplateVersion configured = version(
                new SigningOptions(
                        List.of(new ContractTemplateEntityOption(3101L, 1101L, true)),
                        List.of(new ContractTemplateSignerOption(3201L, 1301L, true)),
                        List.of(new ContractTemplateSealOption(3301L, 1401L, true))
                ),
                List.of(coordinateField(
                        "ourSideSeal", 2, "100", "100", "120", "60", CoordinateOrigin.PDF_BOTTOM_LEFT
                ))
        );
        ContractTemplateVersion withBaseline = copyWithBaseline(configured, 1);

        ContractTemplateValidationResult result = validator.validate(withBaseline);

        assertThat(result.valid()).isFalse();
        assertThat(result.errors()).contains("sign field ourSideSeal references page 2 beyond preview page count 1");
    }

    @Test
    void rejectsDocumentOwnershipMismatchAndSealOwnedByAnotherEntity() {
        when(publishedDocuments.exactPublished(1L, 8101L, 7101L)).thenReturn(Optional.empty());
        when(seals.findById(1L, 1401L)).thenReturn(Optional.of(new ContractSealProfile(
                1401L, 1L, 1199L, "COMPANY_SEAL", "Company Seal", "COMPANY_SEAL",
                io.saasforge.contract.domain.ContractSigningIdentityStatus.ACTIVE, NOW, NOW, 0
        )));

        ContractTemplateValidationResult result = validator.validate(validVersion());

        assertThat(result.valid()).isFalse();
        assertThat(result.errors()).contains(
                "pinned document revision is not available in the current App",
                "seal 1401 does not belong to entity 1101"
        );
    }

    @Test
    void currentAuthorizationValidityIsRequiredEvenWhenTheNativeRowDoesNotChange() {
        for (var bounds : List.of(new java.time.Instant[]{NOW.plusSeconds(1),null},new java.time.Instant[]{null,NOW})) {
            when(authorizations.findById(1L,1301L)).thenReturn(Optional.of(ContractSigningAuthorization.create(
                    1301L,1L,1101L,1201L,ContractSigningCapacity.OPERATOR,bounds[0],bounds[1],NOW)));
            assertThat(validator.validate(validVersion()).valid()).isFalse();
        }
    }

    @Test
    void extractionFailureCannotBecomeAnEmptySuccessfulTemplateContract() {
        when(variableExtraction.extract(org.mockito.ArgumentMatchers.any())).thenThrow(new IllegalStateException("renderer unavailable"));
        org.assertj.core.api.Assertions.assertThatThrownBy(()->validator.documentOptions(1L)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void saveStructureValidationDoesNotTurnExternalReadinessIntoADraftSaveGate() {
        when(publishedDocuments.exactPublished(1L, 8101L, 7101L)).thenReturn(Optional.empty());
        when(entities.findById(1L, 1101L)).thenReturn(Optional.empty());
        when(signers.findById(1L, 1201L)).thenReturn(Optional.empty());
        when(authorizations.findById(1L, 1301L)).thenReturn(Optional.empty());
        when(seals.findById(1L, 1401L)).thenReturn(Optional.empty());

        assertThat(validator.validateForSave(validVersion()).valid()).isTrue();
        assertThat(validator.validate(validVersion()).valid()).isFalse();
    }

    @Test
    void saveStructureValidationRejectsSignerActionAndDefaultOptionShapeErrors() {
        ContractSignFieldDefinition incompatible = new ContractSignFieldDefinition(
                "ourSideSeal", "unknownSigner",
                Map.of(EsignSignerType.ORGANIZATION, EsignSignAction.PERSON_SIGNATURE),
                EsignSignFieldPositionType.KEYWORD, null, null, null, "120", "60",
                "Company Seal", "0", "0", "COMPANY_SEAL", 1, null
        );
        ContractTemplateVersion invalid = version(new SigningOptions(
                List.of(
                        new ContractTemplateEntityOption(3101L, 1101L, true),
                        new ContractTemplateEntityOption(3102L, 1102L, true)
                ),
                List.of(new ContractTemplateSignerOption(3201L, 1301L, true)),
                List.of(new ContractTemplateSealOption(3301L, 1401L, true))
        ), List.of(incompatible));

        ContractTemplateValidationResult result = validator.validateForSave(invalid);

        assertThat(result.errors()).contains(
                "sign field ourSideSeal references unknown signer unknownSigner",
                "sign field ourSideSeal has incompatible action PERSON_SIGNATURE for ORGANIZATION",
                "template version must have exactly one default entity"
        );
    }

    @Test
    void rejectsInvalidVariableSchemaAndSampleDataBeforePublication() {
        ContractTemplateVersion invalid = version(
                new SigningOptions(
                        List.of(new ContractTemplateEntityOption(3101L, 1101L, true)),
                        List.of(new ContractTemplateSignerOption(3201L, 1301L, true)),
                        List.of(new ContractTemplateSealOption(3301L, 1401L, true))
                ),
                List.of(organizationSealField()),
                Map.of(
                        "type", "object",
                        "properties", Map.of(
                                "", Map.of("type", "string"),
                                "contractNo", Map.of("type", "string"),
                                "amount", Map.of("type", "decimal")
                        ),
                        "required", List.of("contractNo", "missing")
                ),
                Map.of("contractNo", 1001)
        );

        ContractTemplateValidationResult result = validator.validate(invalid);

        assertThat(result.errors()).contains(
                "variable schema property key must not be blank",
                "variable schema property amount has unsupported type decimal",
                "variable schema required property missing is not defined",
                "sample data property contractNo must match type string"
        );
    }

    @Test
    void pdfCoordinateValidationAcceptsExactEdgesAndKeepsNativeGeometryForRotatedPages() {
        ContractPdfDocument document = document(
                List.of(new ContractPdfDocument.Page(1, "595", "842", 90)),
                List.of()
        );
        ContractSignFieldDefinition exact = coordinateField(
                "exact", 1, "475.00", "782.0", "120.000", "60", CoordinateOrigin.PDF_BOTTOM_LEFT);

        ContractPdfLayoutValidator.ValidationResult result =
                new ContractPdfLayoutValidator().validate(document, List.of(exact));

        assertThat(result.resolvedFields()).containsExactly(new ContractPdfLayoutValidator.ResolvedSignField(
                "exact", 1, "475", "782", "120", "60", EsignSignFieldPositionType.COORDINATE));
        assertThat(result.normalizedFields()).singleElement().satisfies(field -> {
            assertThat(field.coordinateOrigin()).isEqualTo(CoordinateOrigin.PDF_BOTTOM_LEFT);
            assertThat(field.keyword()).isNull();
            assertThat(field.keywordOffsetX()).isNull();
            assertThat(field.keywordOffsetY()).isNull();
            assertThat(field.keywordOccurrence()).isNull();
        });

        assertCode(() -> new ContractPdfLayoutValidator().validate(document, List.of(coordinateField(
                "not-rotated-width", 1, "535", "0", "61", "10", CoordinateOrigin.PDF_BOTTOM_LEFT))),
                "CONTRACT_SIGN_FIELD_OUT_OF_BOUNDS");
    }

    @Test
    void coordinateValidationRejectsMissingPageNonpositiveSizeAndEveryCrossedEdge() {
        ContractPdfDocument document = document(
                List.of(new ContractPdfDocument.Page(1, "595", "842", 0)), List.of());
        List<ContractSignFieldDefinition> invalid = List.of(
                coordinateField("missing-page", 2, "0", "0", "10", "10", CoordinateOrigin.PDF_BOTTOM_LEFT),
                coordinateField("left", 1, "-0.1", "0", "10", "10", CoordinateOrigin.PDF_BOTTOM_LEFT),
                coordinateField("bottom", 1, "0", "-0.1", "10", "10", CoordinateOrigin.PDF_BOTTOM_LEFT),
                coordinateField("zero-width", 1, "0", "0", "0", "10", CoordinateOrigin.PDF_BOTTOM_LEFT),
                coordinateField("zero-height", 1, "0", "0", "10", "0", CoordinateOrigin.PDF_BOTTOM_LEFT),
                coordinateField("right", 1, "590", "0", "6", "10", CoordinateOrigin.PDF_BOTTOM_LEFT),
                coordinateField("top", 1, "0", "840", "10", "3", CoordinateOrigin.PDF_BOTTOM_LEFT)
        );

        invalid.forEach(field -> assertCode(
                () -> new ContractPdfLayoutValidator().validate(document, List.of(field)),
                "CONTRACT_SIGN_FIELD_OUT_OF_BOUNDS"));
    }

    @Test
    void keywordValidationHandlesZeroOneManyAndNormalizesTheChosenOccurrence() {
        ContractPdfLayoutValidator validator = new ContractPdfLayoutValidator();
        ContractSignFieldDefinition field = keywordField("seal", "Company Seal", "5", "-3", 1, "120", "60");

        assertCode(() -> validator.validate(document(
                        List.of(new ContractPdfDocument.Page(1, "595", "842", 0)), List.of()
                ), List.of(field)), "CONTRACT_SIGN_KEYWORD_NOT_FOUND");
        assertCode(() -> validator.validate(document(
                        List.of(new ContractPdfDocument.Page(1, "595", "842", 0)),
                        List.of(new ContractPdfDocument.FieldKeywordMatches("seal", "Company Seal", List.of()))
                ), List.of(field)), "CONTRACT_SIGN_KEYWORD_NOT_FOUND");

        ContractPdfDocument one = document(
                List.of(new ContractPdfDocument.Page(1, "595", "842", 0)),
                List.of(new ContractPdfDocument.FieldKeywordMatches(
                        "seal", "Company Seal",
                        List.of(new ContractPdfDocument.KeywordMatch(1, 1, "100", "200"))))
        );
        ContractPdfLayoutValidator.ValidationResult oneResult = validator.validate(one, List.of(field));
        assertThat(oneResult.resolvedFields()).containsExactly(new ContractPdfLayoutValidator.ResolvedSignField(
                "seal", 1, "105", "197", "120", "60", EsignSignFieldPositionType.KEYWORD));
        assertThat(oneResult.normalizedFields()).singleElement().satisfies(normalized -> {
            assertThat(normalized.keywordOccurrence()).isEqualTo(1);
            assertThat(normalized.pageNo()).isNull();
            assertThat(normalized.x()).isNull();
            assertThat(normalized.y()).isNull();
            assertThat(normalized.coordinateOrigin()).isNull();
        });

        ContractPdfDocument many = document(
                List.of(new ContractPdfDocument.Page(1, "595", "842", 0)),
                List.of(new ContractPdfDocument.FieldKeywordMatches(
                        "seal", "Company Seal",
                        List.of(
                                new ContractPdfDocument.KeywordMatch(1, 1, "100", "200"),
                                new ContractPdfDocument.KeywordMatch(2, 1, "300", "400")
                        )))
        );
        ContractSignFieldDefinition second = keywordField(
                "seal", "Company Seal", "5", "-3", 2, "120", "60");
        assertThat(validator.validate(many, List.of(second)).resolvedFields().getFirst())
                .isEqualTo(new ContractPdfLayoutValidator.ResolvedSignField(
                        "seal", 1, "305", "397", "120", "60", EsignSignFieldPositionType.KEYWORD));

        assertCode(() -> validator.validate(many, List.of(keywordField(
                "seal", "Company Seal", "0", "0", 3, "120", "60"))),
                "CONTRACT_SIGN_KEYWORD_OCCURRENCE_INVALID");

        ContractPdfDocument missingMatchPage = document(
                List.of(new ContractPdfDocument.Page(1, "595", "842", 0)),
                List.of(new ContractPdfDocument.FieldKeywordMatches(
                        "seal", "Company Seal",
                        List.of(new ContractPdfDocument.KeywordMatch(1, 2, "100", "200"))))
        );
        assertCode(() -> validator.validate(missingMatchPage, List.of(field)),
                "CONTRACT_SIGN_FIELD_OUT_OF_BOUNDS");
    }

    @Test
    void validatorDefensivelyHandlesLegacyNullAndInvalidKeywordOccurrenceWithoutWeakeningDomain() {
        ContractPdfDocument one = keywordDocument(1);
        ContractPdfDocument many = keywordDocument(2);

        ContractSignFieldDefinition legacyNull = rawKeywordField(null);
        assertCode(() -> new ContractPdfLayoutValidator().validate(one, List.of(legacyNull)),
                "CONTRACT_SIGN_KEYWORD_OCCURRENCE_INVALID");
        assertCode(() -> new ContractPdfLayoutValidator().validate(many, List.of(legacyNull)),
                "CONTRACT_SIGN_KEYWORD_OCCURRENCE_INVALID");
        assertCode(() -> new ContractPdfLayoutValidator().validate(one, List.of(rawKeywordField(0))),
                "CONTRACT_SIGN_KEYWORD_OCCURRENCE_INVALID");
    }

    @Test
    void keywordFinalRectangleUsesTheSameFourEdgeChecksAsCoordinates() {
        ContractPdfDocument document = document(
                List.of(new ContractPdfDocument.Page(1, "100", "100", 270)),
                List.of(new ContractPdfDocument.FieldKeywordMatches(
                        "seal", "Seal", List.of(new ContractPdfDocument.KeywordMatch(1, 1, "10", "10"))))
        );
        List<ContractSignFieldDefinition> invalid = List.of(
                keywordField("seal", "Seal", "-11", "0", 1, "10", "10"),
                keywordField("seal", "Seal", "0", "-11", 1, "10", "10"),
                keywordField("seal", "Seal", "0", "0", 1, "0", "10"),
                keywordField("seal", "Seal", "0", "0", 1, "10", "0"),
                keywordField("seal", "Seal", "85", "0", 1, "6", "10"),
                keywordField("seal", "Seal", "0", "85", 1, "10", "6")
        );

        invalid.forEach(field -> assertCode(
                () -> new ContractPdfLayoutValidator().validate(document, List.of(field)),
                "CONTRACT_SIGN_FIELD_OUT_OF_BOUNDS"));
    }

    @Test
    void keywordIdentityMismatchIsRejectedAsInvalidPreviewData() {
        ContractPdfDocument document = document(
                List.of(new ContractPdfDocument.Page(1, "595", "842", 0)),
                List.of(new ContractPdfDocument.FieldKeywordMatches(
                        "seal", "Different", List.of(new ContractPdfDocument.KeywordMatch(1, 1, "10", "20"))))
        );

        assertCode(() -> new ContractPdfLayoutValidator().validate(document, List.of(keywordField(
                "seal", "Expected", "0", "0", 1, "120", "60"))),
                "CONTRACT_PREVIEW_PDF_INVALID");
    }

    @Test
    void layoutRejectsOutOfPolicyPageMatchCoordinateAndSizeDecimals() {
        ContractPdfLayoutValidator layout = new ContractPdfLayoutValidator();
        ContractPdfDocument normal = document(
                List.of(new ContractPdfDocument.Page(1, "595", "842", 0)), List.of());
        String longButSmall = "0".repeat(254) + "0.1";
        String overPrecisionButSmall = "0." + "1".repeat(129);
        for (ContractSignFieldDefinition field : List.of(
                coordinateField("x-scale", 1, "1e-129", "0", "1", "1",
                        CoordinateOrigin.PDF_BOTTOM_LEFT),
                coordinateField("y-scale", 1, "0", "1e-129", "1", "1",
                        CoordinateOrigin.PDF_BOTTOM_LEFT),
                coordinateField("width-scale", 1, "0", "0", "1e-129", "1",
                        CoordinateOrigin.PDF_BOTTOM_LEFT),
                coordinateField("height-scale", 1, "0", "0", "1", "1e-129",
                        CoordinateOrigin.PDF_BOTTOM_LEFT),
                coordinateField("input-length", 1, longButSmall, "0", "1", "1",
                        CoordinateOrigin.PDF_BOTTOM_LEFT),
                coordinateField("precision", 1, overPrecisionButSmall, "0", "1", "1",
                        CoordinateOrigin.PDF_BOTTOM_LEFT)
        )) {
            assertCode(() -> layout.validate(normal, List.of(field)),
                    "CONTRACT_SIGN_FIELD_OUT_OF_BOUNDS");
        }

        ContractPdfDocument rawPageDocument = mock(ContractPdfDocument.class);
        ContractPdfDocument.Page rawPage = mock(ContractPdfDocument.Page.class);
        when(rawPage.pageNo()).thenReturn(1);
        when(rawPage.width()).thenReturn("1e129");
        when(rawPage.height()).thenReturn("842");
        when(rawPageDocument.pages()).thenReturn(List.of(rawPage));
        when(rawPageDocument.keywordMatches()).thenReturn(List.of());
        assertCode(() -> layout.validate(rawPageDocument, List.of(coordinateField(
                "page", 1, "0", "0", "1", "1", CoordinateOrigin.PDF_BOTTOM_LEFT))),
                "CONTRACT_SIGN_FIELD_OUT_OF_BOUNDS");

        ContractPdfDocument rawMatchDocument = mock(ContractPdfDocument.class);
        ContractPdfDocument.KeywordMatch rawMatch = mock(ContractPdfDocument.KeywordMatch.class);
        when(rawMatch.occurrence()).thenReturn(1);
        when(rawMatch.pageNo()).thenReturn(1);
        when(rawMatch.x()).thenReturn("1e-129");
        when(rawMatch.y()).thenReturn("20");
        ContractPdfDocument.FieldKeywordMatches rawGroup = mock(
                ContractPdfDocument.FieldKeywordMatches.class);
        when(rawGroup.fieldKey()).thenReturn("seal");
        when(rawGroup.keyword()).thenReturn("Seal");
        when(rawGroup.matches()).thenReturn(List.of(rawMatch));
        when(rawMatchDocument.pages()).thenReturn(
                List.of(new ContractPdfDocument.Page(1, "595", "842", 0)));
        when(rawMatchDocument.keywordMatches()).thenReturn(List.of(rawGroup));
        assertCode(() -> layout.validate(rawMatchDocument, List.of(keywordField(
                "seal", "Seal", "0", "0", 1, "120", "60"))),
                "CONTRACT_SIGN_FIELD_OUT_OF_BOUNDS");
    }

    @Test
    void layoutRejectsArithmeticResultsThatExceedDecimalPolicy() {
        ContractPdfLayoutValidator layout = new ContractPdfLayoutValidator();
        String maxPageWidth = "9".repeat(128);
        String nearMaxX = "9".repeat(127) + "7";
        ContractPdfDocument wide = document(
                List.of(new ContractPdfDocument.Page(1, maxPageWidth, "842", 0)), List.of());
        assertCode(() -> layout.validate(wide, List.of(coordinateField(
                "coordinate-sum", 1, nearMaxX, "0", "1.1", "1",
                CoordinateOrigin.PDF_BOTTOM_LEFT))),
                "CONTRACT_SIGN_FIELD_OUT_OF_BOUNDS");

        ContractPdfDocument keyword = document(
                List.of(new ContractPdfDocument.Page(1, maxPageWidth, "842", 0)),
                List.of(new ContractPdfDocument.FieldKeywordMatches(
                        "seal", "Seal", List.of(new ContractPdfDocument.KeywordMatch(
                        1, 1, nearMaxX, "20"))))
        );
        assertCode(() -> layout.validate(keyword, List.of(keywordField(
                "seal", "Seal", "1.1", "0", 1, "1", "1"))),
                "CONTRACT_SIGN_FIELD_OUT_OF_BOUNDS");


    }

    @Test
    void rejectsMissingCoordinateOrigin() {
        ContractPdfDocument document = document(
                List.of(new ContractPdfDocument.Page(1, "1000", "1000", 0)), List.of());
        ContractSignFieldDefinition rawNull = rawCoordinateField("missing-origin", 1, "100", "100", "120", "60", null);
        assertCode(() -> new ContractPdfLayoutValidator().validate(document, List.of(rawNull)),
                "CONTRACT_TEMPLATE_SCHEMA_INVALID");
    }

    @Test
    void previewValidationResolvesTheConfiguredMatchOffsetRectangle() {
        ContractPdfDocument document = document(
                List.of(new ContractPdfDocument.Page(1, "595", "842", 0)),
                List.of(new ContractPdfDocument.FieldKeywordMatches(
                        "seal", "Company Seal",
                        List.of(
                                new ContractPdfDocument.KeywordMatch(1, 1, "90", "300"),
                                new ContractPdfDocument.KeywordMatch(2, 1, "100.25", "200.5")
                        )))
        );
        ContractSignFieldDefinition field = keywordField(
                "seal", "Company Seal", "10.5", "-2.5", 2, "120", "50");
        ContractPdfLayoutValidator validator = new ContractPdfLayoutValidator();

        ContractPdfLayoutValidator.ResolvedSignField preview = validator.validate(document, List.of(field))
                .resolvedFields().getFirst();
        ContractPdfLayoutValidator.ResolvedSignField formal = validator.validate(document, List.of(field))
                .resolvedFields().getFirst();

        assertThat(preview).isEqualTo(formal);
        assertThat(preview.pageNo()).isEqualTo(1);
        assertThat(preview.x()).isEqualTo("110.75");
        assertThat(preview.y()).isEqualTo("198");
        assertThat(preview.width()).isEqualTo("120");
        assertThat(preview.height()).isEqualTo("50");
    }

    static ContractTemplateVersion validVersion() {
        ContractTemplateVersion configured = configuredVersion();
        return configured.markValidation(List.of(), 7001L, NOW).publish(7001L, NOW);
    }

    static ContractTemplateVersion configuredVersion() {
        return version(new SigningOptions(
                List.of(new ContractTemplateEntityOption(3101L, 1101L, true)),
                List.of(new ContractTemplateSignerOption(3201L, 1301L, true)),
                List.of(new ContractTemplateSealOption(3301L, 1401L, true))
        ), List.of(organizationSealField()));
    }

    private static ContractTemplateVersion version(
            SigningOptions options,
            List<ContractSignFieldDefinition> fields
    ) {
        return version(options, fields, Map.of("type", "object"), Map.of());
    }

    private static ContractTemplateVersion version(
            SigningOptions options,
            List<ContractSignFieldDefinition> fields,
            Map<String, Object> variableSchema,
            Map<String, Object> sampleData
    ) {
        return ContractTemplateVersion.draft(2101L, 1L, 2001L, 1, "v1", 7001L, NOW)
                .saveConfiguration(
                        8101L,
                        7101L,
                        9101L,
                        variableSchema,
                        List.of(new ContractSignerDefinition(
                                "ourSide",
                                Set.of(EsignSignerType.ORGANIZATION),
                                "OUR_SIDE_SIGNER",
                                "OUR_SIDE",
                                1,
                                true
                        )),
                        fields,
                        sampleData,
                        new ContractTemplateSigningPolicy(
                                3001L, 1L, 2101L, EsignSignMode.SEQUENTIAL, 7, true, NOW, NOW, 0
                        ),
                        options,
                        "configured",
                        7001L,
                        NOW
                );
    }

    private static ContractSignFieldDefinition organizationSealField() {
        return new ContractSignFieldDefinition(
                "ourSideSeal",
                "ourSide",
                Map.of(EsignSignerType.ORGANIZATION, EsignSignAction.ORG_SEAL),
                EsignSignFieldPositionType.KEYWORD,
                null,
                null,
                null,
                "120",
                "60",
                "Company Seal",
                "0",
                "0",
                "COMPANY_SEAL",
                1,
                null
        );
    }

    private static ContractSignFieldDefinition coordinateField(
            String fieldKey,
            int pageNo,
            String x,
            String y,
            String width,
            String height,
            CoordinateOrigin origin
    ) {
        return new ContractSignFieldDefinition(
                fieldKey, "ourSide", Map.of(EsignSignerType.ORGANIZATION, EsignSignAction.ORG_SEAL),
                EsignSignFieldPositionType.COORDINATE, pageNo, x, y, width, height,
                null, null, null, "COMPANY_SEAL", null, origin
        );
    }

    private static ContractTemplateVersion copyWithBaseline(
            ContractTemplateVersion source,
            int pageCount
    ) {
        return new ContractTemplateVersion(
                source.id(), source.appId(), source.templateId(), source.versionNo(), source.versionName(),
                source.status(), source.documentTemplateId(), 7101L, source.documentMappingId(), source.variableSchema(),
                source.signerSchema(), source.signFieldSchema(), source.sampleData(), source.validationStatus(),
                source.validationErrors(), source.changeSummary(), source.createdBy(), source.updatedBy(),
                source.submittedBy(), source.publishedBy(), source.retiredBy(), source.createdAt(), source.updatedAt(),
                source.submittedAt(), source.publishedAt(), source.retiredAt(), source.rowVersionNo(),
                "a".repeat(64), "b".repeat(64), pageCount, NOW,
                source.signingPolicy(), source.signingOptions()
        );
    }

    private static ContractSignFieldDefinition keywordField(
            String fieldKey,
            String keyword,
            String offsetX,
            String offsetY,
            int occurrence,
            String width,
            String height
    ) {
        return new ContractSignFieldDefinition(
                fieldKey, "ourSide", Map.of(EsignSignerType.ORGANIZATION, EsignSignAction.ORG_SEAL),
                EsignSignFieldPositionType.KEYWORD, null, null, null, width, height,
                keyword, offsetX, offsetY, "COMPANY_SEAL", occurrence, null
        );
    }

    private static ContractSignFieldDefinition rawKeywordField(Integer occurrence) {
        ContractSignFieldDefinition field = mock(ContractSignFieldDefinition.class);
        when(field.fieldKey()).thenReturn("seal");
        when(field.signerKey()).thenReturn("ourSide");
        when(field.actionsBySignerType()).thenReturn(
                Map.of(EsignSignerType.ORGANIZATION, EsignSignAction.ORG_SEAL));
        when(field.positionType()).thenReturn(EsignSignFieldPositionType.KEYWORD);
        when(field.width()).thenReturn("120");
        when(field.height()).thenReturn("60");
        when(field.keyword()).thenReturn("Company Seal");
        when(field.keywordOffsetX()).thenReturn("0");
        when(field.keywordOffsetY()).thenReturn("0");
        when(field.sealPurpose()).thenReturn("COMPANY_SEAL");
        when(field.keywordOccurrence()).thenReturn(occurrence);
        return field;
    }

    private static ContractSignFieldDefinition rawCoordinateField(
            String fieldKey,
            int pageNo,
            String x,
            String y,
            String width,
            String height,
            CoordinateOrigin origin
    ) {
        ContractSignFieldDefinition field = mock(ContractSignFieldDefinition.class);
        when(field.fieldKey()).thenReturn(fieldKey);
        when(field.signerKey()).thenReturn("ourSide");
        when(field.actionsBySignerType()).thenReturn(
                Map.of(EsignSignerType.ORGANIZATION, EsignSignAction.ORG_SEAL));
        when(field.positionType()).thenReturn(EsignSignFieldPositionType.COORDINATE);
        when(field.pageNo()).thenReturn(pageNo);
        when(field.x()).thenReturn(x);
        when(field.y()).thenReturn(y);
        when(field.width()).thenReturn(width);
        when(field.height()).thenReturn(height);
        when(field.sealPurpose()).thenReturn("COMPANY_SEAL");
        when(field.coordinateOrigin()).thenReturn(origin);
        return field;
    }

    private static ContractPdfDocument keywordDocument(int matchCount) {
        List<ContractPdfDocument.KeywordMatch> matches = java.util.stream.IntStream.rangeClosed(1, matchCount)
                .mapToObj(index -> new ContractPdfDocument.KeywordMatch(
                        index, 1, Integer.toString(index * 100), Integer.toString(index * 100)))
                .toList();
        return document(
                List.of(new ContractPdfDocument.Page(1, "595", "842", 0)),
                List.of(new ContractPdfDocument.FieldKeywordMatches("seal", "Company Seal", matches))
        );
    }

    private static ContractPdfDocument document(
            List<ContractPdfDocument.Page> pages,
            List<ContractPdfDocument.FieldKeywordMatches> matches
    ) {
        byte[] content = {1, 2, 3};
        return new ContractPdfDocument("test.pdf", content, checksum(content), pages, matches);
    }

    private static String checksum(byte[] content) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content));
        } catch (Exception exception) {
            throw new AssertionError(exception);
        }
    }

    private static void assertCode(org.assertj.core.api.ThrowableAssert.ThrowingCallable callable, String code) {
        assertThatThrownBy(callable)
                .isInstanceOfSatisfying(ContractException.class,
                        error -> assertThat(error.errorCode()).isEqualTo(code));
    }

    private static DocumentTemplate document(DocumentTemplateStatus status) {
        return new DocumentTemplate(8101L, 1L, "SERVICE_AGREEMENT", "v1", "Service agreement",
                DocumentTemplateType.DOCX_TEXT, DocumentTemplateSource.fileAsset(1L, "doc-file-1"),
                "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                "a".repeat(64), status, Map.of(), 0L, documentAudit());
    }

    private static DocumentTemplateAudit documentAudit() {
        return DocumentTemplateAudit.created(new MetadataMaintenanceActor(
                PrincipalType.SYS_USER, 71L, null), NOW);
    }

    private static ContractSigningEntity entity() {
        return ContractSigningEntity.create(
                1101L, 1L, "SAASFORGE_HK", "Platform Console Limited", "CR-1", "HK", "Central", NOW
        );
    }

    private static ContractSignerProfile signer() {
        return ContractSignerProfile.create(1201L, 1L, "OPS_ALICE", "Alice", null, null, NOW);
    }

    private static ContractSigningAuthorization authorization() {
        return ContractSigningAuthorization.create(
                1301L,
                1L,
                1101L,
                1201L,
                ContractSigningCapacity.OPERATOR,
                null,
                null,
                NOW
        );
    }

    private static ContractSealProfile seal() {
        return ContractSealProfile.create(
                1401L, 1L, 1101L, "COMPANY_SEAL", "Company Seal", "COMPANY_SEAL", NOW
        );
    }
}
