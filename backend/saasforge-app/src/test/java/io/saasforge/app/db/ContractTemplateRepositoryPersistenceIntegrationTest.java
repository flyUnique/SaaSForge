package io.saasforge.app.db;

import io.saasforge.metadata.installation.MetadataMaintenanceActor;
import com.baomidou.mybatisplus.autoconfigure.MybatisPlusAutoConfiguration;
import io.saasforge.contract.autoconfigure.ContractPersistenceAutoConfiguration;
import io.saasforge.contract.domain.ContractSignFieldDefinition;
import io.saasforge.contract.domain.ContractSignerDefinition;
import io.saasforge.contract.domain.ContractTemplate;
import io.saasforge.contract.domain.ContractTemplateSigningPolicy;
import io.saasforge.contract.domain.ContractTemplateVersion;
import io.saasforge.contract.domain.ContractTemplateVersion.ContractTemplateEntityOption;
import io.saasforge.contract.domain.ContractTemplateVersion.ContractTemplateSealOption;
import io.saasforge.contract.domain.ContractTemplateVersion.ContractTemplateSignerOption;
import io.saasforge.contract.domain.ContractTemplateVersion.SigningOptions;
import io.saasforge.contract.domain.ContractTemplateVersionStatus;
import io.saasforge.contract.port.ContractInstanceRepository;
import io.saasforge.contract.port.ContractTemplateOptionRepository;
import io.saasforge.contract.port.ContractTemplateRepository;
import io.saasforge.contract.port.ContractTemplateVersionRepository;
import io.saasforge.document.autoconfigure.DocumentPersistenceAutoConfiguration;
import io.saasforge.esign.domain.EsignSignAction;
import io.saasforge.esign.domain.EsignSignFieldPositionType;
import io.saasforge.esign.domain.EsignSignMode;
import io.saasforge.esign.domain.EsignSignerType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.flyway.autoconfigure.FlywayAutoConfiguration;
import org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration;
import org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration;
import org.springframework.boot.jdbc.autoconfigure.DataSourceTransactionManagerAutoConfiguration;
import org.springframework.boot.jdbc.autoconfigure.JdbcTemplateAutoConfiguration;
import org.springframework.boot.transaction.autoconfigure.TransactionAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Configuration;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@SpringBootTest(
        classes = ContractTemplateRepositoryPersistenceIntegrationTest.PersistenceTestApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.NONE
)
@Testcontainers(disabledWithoutDocker = true)
class ContractTemplateRepositoryPersistenceIntegrationTest {

    private static final Long APP_ID = 1L;
    private static final Long TEMPLATE_ID = 2026081191001L;
    private static final Long NULL_BASELINE_VERSION_ID = 2026081191002L;
    private static final Long COMPLETE_BASELINE_VERSION_ID = 2026081191003L;
    private static final Long OTHER_TEMPLATE_ID = 2026081191013L;
    private static final Long LEGACY_MISMATCH_INSTANCE_ID = 2026081191014L;
    private static final Long SIGNING_ENTITY_ID = 2026081191004L;
    private static final Long SIGNER_PROFILE_ID = 2026081191005L;
    private static final Long SIGNING_AUTHORIZATION_ID = 2026081191006L;
    private static final Long SEAL_PROFILE_ID = 2026081191007L;
    private static final Long DOCUMENT_TEMPLATE_ID = 2026081191008L;
    private static final Long DOCUMENT_MAPPING_ID = 2026081191009L;
    private static final Long SECOND_TENANT_ID = 2026081191012L;
    private static final Long ACTOR_ID = 7001L;
    private static final Instant CREATED_AT = Instant.parse("2026-08-11T10:00:00Z");
    private static final String INPUT_HASH_A = "a".repeat(64);
    private static final String PDF_CHECKSUM_B = "b".repeat(64);
    private static final String INPUT_HASH_C = "c".repeat(64);
    private static final String PDF_CHECKSUM_D = "d".repeat(64);
    private static final String INPUT_HASH_E = "e".repeat(64);
    private static final String PDF_CHECKSUM_F = "f".repeat(64);

    @Container
    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private ContractTemplateRepository templateRepository;

    @Autowired
    private ContractTemplateVersionRepository versionRepository;

    @Autowired
    private ContractTemplateOptionRepository optionRepository;

    @Autowired
    private ContractInstanceRepository instanceRepository;

    @DynamicPropertySource
    static void databaseProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @BeforeEach
    void setUpContractFixtures() {
        deleteFixtures();
        insertTenantFixtures();
        insertDocumentFixtures();
        insertSigningIdentityFixtures();
        templateRepository.insert(ContractTemplate.create(
                TEMPLATE_ID,
                APP_ID,
                "PREVIEW_PERSISTENCE_TEST",
                "Preview persistence integration test",
                "TEST",
                "PostgreSQL persistence proof",
                ACTOR_ID,
                CREATED_AT
        ));
    }

    @Test
    @org.springframework.transaction.annotation.Transactional
    void publishedContentComesFromExactImmutableNativeActionWithoutCurrentHeaderOrOrdinalFallback() {
        var draft = version(COMPLETE_BASELINE_VERSION_ID, 2, "frozen version", INPUT_HASH_A, PDF_CHECKSUM_B, 3, CREATED_AT);
        persistVersionAndOptions(draft);
        var validated = draft.markValidation(List.of(), ACTOR_ID, CREATED_AT);
        assertThat(versionRepository.update(validated, draft.rowVersionNo())).isTrue();
        var published = validated.publish(ACTOR_ID, CREATED_AT);
        assertThat(versionRepository.update(published, validated.rowVersionNo())).isTrue();
        var root = templateRepository.findById(APP_ID, TEMPLATE_ID).orElseThrow();
        var source = new io.saasforge.contract.adapter.persistence.jdbc.JdbcContractTemplatePublicationRepository(jdbcTemplate);
        assertThat(source.findByVersion(APP_ID, root.templateCode(), published.id())).isEmpty();
        templateRepository.appendChange(new ContractTemplateRepository.ContractTemplateChange(TEMPLATE_ID + 500, APP_ID, TEMPLATE_ID,
                published.id(), "PUBLISH", ACTOR_ID, Map.of("templateCode", root.templateCode()), "old incomplete native action", CREATED_AT));
        assertThat(source.findByVersion(APP_ID, root.templateCode(), published.id())).isEmpty();
        var content = io.saasforge.contract.domain.ContractTemplateDefinition.from(root, published);
        var json = io.saasforge.common.json.JsonContractSupport.strictMapper();
        templateRepository.appendChange(new ContractTemplateRepository.ContractTemplateChange(TEMPLATE_ID + 501, APP_ID, TEMPLATE_ID,
                published.id(), "PUBLISH", ACTOR_ID, Map.of("publicationContent", json.convertValue(content,
                        new tools.jackson.core.type.TypeReference<Map<String, Object>>() { })), "native publication fixture", CREATED_AT.plusSeconds(1)));
        jdbcTemplate.update("update contract_template set template_name='Edited current name', description='Edited current description' where app_id=? and id=?", APP_ID, TEMPLATE_ID);
        var frozen = source.findByVersion(APP_ID, root.templateCode(), published.id()).orElseThrow();
        assertThat(frozen.content()).isEqualTo(content);
        assertThat(frozen.actionId()).isEqualTo(TEMPLATE_ID + 501); assertThat(frozen.publishedBy()).isEqualTo(ACTOR_ID);
        assertThat(source.findByBusinessVersion(APP_ID, root.templateCode(), 2).orElseThrow()).isEqualTo(frozen);
        assertThat(source.findByVersion(APP_ID, root.templateCode(), 2L)).isEmpty();
        assertThat(source.findByBusinessVersion(APP_ID, root.templateCode(), 1)).isEmpty();
        assertThat(source.findByVersion(2L, root.templateCode(), published.id())).isEmpty();
        assertThatThrownBy(() -> source.findByVersion(null, root.templateCode(), published.id())).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @org.springframework.transaction.annotation.Transactional
    void independentCandidatesReserveRealIdentitiesWithoutConsumingAuthorDrafts() {
        var author = version(NULL_BASELINE_VERSION_ID, 1, "Author draft", null, null, null, null);
        persistVersionAndOptions(author);
        var root = templateRepository.findById(APP_ID, TEMPLATE_ID).orElseThrow();
        var definition = io.saasforge.contract.domain.ContractTemplateDefinition.from(root, author);
        var nativeIds = new io.saasforge.contract.domain.ContractTemplateDefinition.NativeIdentities(APP_ID, TEMPLATE_ID,
                COMPLETE_BASELINE_VERSION_ID, 2, TEMPLATE_ID + 801, List.of(TEMPLATE_ID + 802), List.of(TEMPLATE_ID + 803), List.of(TEMPLATE_ID + 804));
        var nativeDraft = definition.withNativeIdentities(nativeIds, ACTOR_ID, CREATED_AT);
        var original = new io.saasforge.security.SecurityContext(
                new io.saasforge.security.TenantContext(SECOND_TENANT_ID, "entry", "ADMIN", "Entry", 0),
                new io.saasforge.security.AppContext(APP_ID, "platform", "Platform", 0),
                new io.saasforge.security.SecurityActor(io.saasforge.security.PrincipalType.SYS_USER, ACTOR_ID, "Author", "INTERNAL"),
                Set.of("CONTRACT_ADMIN"), Set.of("contract:template:manage"), List.of(), "native-candidate-test").withSessionId(77L);
        var reference = new io.saasforge.metadata.installation.NativeInstallationReference(701L, 1, "a".repeat(64));
        var candidates = new io.saasforge.contract.adapter.persistence.jdbc.JdbcContractTemplateInstallationRepository(jdbcTemplate,
                new tools.jackson.databind.json.JsonMapper().rebuild().findAndAddModules().build());
        assertThat(versionRepository.findLatestVersionNo(APP_ID, TEMPLATE_ID)).isEqualTo(1);
        var before = candidates.inspect(APP_ID, root.templateCode(), true);
        var reserved = candidates.reserve(original, reference, definition, nativeDraft, null, before, CREATED_AT);
        assertThat(reserved.version()).isEqualTo(nativeDraft); assertThat(reserved.original()).isEqualTo(original);
        assertThat(candidates.find(APP_ID, root.templateCode(), reference).orElseThrow()).isEqualTo(reserved);
        assertThat(templateRepository.hasRetainedHistory(APP_ID,root.id())).isTrue();
        assertThat(templateRepository.hasRetainedHistory(2L,root.id())).isFalse();
        assertThat(candidates.find(2L, root.templateCode(), reference)).isEmpty();
        assertThat(versionRepository.findById(APP_ID, nativeDraft.id())).isEmpty();
        assertThat(versionRepository.findById(APP_ID, author.id()).orElseThrow()).isEqualTo(author);
        assertThat(versionRepository.findPage(APP_ID, TEMPLATE_ID, 0, 20)).extracting(ContractTemplateVersion::id).containsExactly(author.id());
        assertThat(versionRepository.findLatestVersionNo(APP_ID, TEMPLATE_ID)).isEqualTo(2);
        assertThat(candidates.inspect(APP_ID, root.templateCode(), false).latestBusinessVersion()).isEqualTo(2);
        assertThatThrownBy(() -> candidates.reserve(original, reference, definition, nativeDraft, null, before, CREATED_AT))
                .isInstanceOf(RuntimeException.class);
    }

    @Test
    @org.springframework.transaction.annotation.Transactional
    void installationOnlyRootIsNotAnAuthorDraftAndDoesNotEnterOrdinarySelectors() {
        var candidates = new io.saasforge.contract.adapter.persistence.jdbc.JdbcContractTemplateInstallationRepository(jdbcTemplate,
                new tools.jackson.databind.json.JsonMapper().rebuild().findAndAddModules().build());
        var root = ContractTemplate.create(OTHER_TEMPLATE_ID, APP_ID, "INSTALL_ONLY", "Installation", "GENERIC", null, ACTOR_ID, CREATED_AT);
        var before = templateRepository.count(APP_ID); candidates.createRoot(root);
        assertThat(candidates.inspect(APP_ID, root.templateCode(), true).root()).isEqualTo(root);
        assertThat(templateRepository.findById(APP_ID, root.id())).isEmpty();
        assertThat(templateRepository.findByCode(APP_ID, root.templateCode())).isEmpty();
        assertThat(templateRepository.count(APP_ID)).isEqualTo(before);
        assertThat(templateRepository.findPage(APP_ID, 0, 100)).extracting(ContractTemplate::id).doesNotContain(root.id());
    }

    @Test
    void productionRepositoriesRoundTripNullAndCompleteBaselinesWithJsonAndOptions() {
        ContractTemplateVersion nullBaseline = version(
                NULL_BASELINE_VERSION_ID,
                1,
                "v1-null-baseline",
                null,
                null,
                null,
                null
        );
        ContractTemplateVersion completeBaseline = version(
                COMPLETE_BASELINE_VERSION_ID,
                2,
                "v2-complete-baseline",
                INPUT_HASH_A,
                PDF_CHECKSUM_B,
                3,
                CREATED_AT.plusSeconds(30)
        );

        persistVersionAndOptions(nullBaseline);
        persistVersionAndOptions(completeBaseline);

        ContractTemplateVersion loadedNull = versionRepository.findById(APP_ID, NULL_BASELINE_VERSION_ID)
                .orElseThrow();
        ContractTemplateVersion loadedComplete = versionRepository.findById(APP_ID, COMPLETE_BASELINE_VERSION_ID)
                .orElseThrow();

        assertThat(loadedNull.hasPreviewBaseline()).isFalse();
        assertThat(loadedNull.previewInputHash()).isNull();
        assertThat(loadedNull.previewPdfChecksum()).isNull();
        assertThat(loadedNull.previewPageCount()).isNull();
        assertThat(loadedNull.previewedAt()).isNull();
        assertJsonAndOptionsRoundTrip(loadedNull, nullBaseline);

        assertThat(loadedComplete.previewInputHash()).isEqualTo(INPUT_HASH_A);
        assertThat(loadedComplete.previewPdfChecksum()).isEqualTo(PDF_CHECKSUM_B);
        assertThat(loadedComplete.previewPageCount()).isEqualTo(3);
        assertThat(loadedComplete.previewedAt()).isEqualTo(CREATED_AT.plusSeconds(30));
        assertJsonAndOptionsRoundTrip(loadedComplete, completeBaseline);

        assertThatThrownBy(() -> jdbcTemplate.update(
                "update contract_template_version set previewed_at = null where app_id = ? and id = ?",
                APP_ID,
                COMPLETE_BASELINE_VERSION_ID
        )).isInstanceOf(DataIntegrityViolationException.class);
        assertThat(versionRepository.findById(APP_ID, COMPLETE_BASELINE_VERSION_ID).orElseThrow())
                .extracting(
                        ContractTemplateVersion::previewInputHash,
                        ContractTemplateVersion::previewPdfChecksum,
                        ContractTemplateVersion::previewPageCount,
                        ContractTemplateVersion::previewedAt
                )
                .containsExactly(INPUT_HASH_A, PDF_CHECKSUM_B, 3, CREATED_AT.plusSeconds(30));
    }

    @Test
    void handwrittenOptimisticUpdateAdvancesRowVersionAndChangesNoRowWhenStale() {
        ContractTemplateVersion original = version(
                COMPLETE_BASELINE_VERSION_ID,
                1,
                "v1-original",
                INPUT_HASH_A,
                PDF_CHECKSUM_B,
                2,
                CREATED_AT.plusSeconds(10)
        );
        persistVersionAndOptions(original);

        ContractTemplateVersion updated = original.saveConfiguration(
                "v1-updated",
                DOCUMENT_TEMPLATE_ID,
                7101L,
                DOCUMENT_MAPPING_ID,
                variableSchema("updated"),
                signerSchema(),
                signFieldSchema(),
                sampleData("updated"),
                signingPolicy(original.id(), CREATED_AT.plusSeconds(60), 1),
                signingOptions(original.id()),
                "accepted update",
                INPUT_HASH_C,
                PDF_CHECKSUM_D,
                4,
                CREATED_AT.plusSeconds(60),
                ACTOR_ID,
                CREATED_AT.plusSeconds(60)
        );

        assertThat(versionRepository.update(updated, 0L)).isTrue();

        ContractTemplateVersion stale = original.saveConfiguration(
                "v1-stale",
                DOCUMENT_TEMPLATE_ID,
                7101L,
                DOCUMENT_MAPPING_ID,
                variableSchema("stale"),
                signerSchema(),
                signFieldSchema(),
                sampleData("stale"),
                signingPolicy(original.id(), CREATED_AT.plusSeconds(90), 1),
                signingOptions(original.id()),
                "stale update",
                INPUT_HASH_E,
                PDF_CHECKSUM_F,
                5,
                CREATED_AT.plusSeconds(90),
                ACTOR_ID,
                CREATED_AT.plusSeconds(90)
        );

        assertThat(versionRepository.update(stale, 0L)).isFalse();

        ContractTemplateVersion persisted = versionRepository.findById(APP_ID, COMPLETE_BASELINE_VERSION_ID)
                .orElseThrow();
        assertThat(persisted.rowVersionNo()).isOne();
        assertThat(persisted.versionName()).isEqualTo("v1-updated");
        assertThat(persisted.changeSummary()).isEqualTo("accepted update");
        assertThat(persisted.variableSchema()).isEqualTo(updated.variableSchema());
        assertThat(persisted.sampleData()).isEqualTo(updated.sampleData());
        assertThat(persisted.previewInputHash()).isEqualTo(INPUT_HASH_C);
        assertThat(persisted.previewPdfChecksum()).isEqualTo(PDF_CHECKSUM_D);
        assertThat(persisted.previewPageCount()).isEqualTo(4);
        assertThat(persisted.previewedAt()).isEqualTo(CREATED_AT.plusSeconds(60));
        assertThat(jdbcTemplate.queryForObject(
                "select count(*) from contract_template_version where app_id = ? and id = ?",
                Long.class,
                APP_ID,
                COMPLETE_BASELINE_VERSION_ID
        )).isOne();
    }

    @Test
    void productionRepositoriesDeleteDisabledTemplateGraphOnlyWhenNoContractInstancesReferenceIt() {
        ContractTemplateVersion version = version(
                COMPLETE_BASELINE_VERSION_ID,
                1,
                "v1-deletable",
                INPUT_HASH_A,
                PDF_CHECKSUM_B,
                2,
                CREATED_AT.plusSeconds(10)
        );
        persistVersionAndOptions(version);
        assertThat(jdbcTemplate.update("""
                update contract_template
                set status = 'DISABLED',
                    current_published_version_id = ?,
                    version_no = 1
                where app_id = ? and id = ?
                """, COMPLETE_BASELINE_VERSION_ID, APP_ID, TEMPLATE_ID)).isOne();
        jdbcTemplate.update("""
                insert into contract_template_change_log (
                    id, app_id, template_id, version_id, action, operator_id, snapshot, reason, created_at
                ) values (
                    ?, ?, ?, ?, 'PUBLISH', ?, '{"templateCode":"PREVIEW_PERSISTENCE_TEST"}'::jsonb,
                    'published before deletion', ?
                )
                """, TEMPLATE_ID + 700, APP_ID, TEMPLATE_ID, COMPLETE_BASELINE_VERSION_ID, ACTOR_ID,
                timestamp(CREATED_AT.plusSeconds(20)));

        assertThat(templateRepository.detachCurrentPublishedVersion(APP_ID, TEMPLATE_ID, 0L)).isFalse();
        assertThat(templateRepository.detachCurrentPublishedVersion(APP_ID, TEMPLATE_ID, 1L)).isTrue();
        templateRepository.deleteChanges(APP_ID, TEMPLATE_ID);
        optionRepository.deleteTemplateOptions(APP_ID, TEMPLATE_ID);
        versionRepository.deleteByTemplate(APP_ID, TEMPLATE_ID);
        assertThat(templateRepository.deleteTemplate(APP_ID, TEMPLATE_ID, 1L)).isTrue();

        assertThat(templateRepository.findById(APP_ID, TEMPLATE_ID)).isEmpty();
        assertThat(versionRepository.findById(APP_ID, COMPLETE_BASELINE_VERSION_ID)).isEmpty();
        assertThat(countRows("contract_template_signing_policy", COMPLETE_BASELINE_VERSION_ID)).isZero();
        assertThat(countRows("contract_template_entity_option", COMPLETE_BASELINE_VERSION_ID)).isZero();
        assertThat(countRows("contract_template_signer_option", COMPLETE_BASELINE_VERSION_ID)).isZero();
        assertThat(countRows("contract_template_seal_option", COMPLETE_BASELINE_VERSION_ID)).isZero();
        assertThat(jdbcTemplate.queryForObject(
                "select count(*) from contract_template_change_log where app_id = ? and template_id = ?",
                Long.class,
                APP_ID,
                TEMPLATE_ID
        )).isZero();
    }

    @Test
    void productionInstanceRepositoryCountsBusinessReferencesBySourceAppAndTemplateAcrossTenants() {
        ContractTemplateVersion version = version(
                COMPLETE_BASELINE_VERSION_ID,
                1,
                "v1-referenced",
                INPUT_HASH_A,
                PDF_CHECKSUM_B,
                2,
                CREATED_AT.plusSeconds(10)
        );
        persistVersionAndOptions(version);
        insertContractInstance(2026081191010L, 1L, "CTR-REF-1", "ref-one");
        insertContractInstance(2026081191011L, SECOND_TENANT_ID, "CTR-REF-2", "ref-two");

        assertThat(instanceRepository.countBySourceAppAndTemplate(APP_ID, TEMPLATE_ID)).isEqualTo(2);
        assertThat(instanceRepository.countBySourceAppAndTemplate(2L, TEMPLATE_ID)).isZero();
    }

    @Test
    void productionInstanceRepositoryCountsVersionOnlyReferencesAsBusinessAssociations() {
        ContractTemplateVersion version = version(
                COMPLETE_BASELINE_VERSION_ID,
                1,
                "v1-version-referenced",
                INPUT_HASH_A,
                PDF_CHECKSUM_B,
                2,
                CREATED_AT.plusSeconds(10)
        );
        persistVersionAndOptions(version);
        templateRepository.insert(ContractTemplate.create(
                OTHER_TEMPLATE_ID,
                APP_ID,
                "OTHER_TEMPLATE_DELETE_TEST",
                "Other template delete test",
                "TEST",
                "Referenced by template id only",
                ACTOR_ID,
                CREATED_AT
        ));
        insertContractInstance(
                LEGACY_MISMATCH_INSTANCE_ID,
                1L,
                "CTR-REF-MISMATCH",
                "ref-mismatch",
                OTHER_TEMPLATE_ID,
                COMPLETE_BASELINE_VERSION_ID
        );

        assertThat(instanceRepository.countBySourceAppAndTemplate(APP_ID, TEMPLATE_ID)).isOne();
    }

    private void persistVersionAndOptions(ContractTemplateVersion version) {
        versionRepository.insert(version);
        optionRepository.replaceDraftOptions(version);
    }

    private static void assertJsonAndOptionsRoundTrip(
            ContractTemplateVersion loaded,
            ContractTemplateVersion expected
    ) {
        assertThat(loaded.variableSchema()).isEqualTo(expected.variableSchema());
        assertThat(loaded.signerSchema()).containsExactlyElementsOf(expected.signerSchema());
        assertThat(loaded.signFieldSchema()).containsExactlyElementsOf(expected.signFieldSchema());
        assertThat(loaded.sampleData()).isEqualTo(expected.sampleData());
        assertThat(loaded.validationStatus()).isEqualTo("INVALID");
        assertThat(loaded.validationErrors()).containsExactly("preview required before publishing");
        assertThat(loaded.signingPolicy()).isEqualTo(expected.signingPolicy());
        assertThat(loaded.signingOptions()).isEqualTo(expected.signingOptions());
    }

    private static ContractTemplateVersion version(
            Long versionId,
            int versionNo,
            String versionName,
            String previewInputHash,
            String previewPdfChecksum,
            Integer previewPageCount,
            Instant previewedAt
    ) {
        return new ContractTemplateVersion(
                versionId,
                APP_ID,
                TEMPLATE_ID,
                versionNo,
                versionName,
                ContractTemplateVersionStatus.DRAFT,
                DOCUMENT_TEMPLATE_ID,
                7101L,
                DOCUMENT_MAPPING_ID,
                variableSchema("initial"),
                signerSchema(),
                signFieldSchema(),
                sampleData("initial"),
                "INVALID",
                List.of("preview required before publishing"),
                "initial configuration",
                ACTOR_ID,
                ACTOR_ID,
                null,
                null,
                null,
                CREATED_AT,
                CREATED_AT,
                null,
                null,
                null,
                0,
                previewInputHash,
                previewPdfChecksum,
                previewPageCount,
                previewedAt,
                signingPolicy(versionId, CREATED_AT, 0),
                signingOptions(versionId)
        );
    }

    private static Map<String, Object> variableSchema(String stage) {
        return Map.of(
                "customerName", Map.of("type", "string", "required", true),
                "metadata", Map.of("stage", stage, "revision", 2)
        );
    }

    private static List<ContractSignerDefinition> signerSchema() {
        return List.of(new ContractSignerDefinition(
                "ourSigner",
                Set.of(EsignSignerType.ORGANIZATION),
                "OUR_COMPANY",
                "OUR_SIDE",
                1,
                true
        ));
    }

    private static List<ContractSignFieldDefinition> signFieldSchema() {
        return List.of(new ContractSignFieldDefinition(
                "companySeal",
                "ourSigner",
                Map.of(EsignSignerType.ORGANIZATION, EsignSignAction.ORG_SEAL),
                EsignSignFieldPositionType.COORDINATE,
                2,
                "12.50",
                "34.75",
                "120.00",
                "60.00",
                null,
                null,
                null,
                "COMPANY_SEAL",
                null,
                ContractSignFieldDefinition.CoordinateOrigin.PDF_BOTTOM_LEFT
        ));
    }

    private static Map<String, Object> sampleData(String stage) {
        return Map.of(
                "customerName", "Acme Limited",
                "tags", List.of("contract", "preview"),
                "metadata", Map.of("stage", stage, "approved", false)
        );
    }

    private static ContractTemplateSigningPolicy signingPolicy(Long versionId, Instant updatedAt, long versionNo) {
        return new ContractTemplateSigningPolicy(
                versionId + 100,
                APP_ID,
                versionId,
                EsignSignMode.SEQUENTIAL,
                7,
                true,
                CREATED_AT,
                updatedAt,
                versionNo
        );
    }

    private static SigningOptions signingOptions(Long versionId) {
        return new SigningOptions(
                List.of(new ContractTemplateEntityOption(versionId + 200, SIGNING_ENTITY_ID, true)),
                List.of(new ContractTemplateSignerOption(versionId + 300, SIGNING_AUTHORIZATION_ID, true)),
                List.of(new ContractTemplateSealOption(versionId + 400, SEAL_PROFILE_ID, true))
        );
    }

    private void insertDocumentFixtures() {
        if (jdbcTemplate.queryForObject("select count(*) from document_template where id=?", Long.class, DOCUMENT_TEMPLATE_ID) > 0) return;
        jdbcTemplate.update("""
                insert into document_template (
                    id, app_id, template_code, template_version, template_name, template_type,
                    source_type, local_path, content_type, status, config_payload,
                    created_at, updated_at, version_no
                ,created_by_type,created_by_id,updated_by_type,updated_by_id) values (
                    ?, ?, 'PREVIEW_PERSISTENCE_DOCUMENT', 'v1', 'Preview Persistence Document', 'DOCX_TEXT',
                    'LOCAL_PATH', '/tmp/preview-persistence-test.docx',
                    'application/vnd.openxmlformats-officedocument.wordprocessingml.document',
                    'ACTIVE', '{}'::jsonb, ?, ?, 0
                ,'SYS_USER',1,'SYS_USER',1)
                """, DOCUMENT_TEMPLATE_ID, APP_ID, timestamp(CREATED_AT), timestamp(CREATED_AT));
        jdbcTemplate.update("""
                insert into document_template_mapping (
                    id, app_id, template_id, mapping_code, mapping_name, status,
                    mapping_definition, definition_checksum, created_at, updated_at, version_no
                ,created_by_type,created_by_id,updated_by_type,updated_by_id) values (
                    ?, ?, ?, 'preview_persistence_default', 'Preview Persistence Default', 'ACTIVE',
                    '{"fields":[]}'::jsonb, 'preview-persistence-checksum', ?, ?, 0
                ,'SYS_USER',1,'SYS_USER',1)
                """, DOCUMENT_MAPPING_ID, APP_ID, DOCUMENT_TEMPLATE_ID,
                timestamp(CREATED_AT), timestamp(CREATED_AT));
        var template = new io.saasforge.document.domain.DocumentTemplate(DOCUMENT_TEMPLATE_ID, APP_ID,
                "PREVIEW_PERSISTENCE_DOCUMENT", "v1", "Preview Persistence Document",
                io.saasforge.document.domain.DocumentTemplateType.DOCX_TEXT,
                io.saasforge.document.domain.DocumentTemplateSource.localPath("/tmp/preview-persistence-test.docx"),
                "application/vnd.openxmlformats-officedocument.wordprocessingml.document", null,
                io.saasforge.document.domain.DocumentTemplateStatus.ACTIVE, Map.of(), 0L, io.saasforge.document.domain.DocumentTemplateAudit.created(new MetadataMaintenanceActor(io.saasforge.security.PrincipalType.SYS_USER, 71L, null), java.time.Instant.EPOCH));
        var mapping = new io.saasforge.document.domain.DocumentTemplateMapping(DOCUMENT_MAPPING_ID, APP_ID, DOCUMENT_TEMPLATE_ID,
                "preview_persistence_default", "Preview Persistence Default",
                io.saasforge.document.domain.DocumentTemplateMappingStatus.ACTIVE,
                new io.saasforge.document.domain.DocumentTemplateMappingDefinition(List.of()), 0L, io.saasforge.document.domain.DocumentTemplateAudit.created(new MetadataMaintenanceActor(io.saasforge.security.PrincipalType.SYS_USER, 71L, null), java.time.Instant.EPOCH));
        var codec = new io.saasforge.document.application.DocumentTemplateContentCodec(new tools.jackson.databind.json.JsonMapper());
        String snapshot = codec.encode(io.saasforge.document.domain.DocumentTemplateContent.from(template, List.of(mapping)));
        jdbcTemplate.update("""
                insert into document_template_revision(id,app_id,template_id,revision_no,snapshot_json,digest,
                    changed_by_type,changed_by,changed_at) values (7101,?,?,1,?,?,'SYS_USER',?,?)
                """, APP_ID, DOCUMENT_TEMPLATE_ID, snapshot, codec.digest(snapshot), ACTOR_ID, timestamp(CREATED_AT));
    }

    private void insertSigningIdentityFixtures() {
        jdbcTemplate.update("""
                insert into contract_signing_entity (
                    id, app_id, entity_code, entity_name, registration_no, jurisdiction,
                    registered_address, status, created_at, updated_at, version_no
                ) values (?, ?, 'PERSISTENCE_TEST_ENTITY', 'Persistence Test Entity', 'TEST-REG-1', 'HK',
                    'Test address', 'ACTIVE', ?, ?, 0)
                """, SIGNING_ENTITY_ID, APP_ID, timestamp(CREATED_AT), timestamp(CREATED_AT));
        jdbcTemplate.update("""
                insert into contract_signer_profile (
                    id, app_id, signer_code, signer_name, mobile, email,
                    status, created_at, updated_at, version_no
                ) values (?, ?, 'PERSISTENCE_TEST_SIGNER', 'Persistence Test Signer', null, null,
                    'ACTIVE', ?, ?, 0)
                """, SIGNER_PROFILE_ID, APP_ID, timestamp(CREATED_AT), timestamp(CREATED_AT));
        jdbcTemplate.update("""
                insert into contract_signing_entity_signer (
                    id, app_id, signing_entity_id, signer_profile_id, capacity, authorization_status,
                    effective_from, effective_to, created_at, updated_at, version_no
                ) values (?, ?, ?, ?, 'AUTHORIZED_REPRESENTATIVE', 'ACTIVE', null, null, ?, ?, 0)
                """, SIGNING_AUTHORIZATION_ID, APP_ID, SIGNING_ENTITY_ID, SIGNER_PROFILE_ID,
                timestamp(CREATED_AT), timestamp(CREATED_AT));
        jdbcTemplate.update("""
                insert into contract_seal_profile (
                    id, app_id, signing_entity_id, seal_code, seal_name, purpose,
                    status, created_at, updated_at, version_no
                ) values (?, ?, ?, 'PERSISTENCE_TEST_SEAL', 'Persistence Test Seal', 'COMPANY_SEAL',
                    'ACTIVE', ?, ?, 0)
                """, SEAL_PROFILE_ID, APP_ID, SIGNING_ENTITY_ID, timestamp(CREATED_AT), timestamp(CREATED_AT));
    }

    private void insertTenantFixtures() {
        jdbcTemplate.update("""
                insert into sys_tenant (
                    id, tenant_code, tenant_name, tenant_type, status, isolation_mode, created_at, updated_at
                ) values (
                    ?, 'contract-template-delete-test', 'Contract Template Delete Test', 'PLATFORM',
                    'ACTIVE', 'SHARED_SCHEMA', ?, ?
                )
                on conflict (id) do nothing
                """, SECOND_TENANT_ID, timestamp(CREATED_AT), timestamp(CREATED_AT));
    }

    private void insertContractInstance(Long instanceId, Long tenantId, String contractNo, String idempotencyKey) {
        insertContractInstance(instanceId, tenantId, contractNo, idempotencyKey, TEMPLATE_ID, COMPLETE_BASELINE_VERSION_ID);
    }

    private void insertContractInstance(
            Long instanceId,
            Long tenantId,
            String contractNo,
            String idempotencyKey,
            Long templateId,
            Long templateVersionId
    ) {
        jdbcTemplate.update("""
                insert into contract_instance (
                    id, tenant_id, source_app_id, biz_type, biz_id, contract_no,
                    template_id, template_version_id, status, idempotency_key,
                    signing_entity_id, signer_profile_id, seal_profile_id,
                    variable_snapshot, signing_entity_snapshot, signer_snapshot,
                    signing_policy_snapshot, sign_field_snapshot,
                    created_at, updated_at, version_no
                ) values (
                    ?, ?, ?, 'PERSISTENCE_TEST', ?, ?,
                    ?, ?, 'PREPARING', ?,
                    ?, ?, ?,
                    '{}', '{"entityName":"Persistence Test Entity"}', '[]', '{}', '[]',
                    ?, ?, 0
                )
                """, instanceId, tenantId, APP_ID, "biz-" + instanceId, contractNo,
                templateId, templateVersionId, idempotencyKey,
                SIGNING_ENTITY_ID, SIGNER_PROFILE_ID, SEAL_PROFILE_ID,
                timestamp(CREATED_AT.plusSeconds(40)), timestamp(CREATED_AT.plusSeconds(40)));
    }

    private long countRows(String tableName, Long versionId) {
        return jdbcTemplate.queryForObject(
                "select count(*) from " + tableName + " where app_id = ? and template_version_id = ?",
                Long.class,
                APP_ID,
                versionId
        );
    }

    private static Timestamp timestamp(Instant value) {
        return Timestamp.from(value);
    }

    private void deleteFixtures() {
        jdbcTemplate.update(
                "delete from contract_instance where template_id in (?, ?) or id in (?, ?, ?)",
                TEMPLATE_ID,
                OTHER_TEMPLATE_ID,
                2026081191010L,
                2026081191011L,
                LEGACY_MISMATCH_INSTANCE_ID
        );
        jdbcTemplate.update("delete from contract_template_change_log where template_id = ?", TEMPLATE_ID);
        jdbcTemplate.update(
                "delete from contract_template_seal_option where template_version_id in (?, ?)",
                NULL_BASELINE_VERSION_ID,
                COMPLETE_BASELINE_VERSION_ID
        );
        jdbcTemplate.update(
                "delete from contract_template_signer_option where template_version_id in (?, ?)",
                NULL_BASELINE_VERSION_ID,
                COMPLETE_BASELINE_VERSION_ID
        );
        jdbcTemplate.update(
                "delete from contract_template_entity_option where template_version_id in (?, ?)",
                NULL_BASELINE_VERSION_ID,
                COMPLETE_BASELINE_VERSION_ID
        );
        jdbcTemplate.update(
                "delete from contract_template_signing_policy where template_version_id in (?, ?)",
                NULL_BASELINE_VERSION_ID,
                COMPLETE_BASELINE_VERSION_ID
        );
        jdbcTemplate.update(
                "delete from contract_template_version where id in (?, ?)",
                NULL_BASELINE_VERSION_ID,
                COMPLETE_BASELINE_VERSION_ID
        );
        jdbcTemplate.update("delete from contract_template where id in (?, ?)", TEMPLATE_ID, OTHER_TEMPLATE_ID);
        jdbcTemplate.update("delete from contract_seal_profile where id = ?", SEAL_PROFILE_ID);
        jdbcTemplate.update(
                "delete from contract_signing_entity_signer where id = ?",
                SIGNING_AUTHORIZATION_ID
        );
        jdbcTemplate.update("delete from contract_signer_profile where id = ?", SIGNER_PROFILE_ID);
        jdbcTemplate.update("delete from contract_signing_entity where id = ?", SIGNING_ENTITY_ID);
    }

    @Configuration
    @ImportAutoConfiguration({
            DataSourceAutoConfiguration.class,
            DataSourceTransactionManagerAutoConfiguration.class,
            FlywayAutoConfiguration.class,
            JdbcTemplateAutoConfiguration.class,
            JacksonAutoConfiguration.class,
            MybatisPlusAutoConfiguration.class,
            TransactionAutoConfiguration.class,
            DocumentPersistenceAutoConfiguration.class,
            ContractPersistenceAutoConfiguration.class
    })
    static class PersistenceTestApplication {
    }
}
