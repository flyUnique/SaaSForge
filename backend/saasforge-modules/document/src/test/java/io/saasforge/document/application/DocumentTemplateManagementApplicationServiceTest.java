package io.saasforge.document.application;

import io.saasforge.metadata.installation.MetadataMaintenanceActor;
import io.saasforge.document.domain.DocumentFieldMappingRule;
import io.saasforge.document.domain.DocumentFieldMappingType;
import io.saasforge.document.domain.DocumentTemplate;
import io.saasforge.document.domain.DocumentTemplateMapping;
import io.saasforge.document.domain.DocumentTemplateMappingDefinition;
import io.saasforge.document.domain.DocumentTemplateMappingStatus;
import io.saasforge.document.domain.DocumentTemplateSource;
import io.saasforge.document.domain.DocumentTemplateStatus;
import io.saasforge.document.domain.DocumentTemplateType;
import io.saasforge.document.port.DocumentTemplateMappingRepository;
import io.saasforge.document.port.DocumentTemplateRepository;
import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;
import io.saasforge.file.application.DeleteInternalFilesCommand;
import io.saasforge.file.application.DirectFileUploadCommand;
import io.saasforge.file.application.FileAccessDeniedException;
import io.saasforge.file.application.FileApplicationService;
import io.saasforge.file.domain.FileAsset;
import io.saasforge.file.domain.FileActorType;
import io.saasforge.file.domain.FileSensitivityLevel;
import io.saasforge.file.domain.FileVisibility;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DataIntegrityViolationException;

import java.io.ByteArrayInputStream;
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
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class DocumentTemplateManagementApplicationServiceTest {

    private static final Instant NOW = Instant.parse("2026-08-12T05:00:00Z");

    private final RecordingTemplateRepository templates = new RecordingTemplateRepository();
    private final RecordingMappingRepository mappings = new RecordingMappingRepository();
    private final FileApplicationService files = mock(FileApplicationService.class);
    private final DocumentTemplatePublicationService publications = mock(DocumentTemplatePublicationService.class);
    private final DocumentTemplateManagementApplicationService service =
            new DocumentTemplateManagementApplicationService(
                    templates,
                    mappings,
                    files,
                    new AtomicLong(8100)::incrementAndGet,
                    Clock.fixed(NOW, ZoneOffset.UTC),
                    publications
            );

    @Test
    void rejectsOversizedCreateAndReplacementBeforeUploadingOrChangingMetadata() {
        var oversized = new DocumentTemplateManagementApplicationService.TemplateFileUpload("template.docx",
                DocumentTemplateManagementApplicationService.DOCX_CONTENT_TYPE, 16L * 1024 * 1024 + 1,
                new ByteArrayInputStream(new byte[0]));
        var command = new DocumentTemplateManagementApplicationService.SaveDocumentTemplateCommand(null,
                "AGREEMENT", "v1", "Agreement", DocumentTemplateType.DOCX_TEXT, DocumentTemplateStatus.ACTIVE, Map.of());
        assertThatThrownBy(() -> service.create(context(), command, oversized))
                .isInstanceOf(ApplicationException.class).hasMessageContaining("16 MiB");
        assertThatThrownBy(() -> service.replaceFile(context(), 8101L, 0L, oversized))
                .isInstanceOf(ApplicationException.class).hasMessageContaining("16 MiB");
        verify(files, never()).directUpload(any());
        assertThat(templates.saveEvents).isEmpty();
    }

    @Test
    void createsTemplateWithUploadedFileAndDefaultMapping() throws Exception {
        FileAsset uploaded = file("doc-file-1", "template.docx",
                "application/vnd.openxmlformats-officedocument.wordprocessingml.document");
        when(files.directUpload(any())).thenReturn(uploaded);
        when(files.listByBizRefAndRole(any(), any(), any(), any())).thenReturn(List.of(uploaded));

        DocumentTemplateManagementApplicationService.DocumentTemplateDetail detail = service.create(
                context(),
                new DocumentTemplateManagementApplicationService.SaveDocumentTemplateCommand(
                        null,
                        "SERVICE_AGREEMENT",
                        "v1",
                        "服务协议",
                        DocumentTemplateType.DOCX_TEXT,
                        DocumentTemplateStatus.ACTIVE,
                        Map.of("placeholderSyntax", "${name}")
                ),
                upload("template.docx", "application/vnd.openxmlformats-officedocument.wordprocessingml.document")
        );

        assertThat(detail.template().id()).isEqualTo(8101L);
        assertThat(detail.template().appId()).isEqualTo(1L);
        assertThat(detail.template().versionNo()).isEqualTo(0L);
        assertThat(detail.template().source().fileCode()).isEqualTo("doc-file-1");
        assertThat(maintenance(detail.template(), "createdBy")).isEqualTo(1001L);
        assertThat(maintenance(detail.template(), "updatedBy")).isEqualTo(1001L);
        assertThat(maintenance(detail.template(), "createdAt")).isEqualTo(NOW);
        assertThat(maintenance(detail.mappings().getFirst(), "createdBy")).isEqualTo(1001L);
        assertThat(maintenance(detail.mappings().getFirst(), "updatedBy")).isEqualTo(1001L);
        assertThat(detail.currentFile()).isNotNull();
        assertThat(detail.mappings()).hasSize(1);
        assertThat(detail.mappings().getFirst().mappingCode()).isEqualTo("default");
        assertThat(templates.saveEvents).extracting(DocumentTemplate::source)
                .extracting(DocumentTemplateSource::fileCode)
                .containsExactly("doc-file-1");

        ArgumentCaptor<DirectFileUploadCommand> uploadCaptor =
                ArgumentCaptor.forClass(DirectFileUploadCommand.class);
        verify(files).directUpload(uploadCaptor.capture());
        verify(files, never()).directUploadReplacingActiveRole(any());
        assertThat(uploadCaptor.getValue().bizType())
                .isEqualTo(DocumentTemplateFiles.BIZ_TYPE);
        assertThat(uploadCaptor.getValue().bizId()).isEqualTo("8101");
        assertThat(uploadCaptor.getValue().bizRole())
                .isEqualTo(DocumentTemplateFiles.BIZ_ROLE_SOURCE_FILE);
        assertThat(uploadCaptor.getValue().visibility()).isEqualTo(FileVisibility.INTERNAL);
        assertThat(uploadCaptor.getValue().sensitivityLevel()).isEqualTo(FileSensitivityLevel.INTERNAL);
        assertThat(uploadCaptor.getValue().idempotencyKey()).startsWith("document-template:8101:");
    }

    @Test
    void updatesMetadataAndReplacesFileUsingOptimisticVersion() throws Exception {
        DocumentTemplate existing = template(DocumentTemplateStatus.ACTIVE, 2L);
        templates.saved.add(existing);
        FileAsset replacement = file("doc-file-2", "template-v2.pdf", "application/pdf");
        when(files.directUpload(any())).thenReturn(replacement);
        when(files.listByBizRefAndRole(any(), any(), any(), any())).thenReturn(List.of(replacement));

        DocumentTemplateManagementApplicationService.DocumentTemplateDetail updated = service.update(
                context(),
                existing.id(),
                new DocumentTemplateManagementApplicationService.SaveDocumentTemplateCommand(
                        2L,
                        "SERVICE_AGREEMENT",
                        "v2",
                        "服务协议 v2",
                        DocumentTemplateType.DOCX_TEXT,
                        DocumentTemplateStatus.ACTIVE,
                        Map.of()
                )
        );
        DocumentTemplateManagementApplicationService.DocumentTemplateDetail replaced = service.replaceFile(
                context(),
                existing.id(),
                3L,
                upload("template-v2.pdf", "application/pdf")
        );

        assertThat(updated.template().templateVersion()).isEqualTo("v2");
        assertThat(updated.template().versionNo()).isEqualTo(3L);
        assertThat(replaced.template().source().fileCode()).isEqualTo("doc-file-2");
        assertThat(replaced.template().checksumSha256()).isEqualTo("checksum-doc-file-2");
        assertThat(replaced.template().versionNo()).isEqualTo(4L);
    }

    @Test
    void replacesSameNamedFilesWithDistinctUploadAttempts() throws Exception {
        DocumentTemplate existing = template(DocumentTemplateStatus.ACTIVE, 2L);
        templates.saved.add(existing);
        when(files.directUpload(any()))
                .thenReturn(file("doc-file-2", "template.docx",
                        "application/vnd.openxmlformats-officedocument.wordprocessingml.document"))
                .thenReturn(file("doc-file-3", "template.docx",
                        "application/vnd.openxmlformats-officedocument.wordprocessingml.document"));
        when(files.listByBizRefAndRole(any(), any(), any(), any())).thenReturn(List.of(
                file("doc-file-2", "template.docx",
                        "application/vnd.openxmlformats-officedocument.wordprocessingml.document"),
                file("doc-file-3", "template.docx",
                        "application/vnd.openxmlformats-officedocument.wordprocessingml.document")
        ));

        service.replaceFile(context(), existing.id(), 2L,
                upload("template.docx", "application/vnd.openxmlformats-officedocument.wordprocessingml.document"));
        service.replaceFile(context(), existing.id(), 3L,
                upload("template.docx", "application/vnd.openxmlformats-officedocument.wordprocessingml.document"));

        ArgumentCaptor<DirectFileUploadCommand> uploadCaptor =
                ArgumentCaptor.forClass(DirectFileUploadCommand.class);
        verify(files, org.mockito.Mockito.times(2)).directUpload(uploadCaptor.capture());
        assertThat(uploadCaptor.getAllValues()).extracting(DirectFileUploadCommand::idempotencyKey)
                .doesNotHaveDuplicates();
        assertThat(uploadCaptor.getAllValues()).extracting(DirectFileUploadCommand::bizId)
                .containsExactly("8101", "8101");
    }

    @Test
    void listsTemplatesWhenCurrentFilePreviewIsNotGranted() {
        DocumentTemplate existing = template(DocumentTemplateStatus.ACTIVE, 0L);
        templates.saved.add(existing);
        when(files.listByBizRefAndRole(any(), any(), any(), any()))
                .thenThrow(new FileAccessDeniedException("missing file permission"));

        List<DocumentTemplateManagementApplicationService.DocumentTemplateDetail> result = service.list(context());

        assertThat(result).hasSize(1);
        assertThat(result.getFirst().template().id()).isEqualTo(existing.id());
        assertThat(result.getFirst().currentFile()).isNull();
    }

    @Test
    void listsOnlyTheFileReferencedByTheTemplateSourceWhenExtraBindingsExist() {
        DocumentTemplate existing = template(DocumentTemplateStatus.ACTIVE, 0L);
        templates.saved.add(existing);
        FileAsset extraBinding = file("extra-file", "unexpected.docx",
                "application/vnd.openxmlformats-officedocument.wordprocessingml.document");
        FileAsset referenced = file("doc-file-1", "template.docx",
                "application/vnd.openxmlformats-officedocument.wordprocessingml.document");
        when(files.listByBizRefAndRole(any(), any(), any(), any()))
                .thenReturn(List.of(extraBinding, referenced));

        DocumentTemplateManagementApplicationService.DocumentTemplateDetail result =
                service.get(context(), existing.id());

        assertThat(result.currentFile()).isNotNull();
        assertThat(result.currentFile().fileCode()).isEqualTo("doc-file-1");
        assertThat(result.currentFile().filename()).isEqualTo("template.docx");
    }

    @Test
    void deletesOnlyRetiredTemplatesAndMapsPersistenceConflicts() {
        DocumentTemplate active = template(DocumentTemplateStatus.ACTIVE, 0L);
        templates.saved.add(active);

        assertThatThrownBy(() -> service.delete(context(), active.id(), 0L, "cleanup"))
                .isInstanceOf(ApplicationException.class)
                .satisfies(error -> {
                    ApplicationException exception = (ApplicationException) error;
                    assertThat(exception.errorType()).isEqualTo(ErrorType.CONFLICT);
                    assertThat(exception.errorCode()).isEqualTo("DOCUMENT_TEMPLATE_DELETE_REQUIRES_RETIRED");
                });

        DocumentTemplate retired = active.withStatus(DocumentTemplateStatus.RETIRED, new MetadataMaintenanceActor(io.saasforge.security.PrincipalType.SYS_USER, 71L, null), NOW);
        templates.saved.clear();
        templates.saved.add(retired);
        templates.deleteFails = true;

        assertThatThrownBy(() -> service.delete(context(), retired.id(), retired.versionNo(), "cleanup"))
                .isInstanceOf(ApplicationException.class)
                .satisfies(error -> {
                    ApplicationException exception = (ApplicationException) error;
                    assertThat(exception.errorType()).isEqualTo(ErrorType.CONFLICT);
                    assertThat(exception.errorCode()).isEqualTo("DOCUMENT_TEMPLATE_IN_USE");
                });
    }

    @Test
    void createsUpdatesRetiresAndDeletesMappings() {
        DocumentTemplate template = template(DocumentTemplateStatus.ACTIVE, 0L);
        templates.saved.add(template);
        DocumentTemplateMappingDefinition definition = mappingDefinition("companyName");

        DocumentTemplateManagementApplicationService.DocumentTemplateDetail created = service.createMapping(
                context(),
                template.id(),
                new DocumentTemplateManagementApplicationService.SaveDocumentTemplateMappingCommand(
                        null,
                        "channel",
                        "渠道字段映射",
                        DocumentTemplateMappingStatus.ACTIVE,
                        definition
                )
        );
        DocumentTemplateMapping mapping = created.mappings().stream()
                .filter(value -> value.mappingCode().equals("channel"))
                .findFirst()
                .orElseThrow();

        DocumentTemplateManagementApplicationService.DocumentTemplateDetail updated = service.updateMapping(
                context(),
                template.id(),
                mapping.id(),
                new DocumentTemplateManagementApplicationService.SaveDocumentTemplateMappingCommand(
                        mapping.versionNo(),
                        "channel_v2",
                        "渠道字段映射 v2",
                        DocumentTemplateMappingStatus.RETIRED,
                        mappingDefinition("companyNameEnglish")
                )
        );
        service.deleteMapping(context(), template.id(), mapping.id(), mapping.versionNo() + 1);

        assertThat(created.mappings()).hasSize(1);
        assertThat(updated.mappings()).extracting(DocumentTemplateMapping::mappingCode)
                .contains("channel_v2");
        assertThat(mappings.deletedMappingIds).containsExactly(mapping.id());
    }

    @Test
    void reportsMappingInUseWhenDeletingReferencedMapping() {
        DocumentTemplate template = template(DocumentTemplateStatus.ACTIVE, 0L);
        DocumentTemplateMapping mapping = mapping(template.id(), 0L);
        templates.saved.add(template);
        mappings.saved.put(mapping.id(), mapping);
        mappings.deleteFails = true;

        assertThatThrownBy(() -> service.deleteMapping(context(), template.id(), mapping.id(), mapping.versionNo()))
                .isInstanceOf(ApplicationException.class)
                .satisfies(error -> {
                    ApplicationException exception = (ApplicationException) error;
                    assertThat(exception.errorType()).isEqualTo(ErrorType.CONFLICT);
                    assertThat(exception.errorCode()).isEqualTo("DOCUMENT_TEMPLATE_MAPPING_IN_USE");
                });
    }

    @Test
    void savingMappingsDoesNotResolveTemplateFiles() {
        DocumentTemplate template = template(DocumentTemplateStatus.ACTIVE, 0L);
        DocumentTemplateMapping mapping = mapping(template.id(), 0L);
        templates.saved.add(template);
        mappings.saved.put(mapping.id(), mapping);

        DocumentTemplateManagementApplicationService.DocumentTemplateDetail created = service.createMapping(
                context(),
                template.id(),
                new DocumentTemplateManagementApplicationService.SaveDocumentTemplateMappingCommand(
                        null,
                        "channel",
                        "渠道字段映射",
                        DocumentTemplateMappingStatus.ACTIVE,
                        mappingDefinition("companyName")
                )
        );
        DocumentTemplateManagementApplicationService.DocumentTemplateDetail updated = service.updateMapping(
                context(),
                template.id(),
                mapping.id(),
                new DocumentTemplateManagementApplicationService.SaveDocumentTemplateMappingCommand(
                        mapping.versionNo(),
                        "default",
                        "默认映射 v2",
                        DocumentTemplateMappingStatus.ACTIVE,
                        mappingDefinition("companyNameEnglish")
                )
        );

        assertThat(created.currentFile()).isNull();
        assertThat(updated.currentFile()).isNull();
        verify(files, never()).listByBizRefAndRole(any(), any(), any(), any());
    }

    @Test
    void rejectsUnsupportedTemplateFiles() {
        assertThatThrownBy(() -> service.create(
                context(),
                new DocumentTemplateManagementApplicationService.SaveDocumentTemplateCommand(
                        null,
                        "BAD",
                        "v1",
                        "Bad",
                        DocumentTemplateType.DOCX_TEXT,
                        DocumentTemplateStatus.ACTIVE,
                        Map.of()
                ),
                upload("bad.txt", "text/plain")
        )).isInstanceOf(ApplicationException.class)
                .satisfies(error -> assertThat(((ApplicationException) error).errorCode())
                        .isEqualTo("DOCUMENT_TEMPLATE_FILE_INVALID"));
    }

    @Test
    void actualTemplateEditPreservesCreatorAndUsesTrustedEditorAndClock() {
        var existing = template(DocumentTemplateStatus.ACTIVE, 2L);
        templates.saved.add(existing);
        var updated = service.update(context(), existing.id(),
                new DocumentTemplateManagementApplicationService.SaveDocumentTemplateCommand(2L, existing.templateCode(),
                        existing.templateVersion(), "Edited name", existing.templateType(), existing.status(), existing.configPayload()));
        assertThat(maintenance(updated.template(), "createdBy")).isEqualTo(71L);
        assertThat(maintenance(updated.template(), "createdAt")).isEqualTo(Instant.EPOCH);
        assertThat(maintenance(updated.template(), "updatedBy")).isEqualTo(1001L);
        assertThat(maintenance(updated.template(), "updatedAt")).isEqualTo(NOW);
        assertThat(updated.template().versionNo()).isEqualTo(3L);
    }

    @Test
    void unchangedTemplateAndMappingDoNotWriteOrStageAnotherRevision() {
        var existing = template(DocumentTemplateStatus.ACTIVE, 2L);
        var mapping = mapping(existing.id(), 4L);
        templates.saved.add(existing); mappings.saved.put(mapping.id(), mapping);
        var unchanged = service.update(context(), existing.id(),
                new DocumentTemplateManagementApplicationService.SaveDocumentTemplateCommand(2L, existing.templateCode(),
                        existing.templateVersion(), existing.templateName(), existing.templateType(), existing.status(), existing.configPayload()));
        service.updateMapping(context(), existing.id(), mapping.id(),
                new DocumentTemplateManagementApplicationService.SaveDocumentTemplateMappingCommand(4L, mapping.mappingCode(),
                        mapping.mappingName(), mapping.status(), mapping.definition()));
        assertThat(unchanged.template()).isSameAs(existing);
        assertThat(templates.saveEvents).isEmpty();
        assertThat(mappings.saved.get(mapping.id())).isSameAs(mapping);
        verify(publications, never()).stage(any(), any());
    }

    @Test
    void mappingEditPreservesCreatorAndUsesActualEditorAndClock() {
        var existing = template(DocumentTemplateStatus.ACTIVE, 2L); var mapping = mapping(existing.id(), 4L);
        templates.saved.add(existing); mappings.saved.put(mapping.id(), mapping);
        service.updateMapping(context(), existing.id(), mapping.id(),
                new DocumentTemplateManagementApplicationService.SaveDocumentTemplateMappingCommand(4L, mapping.mappingCode(),
                        "Edited mapping", mapping.status(), mapping.definition()));
        var changed = mappings.saved.get(mapping.id());
        assertThat(maintenance(changed, "createdBy")).isEqualTo(71L);
        assertThat(maintenance(changed, "updatedBy")).isEqualTo(1001L);
        assertThat(maintenance(changed, "createdAt")).isEqualTo(Instant.EPOCH);
        assertThat(maintenance(changed, "updatedAt")).isEqualTo(NOW);
        assertThat(changed.versionNo()).isEqualTo(5L);
    }

    @Test void rejectsCustomerAndUnregisteredSystemAtTheApplicationBoundary() {
        var existing = template(DocumentTemplateStatus.ACTIVE, 0L); templates.saved.add(existing);
        var command = new DocumentTemplateManagementApplicationService.SaveDocumentTemplateCommand(0L, existing.templateCode(), existing.templateVersion(),
                "Invalid caller edit", existing.templateType(), existing.status(), existing.configPayload());
        var customer = new SecurityContext(context().tenantContext(), context().appContext(),
                new io.saasforge.security.SecurityActor(PrincipalType.CUSTOMER, 31L, "Customer", null), Set.of(), Set.of(), List.of(), "document-test");
        var system = SecurityContext.systemExecution(context().tenantContext(), context().appContext(), "document-test", "migration:document-test");
        for (var invalid : List.of(customer, system)) assertThatThrownBy(() -> service.update(invalid, existing.id(), command))
                .isInstanceOfSatisfying(ApplicationException.class, failure -> assertThat(failure.errorType()).isEqualTo(io.saasforge.error.ErrorType.FORBIDDEN));
        assertThat(templates.saveEvents).isEmpty();
    }

    private static Object maintenance(Object configuration, String field) {
        try { return configuration.getClass().getMethod(field).invoke(configuration); }
        catch (ReflectiveOperationException missing) {
            throw new AssertionError("Document mutable configuration must expose its trusted maintenance fact: " + field, missing);
        }
    }

    private static SecurityContext context() {
        return new SecurityContext(
                new TenantContext(1L, "default", "PLATFORM", "Default", 0),
                new AppContext(1L, "app-one", "App One", 0L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 1001L, "admin", "INTERNAL"),
                Set.of(),
                Set.of(
                        "document:template:read",
                        "document:template:manage",
                        "document:template:delete"
                ),
                List.of(),
                "trace"
        );
    }

    private static DocumentTemplateManagementApplicationService.TemplateFileUpload upload(
            String filename,
            String contentType
    ) {
        return new DocumentTemplateManagementApplicationService.TemplateFileUpload(
                filename,
                contentType,
                8L,
                new ByteArrayInputStream("template".getBytes())
        );
    }

    private static FileAsset file(String fileCode, String filename, String contentType) {
        return FileAsset.availableDirect(
                7001L,
                1L,
                fileCode,
                filename,
                contentType,
                filename.substring(filename.lastIndexOf('.') + 1),
                8L,
                "checksum-" + fileCode,
                "local",
                "bucket",
                "objects/" + fileCode,
                "document-template:" + fileCode,
                FileSensitivityLevel.INTERNAL,
                FileActorType.SYS_USER,
                1001L,
                NOW
        );
    }

    private static DocumentTemplate template(DocumentTemplateStatus status, Long versionNo) {
        return new DocumentTemplate(
                8101L,
                1L,
                "SERVICE_AGREEMENT",
                "v1",
                "服务协议",
                DocumentTemplateType.DOCX_TEXT,
                DocumentTemplateSource.fileAsset(1L, "doc-file-1"),
                "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                "checksum-doc-file-1",
                status,
                Map.of(),
                versionNo
        , io.saasforge.document.domain.DocumentTemplateAudit.created(new MetadataMaintenanceActor(io.saasforge.security.PrincipalType.SYS_USER, 71L, null), java.time.Instant.EPOCH));
    }

    private static DocumentTemplateMapping mapping(Long templateId, Long versionNo) {
        return new DocumentTemplateMapping(
                9101L,
                1L,
                templateId,
                "default",
                "默认映射",
                DocumentTemplateMappingStatus.ACTIVE,
                mappingDefinition("companyName"),
                versionNo
        , io.saasforge.document.domain.DocumentTemplateAudit.created(new MetadataMaintenanceActor(io.saasforge.security.PrincipalType.SYS_USER, 71L, null), java.time.Instant.EPOCH));
    }

    private static DocumentTemplateMappingDefinition mappingDefinition(String targetField) {
        return new DocumentTemplateMappingDefinition(List.of(new DocumentFieldMappingRule(
                targetField,
                "company.name",
                DocumentFieldMappingType.TEXT,
                true,
                null,
                List.of(),
                null,
                null,
                false
        )));
    }

    private static final class RecordingTemplateRepository implements DocumentTemplateRepository {

        private final List<DocumentTemplate> saved = new ArrayList<>();
        private final List<DocumentTemplate> saveEvents = new ArrayList<>();
        private boolean deleteFails;

        @Override
        public Optional<DocumentTemplate> findActive(Long appId, String templateCode, String templateVersion) {
            return saved.stream()
                    .filter(template -> template.appId().equals(appId))
                    .filter(template -> template.templateCode().equals(templateCode))
                    .filter(template -> template.templateVersion().equals(templateVersion))
                    .filter(template -> template.status() == DocumentTemplateStatus.ACTIVE)
                    .findFirst();
        }

        @Override
        public Optional<DocumentTemplate> findActiveById(Long appId, Long templateId) {
            return saved.stream()
                    .filter(template -> template.appId().equals(appId))
                    .filter(template -> template.id().equals(templateId))
                    .filter(template -> template.status() == DocumentTemplateStatus.ACTIVE)
                    .findFirst();
        }

        @Override
        public List<DocumentTemplate> findActiveByAppId(Long appId) {
            return saved.stream()
                    .filter(template -> template.appId().equals(appId))
                    .filter(template -> template.status() == DocumentTemplateStatus.ACTIVE)
                    .toList();
        }

        @Override
        public Optional<DocumentTemplate> findById(Long appId, Long templateId) {
            return saved.stream()
                    .filter(template -> template.appId().equals(appId))
                    .filter(template -> template.id().equals(templateId))
                    .findFirst();
        }

        @Override
        public List<DocumentTemplate> findByAppId(Long appId) {
            return saved.stream()
                    .filter(template -> template.appId().equals(appId))
                    .toList();
        }

        @Override
        public void save(DocumentTemplate template) {
            saveEvents.add(template);
            saved.removeIf(candidate -> candidate.id().equals(template.id()));
            saved.add(template);
        }

        @Override
        public boolean delete(Long appId, Long templateId, long expectedVersionNo) {
            if (deleteFails) {
                throw new DataIntegrityViolationException("referenced by contract_template_version");
            }
            return saved.removeIf(template -> template.appId().equals(appId)
                    && template.id().equals(templateId)
                    && template.versionNo() == expectedVersionNo);
        }
    }

    private static final class RecordingMappingRepository implements DocumentTemplateMappingRepository {

        private final Map<Long, DocumentTemplateMapping> saved = new LinkedHashMap<>();
        private final List<Long> deletedMappingIds = new ArrayList<>();
        private boolean deleteFails;

        @Override
        public Optional<DocumentTemplateMapping> findActive(Long appId, Long templateId, String mappingCode) {
            return saved.values().stream()
                    .filter(mapping -> mapping.templateId().equals(templateId))
                    .filter(mapping -> mapping.mappingCode().equals(mappingCode))
                    .filter(mapping -> mapping.status() == DocumentTemplateMappingStatus.ACTIVE)
                    .findFirst();
        }

        @Override
        public Optional<DocumentTemplateMapping> findActiveById(Long appId, Long templateId, Long mappingId) {
            return saved.values().stream()
                    .filter(mapping -> mapping.appId().equals(appId))
                    .filter(mapping -> mapping.templateId().equals(templateId))
                    .filter(mapping -> mapping.id().equals(mappingId))
                    .filter(mapping -> mapping.status() == DocumentTemplateMappingStatus.ACTIVE)
                    .findFirst();
        }

        @Override
        public List<DocumentTemplateMapping> findActiveByAppIdAndTemplateId(Long appId, Long templateId) {
            return saved.values().stream()
                    .filter(mapping -> mapping.appId().equals(appId))
                    .filter(mapping -> mapping.templateId().equals(templateId))
                    .filter(mapping -> mapping.status() == DocumentTemplateMappingStatus.ACTIVE)
                    .toList();
        }

        @Override
        public List<DocumentTemplateMapping> findByAppIdAndTemplateId(Long appId, Long templateId) {
            return saved.values().stream()
                    .filter(mapping -> mapping.appId().equals(appId))
                    .filter(mapping -> mapping.templateId().equals(templateId))
                    .toList();
        }

        @Override
        public Optional<DocumentTemplateMapping> findById(Long appId, Long templateId, Long mappingId) {
            return saved.values().stream()
                    .filter(mapping -> mapping.appId().equals(appId))
                    .filter(mapping -> mapping.templateId().equals(templateId))
                    .filter(mapping -> mapping.id().equals(mappingId))
                    .findFirst();
        }

        @Override
        public void save(DocumentTemplateMapping mapping) {
            saved.put(mapping.id(), mapping);
        }

        @Override
        public boolean delete(Long appId, Long templateId, Long mappingId, long expectedVersionNo) {
            if (deleteFails) {
                throw new DataIntegrityViolationException("referenced by contract_template_version");
            }
            DocumentTemplateMapping mapping = saved.get(mappingId);
            if (mapping == null
                    || !mapping.appId().equals(appId)
                    || !mapping.templateId().equals(templateId)
                    || mapping.versionNo() != expectedVersionNo) {
                return false;
            }
            saved.remove(mappingId);
            deletedMappingIds.add(mappingId);
            return true;
        }

        @Override
        public void deleteByTemplate(Long appId, Long templateId) {
            saved.values().removeIf(mapping -> mapping.appId().equals(appId)
                    && mapping.templateId().equals(templateId));
        }
    }
}
