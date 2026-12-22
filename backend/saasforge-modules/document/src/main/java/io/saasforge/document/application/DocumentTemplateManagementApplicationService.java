package io.saasforge.document.application;

import io.saasforge.document.domain.DocumentFieldMappingRule;
import io.saasforge.document.domain.DocumentFieldMappingType;
import io.saasforge.document.domain.DocumentTemplate;
import io.saasforge.metadata.installation.MetadataMaintenanceActor;
import io.saasforge.document.domain.DocumentTemplateAudit;
import io.saasforge.document.domain.DocumentTemplateFileLimits;
import io.saasforge.document.domain.DocumentTemplateMapping;
import io.saasforge.document.domain.DocumentTemplateMappingDefinition;
import io.saasforge.document.domain.DocumentTemplateMappingStatus;
import io.saasforge.document.domain.DocumentTemplateSource;
import io.saasforge.document.domain.DocumentTemplateSourceType;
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
import io.saasforge.file.domain.FileSensitivityLevel;
import io.saasforge.file.domain.FileVisibility;
import io.saasforge.security.SecurityContext;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.transaction.annotation.Transactional;

import java.io.InputStream;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Supplier;

public class DocumentTemplateManagementApplicationService {

    public static final String DOCX_CONTENT_TYPE =
            "application/vnd.openxmlformats-officedocument.wordprocessingml.document";
    public static final String PDF_CONTENT_TYPE = "application/pdf";

    private static final DocumentTemplateMappingDefinition EMPTY_MAPPING =
            new DocumentTemplateMappingDefinition(List.of());

    private final DocumentTemplateRepository templates;
    private final DocumentTemplateMappingRepository mappings;
    private final FileApplicationService files;
    private final Supplier<Long> idSupplier;
    private final Clock clock;
    private final DocumentTemplatePublicationService publications;

    public DocumentTemplateManagementApplicationService(
            DocumentTemplateRepository templates,
            DocumentTemplateMappingRepository mappings,
            FileApplicationService files,
            Supplier<Long> idSupplier,
            Clock clock,
            DocumentTemplatePublicationService publications
    ) {
        this.templates = Objects.requireNonNull(templates, "templates must not be null");
        this.mappings = Objects.requireNonNull(mappings, "mappings must not be null");
        this.files = Objects.requireNonNull(files, "files must not be null");
        this.idSupplier = Objects.requireNonNull(idSupplier, "idSupplier must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
        this.publications = Objects.requireNonNull(publications, "publications");
    }

    public List<DocumentTemplateDetail> list(SecurityContext context) {
        SecurityContext requiredContext = requireReadContext(context);
        return templates.findByAppId(requiredContext.appId()).stream()
                .map(template -> detail(requiredContext, template))
                .toList();
    }

    public DocumentTemplateDetail get(SecurityContext context, Long templateId) {
        SecurityContext requiredContext = requireReadContext(context);
        return detail(requiredContext, requireTemplate(requiredContext, templateId));
    }

    @Transactional
    public DocumentTemplateDetail create(
            SecurityContext context,
            SaveDocumentTemplateCommand command,
            TemplateFileUpload file
    ) {
        SecurityContext requiredContext = requireContext(context);
        SaveDocumentTemplateCommand requiredCommand = command.requireForCreate();
        TemplateFileUpload requiredFile = validateFile(file);
        DocumentTemplateType type = templateType(requiredFile);
        if (requiredCommand.templateType() != type) {
            throw invalidFile();
        }
        Long templateId = nextId();
        FileAsset asset = upload(requiredContext, String.valueOf(templateId), requiredFile);
        DocumentTemplate template = new DocumentTemplate(
                templateId,
                requiredContext.appId(),
                normalizedCode(requiredCommand.templateCode()),
                requiredText(requiredCommand.templateVersion(), "templateVersion must not be blank"),
                requiredText(requiredCommand.templateName(), "templateName must not be blank"),
                type,
                DocumentTemplateSource.fileAsset(requiredContext.tenantId(), asset.fileCode()),
                requiredFile.contentType(),
                asset.checksumSha256(),
                requiredCommand.status(),
                requiredCommand.configPayload(),
                0L,
                DocumentTemplateAudit.created(MetadataMaintenanceActor.from(requiredContext), clock.instant())
        );
        templates.save(template);
        mappings.save(new DocumentTemplateMapping(
                nextId(),
                requiredContext.appId(),
                templateId,
                "default",
                "默认字段映射",
                DocumentTemplateMappingStatus.ACTIVE,
                EMPTY_MAPPING,
                0L,
                DocumentTemplateAudit.created(MetadataMaintenanceActor.from(requiredContext), template.createdAt())
        ));
        publications.stage(requiredContext, template.id());
        return detail(requiredContext, requireTemplate(requiredContext, template.id()));
    }

    @Transactional
    public DocumentTemplateDetail update(
            SecurityContext context,
            Long templateId,
            SaveDocumentTemplateCommand command
    ) {
        SecurityContext requiredContext = requireContext(context);
        SaveDocumentTemplateCommand requiredCommand = command.requireForUpdate();
        publications.lockForEdit(requiredContext, templateId);
        DocumentTemplate existing = requireTemplate(requiredContext, templateId);
        requireVersion(existing.versionNo(), requiredCommand.versionNo());
        publications.requireTemplateIdentity(requiredContext, templateId,
                normalizedCode(requiredCommand.templateCode()),
                requiredText(requiredCommand.templateVersion(), "templateVersion must not be blank"));
        if (requiredCommand.templateType() != existing.templateType()) {
            throw new ApplicationException(
                    ErrorType.CONFLICT,
                    "DOCUMENT_TEMPLATE_TYPE_REPLACE_REQUIRED",
                    "document template type changes require replacing the source file"
            );
        }
        DocumentTemplate updated = existing.withMetadata(
                normalizedCode(requiredCommand.templateCode()),
                requiredText(requiredCommand.templateVersion(), "templateVersion must not be blank"),
                requiredText(requiredCommand.templateName(), "templateName must not be blank"),
                requiredCommand.status(),
                requiredCommand.configPayload(),
                MetadataMaintenanceActor.from(requiredContext), clock.instant()
        );
        if (updated == existing) return detail(requiredContext, existing);
        saveTemplate(updated);
        publications.stage(requiredContext, updated.id());
        return detail(requiredContext, requireTemplate(requiredContext, updated.id()));
    }

    @Transactional
    public DocumentTemplateDetail replaceFile(
            SecurityContext context,
            Long templateId,
            long expectedVersionNo,
            TemplateFileUpload file
    ) {
        SecurityContext requiredContext = requireContext(context);
        TemplateFileUpload requiredFile = validateFile(file);
        publications.lockForEdit(requiredContext, templateId);
        DocumentTemplate existing = requireTemplate(requiredContext, templateId);
        requireVersion(existing.versionNo(), expectedVersionNo);
        DocumentTemplateType type = templateType(requiredFile);
        FileAsset asset = upload(requiredContext, String.valueOf(existing.id()), requiredFile);
        DocumentTemplate updated = existing.withSource(
                type,
                DocumentTemplateSource.fileAsset(requiredContext.tenantId(), asset.fileCode()),
                requiredFile.contentType(),
                asset.checksumSha256(),
                MetadataMaintenanceActor.from(requiredContext), clock.instant()
        );
        if (updated == existing) return detail(requiredContext, existing);
        saveTemplate(updated);
        publications.stage(requiredContext, updated.id());
        return detail(requiredContext, requireTemplate(requiredContext, updated.id()));
    }

    @Transactional
    public DocumentTemplateDetail retire(SecurityContext context, Long templateId, long expectedVersionNo) {
        SecurityContext requiredContext = requireContext(context);
        publications.lockForEdit(requiredContext, templateId);
        DocumentTemplate existing = requireTemplate(requiredContext, templateId);
        requireVersion(existing.versionNo(), expectedVersionNo);
        DocumentTemplate retired = existing.withStatus(DocumentTemplateStatus.RETIRED, MetadataMaintenanceActor.from(requiredContext), clock.instant());
        if (retired == existing) return detail(requiredContext, existing);
        saveTemplate(retired);
        publications.stage(requiredContext, retired.id());
        return detail(requiredContext, requireTemplate(requiredContext, retired.id()));
    }

    @Transactional
    public void delete(SecurityContext context, Long templateId, long expectedVersionNo, String reason) {
        SecurityContext requiredContext = requireContext(context);
        publications.lockForEdit(requiredContext, templateId);
        DocumentTemplate existing = requireTemplate(requiredContext, templateId);
        requireVersion(existing.versionNo(), expectedVersionNo);
        if (existing.status() != DocumentTemplateStatus.RETIRED) {
            throw new ApplicationException(
                    ErrorType.CONFLICT,
                    "DOCUMENT_TEMPLATE_DELETE_REQUIRES_RETIRED",
                    "document template must be retired before deletion"
            );
        }
        publications.requireDeletion(requiredContext, templateId);
        try {
            mappings.deleteByTemplate(requiredContext.appId(), existing.id());
            files.deleteInternal(
                    new DeleteInternalFilesCommand(
                            requiredContext.tenantId(),
                            DocumentTemplateFiles.BIZ_TYPE,
                            String.valueOf(existing.id()),
                            Set.of(DocumentTemplateFiles.BIZ_ROLE_SOURCE_FILE),
                            hasText(reason) ? reason : "document template deleted"
                    ),
                    new io.saasforge.file.application.InternalFileExecutionContext(
                            requiredContext.appContext(),
                            "document-template:" + existing.id()
                    )
            );
            if (!templates.delete(requiredContext.appId(), existing.id(), expectedVersionNo)) {
                throw conflict();
            }
        } catch (DataIntegrityViolationException exception) {
            throw inUse(exception);
        }
    }

    @Transactional
    public DocumentTemplateDetail createMapping(
            SecurityContext context,
            Long templateId,
            SaveDocumentTemplateMappingCommand command
    ) {
        SecurityContext requiredContext = requireContext(context);
        SaveDocumentTemplateMappingCommand requiredCommand = command.requireForCreate();
        publications.lockForEdit(requiredContext, templateId);
        DocumentTemplate template = requireTemplate(requiredContext, templateId);
        DocumentTemplateMapping mapping = new DocumentTemplateMapping(
                nextId(),
                requiredContext.appId(),
                template.id(),
                normalizedCode(requiredCommand.mappingCode()),
                requiredText(requiredCommand.mappingName(), "mappingName must not be blank"),
                requiredCommand.status(),
                requiredCommand.definition(),
                0L,
                DocumentTemplateAudit.created(MetadataMaintenanceActor.from(requiredContext), clock.instant())
        );
        mappings.save(mapping);
        publications.stage(requiredContext, template.id());
        return mappingDetail(requiredContext, requireTemplate(requiredContext, template.id()));
    }

    @Transactional
    public DocumentTemplateDetail updateMapping(
            SecurityContext context,
            Long templateId,
            Long mappingId,
            SaveDocumentTemplateMappingCommand command
    ) {
        SecurityContext requiredContext = requireContext(context);
        SaveDocumentTemplateMappingCommand requiredCommand = command.requireForUpdate();
        publications.lockForEdit(requiredContext, templateId);
        DocumentTemplate template = requireTemplate(requiredContext, templateId);
        DocumentTemplateMapping existing = requireMapping(requiredContext, template.id(), mappingId);
        requireVersion(existing.versionNo(), requiredCommand.versionNo());
        DocumentTemplateMapping updated = existing.with(
                normalizedCode(requiredCommand.mappingCode()),
                requiredText(requiredCommand.mappingName(), "mappingName must not be blank"),
                requiredCommand.status(),
                requiredCommand.definition(),
                MetadataMaintenanceActor.from(requiredContext), clock.instant()
        );
        if (updated == existing) return mappingDetail(requiredContext, template);
        mappings.save(updated);
        publications.stage(requiredContext, template.id());
        return mappingDetail(requiredContext, requireTemplate(requiredContext, template.id()));
    }

    @Transactional
    public void deleteMapping(SecurityContext context, Long templateId, Long mappingId, long expectedVersionNo) {
        SecurityContext requiredContext = requireContext(context);
        publications.lockForEdit(requiredContext, templateId);
        DocumentTemplate template = requireTemplate(requiredContext, templateId);
        DocumentTemplateMapping mapping = requireMapping(requiredContext, template.id(), mappingId);
        requireVersion(mapping.versionNo(), expectedVersionNo);
        try {
            if (!mappings.delete(requiredContext.appId(), template.id(), mapping.id(), expectedVersionNo)) {
                throw conflict();
            }
            publications.stage(requiredContext, template.id());
        } catch (DataIntegrityViolationException exception) {
            throw mappingInUse(exception);
        }
    }

    private DocumentTemplateDetail detail(SecurityContext context, DocumentTemplate template) {
        List<DocumentTemplateMapping> mappingList = mappings.findByAppIdAndTemplateId(context.appId(), template.id());
        DocumentTemplateFile currentFile = currentFile(context, template);
        return new DocumentTemplateDetail(template, currentFile, mappingList, publications.head(template.appId(), template.id()));
    }

    private DocumentTemplateDetail mappingDetail(SecurityContext context, DocumentTemplate template) {
        List<DocumentTemplateMapping> mappingList = mappings.findByAppIdAndTemplateId(context.appId(), template.id());
        return new DocumentTemplateDetail(template, null, mappingList, publications.head(template.appId(), template.id()));
    }

    private DocumentTemplateFile currentFile(SecurityContext context, DocumentTemplate template) {
        if (template.source().type() != DocumentTemplateSourceType.FILE_ASSET) {
            return null;
        }
        String expectedFileCode = template.source().fileCode();
        try {
            return files.listByBizRefAndRole(
                            context,
                            DocumentTemplateFiles.BIZ_TYPE,
                            String.valueOf(template.id()),
                            DocumentTemplateFiles.BIZ_ROLE_SOURCE_FILE
                    )
                    .stream()
                    .filter(asset -> expectedFileCode.equals(asset.fileCode()))
                    .findFirst()
                    .map(DocumentTemplateFile::from)
                    .orElse(null);
        } catch (FileAccessDeniedException exception) {
            return null;
        }
    }

    private FileAsset upload(SecurityContext context, String bizId, TemplateFileUpload file) {
        DirectFileUploadCommand command = new DirectFileUploadCommand(
                context,
                file.filename(),
                file.contentType(),
                file.sizeBytes(),
                null,
                "DOCUMENT_TEMPLATE",
                DocumentTemplateFiles.BIZ_TYPE,
                bizId,
                DocumentTemplateFiles.BIZ_ROLE_SOURCE_FILE,
                FileVisibility.INTERNAL,
                FileSensitivityLevel.INTERNAL,
                "document-template:" + bizId + ":" + nextId(),
                file.inputStream()
        );
        // Every revision retains its authorized file binding; replacing a role would invalidate published content.
        return files.directUpload(command);
    }

    private void saveTemplate(DocumentTemplate template) {
        try {
            templates.save(template);
        } catch (OptimisticLockingFailureException exception) {
            throw conflict(exception);
        } catch (DataIntegrityViolationException exception) {
            throw conflict(exception);
        }
    }

    private DocumentTemplate requireTemplate(SecurityContext context, Long templateId) {
        Objects.requireNonNull(templateId, "templateId must not be null");
        return templates.findById(context.appId(), templateId)
                .orElseThrow(() -> new ApplicationException(
                        ErrorType.NOT_FOUND,
                        "DOCUMENT_TEMPLATE_NOT_FOUND",
                        "document template not found"
                ));
    }

    private DocumentTemplateMapping requireMapping(SecurityContext context, Long templateId, Long mappingId) {
        Objects.requireNonNull(mappingId, "mappingId must not be null");
        return mappings.findById(context.appId(), templateId, mappingId)
                .orElseThrow(() -> new ApplicationException(
                        ErrorType.NOT_FOUND,
                        "DOCUMENT_TEMPLATE_MAPPING_NOT_FOUND",
                        "document template mapping not found"
                ));
    }

    private static TemplateFileUpload validateFile(TemplateFileUpload file) {
        TemplateFileUpload required = Objects.requireNonNull(file, "file must not be null");
        if (required.sizeBytes() > DocumentTemplateFileLimits.MAXIMUM_SOURCE_BYTES) {
            throw new ApplicationException(ErrorType.BAD_REQUEST, "DOCUMENT_TEMPLATE_FILE_TOO_LARGE",
                    "文档模板文件不能超过 16 MiB，请压缩文件后重试");
        }
        if (required.sizeBytes() <= 0
                || !hasText(required.filename())
                || !hasText(required.contentType())
                || !contentTypeMatchesFilename(required.filename(), required.contentType())) {
            throw invalidFile();
        }
        return required;
    }

    private static boolean contentTypeMatchesFilename(String filename, String contentType) {
        String lower = filename.toLowerCase(java.util.Locale.ROOT);
        return (PDF_CONTENT_TYPE.equalsIgnoreCase(contentType) && lower.endsWith(".pdf"))
                || (DOCX_CONTENT_TYPE.equalsIgnoreCase(contentType) && lower.endsWith(".docx"));
    }

    private static DocumentTemplateType templateType(TemplateFileUpload file) {
        if (PDF_CONTENT_TYPE.equalsIgnoreCase(file.contentType())) {
            return DocumentTemplateType.PDF_ACROFORM;
        }
        if (DOCX_CONTENT_TYPE.equalsIgnoreCase(file.contentType())) {
            return DocumentTemplateType.DOCX_TEXT;
        }
        throw invalidFile();
    }

    private SecurityContext requireContext(SecurityContext context) {
        DocumentTemplatePublicationAuthority.requireActor(context);
        publications.requireManage(context);
        return Objects.requireNonNull(context, "context must not be null");
    }

    private SecurityContext requireReadContext(SecurityContext context) {
        publications.requireRead(context);
        return Objects.requireNonNull(context, "context must not be null");
    }

    private Long nextId() {
        return Objects.requireNonNull(idSupplier.get(), "generated id must not be null");
    }

    private static void requireVersion(long currentVersionNo, Long expectedVersionNo) {
        if (expectedVersionNo == null || currentVersionNo != expectedVersionNo) {
            throw conflict();
        }
    }

    private static ApplicationException conflict() {
        return conflict(null);
    }

    private static ApplicationException conflict(Throwable cause) {
        if (cause == null) {
            return new ApplicationException(
                    ErrorType.CONFLICT,
                    "DOCUMENT_TEMPLATE_CONFLICT",
                    "document template was modified concurrently"
            );
        }
        return new ApplicationException(
                ErrorType.CONFLICT,
                "DOCUMENT_TEMPLATE_CONFLICT",
                "document template was modified concurrently",
                cause
        );
    }

    private static ApplicationException inUse(Throwable cause) {
        return new ApplicationException(
                ErrorType.CONFLICT,
                "DOCUMENT_TEMPLATE_IN_USE",
                "document template is referenced by business data",
                cause
        );
    }

    private static ApplicationException mappingInUse(Throwable cause) {
        return new ApplicationException(
                ErrorType.CONFLICT,
                "DOCUMENT_TEMPLATE_MAPPING_IN_USE",
                "document template mapping is referenced by business data",
                cause
        );
    }

    private static ApplicationException invalidFile() {
        return new ApplicationException(
                ErrorType.BAD_REQUEST,
                "DOCUMENT_TEMPLATE_FILE_INVALID",
                "document template file must be PDF or DOCX"
        );
    }

    private static String normalizedCode(String value) {
        String text = requiredText(value, "code must not be blank");
        if (!text.matches("[A-Za-z0-9_-]+")) {
            throw new ApplicationException(ErrorType.BAD_REQUEST, "DOCUMENT_TEMPLATE_CODE_INVALID",
                    "document template codes may only contain letters, numbers, underscores, and dashes");
        }
        return text;
    }

    private static String requiredText(String value, String message) {
        if (value == null || value.isBlank()) {
            throw new ApplicationException(ErrorType.BAD_REQUEST, "DOCUMENT_TEMPLATE_INVALID", message);
        }
        return value.trim();
    }

    private static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }

    public record SaveDocumentTemplateCommand(
            Long versionNo,
            String templateCode,
            String templateVersion,
            String templateName,
            DocumentTemplateType templateType,
            DocumentTemplateStatus status,
            Map<String, Object> configPayload
    ) {
        public SaveDocumentTemplateCommand {
            status = status == null ? DocumentTemplateStatus.ACTIVE : status;
            configPayload = configPayload == null ? Map.of() : Map.copyOf(configPayload);
            Objects.requireNonNull(templateType, "templateType must not be null");
        }

        private SaveDocumentTemplateCommand requireForCreate() {
            if (versionNo != null) {
                throw new ApplicationException(ErrorType.BAD_REQUEST, "DOCUMENT_TEMPLATE_VERSION_NOT_ALLOWED",
                        "versionNo is not allowed when creating a document template");
            }
            return this;
        }

        private SaveDocumentTemplateCommand requireForUpdate() {
            if (versionNo == null) {
                throw new ApplicationException(ErrorType.BAD_REQUEST, "DOCUMENT_TEMPLATE_VERSION_REQUIRED",
                        "versionNo is required when updating a document template");
            }
            return this;
        }
    }

    public record SaveDocumentTemplateMappingCommand(
            Long versionNo,
            String mappingCode,
            String mappingName,
            DocumentTemplateMappingStatus status,
            DocumentTemplateMappingDefinition definition
    ) {
        public SaveDocumentTemplateMappingCommand {
            status = status == null ? DocumentTemplateMappingStatus.ACTIVE : status;
            definition = Objects.requireNonNull(definition, "definition must not be null");
        }

        private SaveDocumentTemplateMappingCommand requireForCreate() {
            if (versionNo != null) {
                throw new ApplicationException(ErrorType.BAD_REQUEST, "DOCUMENT_TEMPLATE_MAPPING_VERSION_NOT_ALLOWED",
                        "versionNo is not allowed when creating a document template mapping");
            }
            return this;
        }

        private SaveDocumentTemplateMappingCommand requireForUpdate() {
            if (versionNo == null) {
                throw new ApplicationException(ErrorType.BAD_REQUEST, "DOCUMENT_TEMPLATE_MAPPING_VERSION_REQUIRED",
                        "versionNo is required when updating a document template mapping");
            }
            return this;
        }
    }

    public record TemplateFileUpload(
            String filename,
            String contentType,
            Long sizeBytes,
            InputStream inputStream
    ) {
        public TemplateFileUpload {
            Objects.requireNonNull(sizeBytes, "sizeBytes must not be null");
            Objects.requireNonNull(inputStream, "inputStream must not be null");
        }
    }

    public record DocumentTemplateDetail(
            DocumentTemplate template,
            DocumentTemplateFile currentFile,
            List<DocumentTemplateMapping> mappings,
            io.saasforge.document.port.DocumentTemplateRevisionRepository.Head publication
    ) {
        public DocumentTemplateDetail {
            Objects.requireNonNull(template, "template must not be null");
            mappings = List.copyOf(Objects.requireNonNull(mappings, "mappings must not be null"));
        }
    }

    public record DocumentTemplateFile(
            String fileCode,
            String filename,
            String contentType,
            long sizeBytes,
            String checksumSha256
    ) {
        private static DocumentTemplateFile from(FileAsset asset) {
            return new DocumentTemplateFile(
                    asset.fileCode(),
                    asset.originalFilename(),
                    asset.contentType(),
                    asset.sizeBytes(),
                    asset.checksumSha256()
            );
        }
    }
}
