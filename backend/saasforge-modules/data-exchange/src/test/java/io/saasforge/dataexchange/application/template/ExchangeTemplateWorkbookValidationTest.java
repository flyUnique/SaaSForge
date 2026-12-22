package io.saasforge.dataexchange.application.template;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.dataexchange.application.common.ExchangePermissionCodes;
import io.saasforge.dataexchange.application.common.ExchangeConfigurationException;
import io.saasforge.dataexchange.adapter.spreadsheet.fesod.FesodSpreadsheetAdapter;
import io.saasforge.dataexchange.adapter.spreadsheet.fesod.TemporaryExchangeFileManager;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import io.saasforge.dataexchange.application.file.ArchiveExchangeFileCommand;
import io.saasforge.dataexchange.application.file.ArchivedExchangeFile;
import io.saasforge.dataexchange.application.file.ExchangeFileRole;
import io.saasforge.dataexchange.application.file.InternalFileHandle;
import io.saasforge.dataexchange.application.port.ExchangeFilePort;
import io.saasforge.dataexchange.application.port.ExchangeQueryRepository;
import io.saasforge.dataexchange.application.port.ExchangeTemplateRepository;
import io.saasforge.dataexchange.application.port.SpreadsheetPort;
import io.saasforge.dataexchange.application.spreadsheet.GeneratedSpreadsheet;
import io.saasforge.dataexchange.application.spreadsheet.RowBatchSource;
import io.saasforge.dataexchange.application.spreadsheet.SpreadsheetBatchConsumer;
import io.saasforge.dataexchange.application.spreadsheet.SpreadsheetFillRequest;
import io.saasforge.dataexchange.application.spreadsheet.SpreadsheetFormat;
import io.saasforge.dataexchange.application.spreadsheet.SpreadsheetReadRequest;
import io.saasforge.dataexchange.application.spreadsheet.SpreadsheetTemplateStampRequest;
import io.saasforge.dataexchange.application.spreadsheet.SpreadsheetValidationRequest;
import io.saasforge.dataexchange.application.spreadsheet.SpreadsheetValidationResult;
import io.saasforge.dataexchange.application.spreadsheet.SpreadsheetWriteRequest;
import io.saasforge.dataexchange.domain.common.ExchangeConfigSource;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.dataexchange.domain.template.ExchangeDirection;
import io.saasforge.dataexchange.domain.template.ExchangeProcessingMode;
import io.saasforge.dataexchange.domain.template.ExchangeTemplate;
import io.saasforge.dataexchange.domain.template.ExchangeTemplateVersion;
import io.saasforge.dataexchange.domain.template.ImportCommitMode;
import io.saasforge.dataexchange.domain.template.ImportExecutionMode;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityDataScope;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static io.saasforge.dataexchange.application.file.ExchangeFileRole.EXCHANGE_TEMPLATE_SOURCE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

class ExchangeTemplateWorkbookValidationTest {

    private static final Long TENANT_ID = 101L;
    private static final Long APP_ID = 2L;
    private static final Long TEMPLATE_ID = 4001L;
    private static final Long DRAFT_VERSION_ID = 4101L;
    private static final Instant NOW = Instant.parse("2026-07-15T08:00:00Z");

    @TempDir
    private Path tempDir;

    @Test
    void draftWorkbookIsValidatedStampedAndReboundBeforeSubmission() throws IOException {
        ExchangeTemplateRepository templates = mock(ExchangeTemplateRepository.class);
        ExchangeQueryRepository queries = mock(ExchangeQueryRepository.class);
        RecordingExchangeFilePort files = new RecordingExchangeFilePort(tempDir);
        RecordingSpreadsheetPort spreadsheets = new RecordingSpreadsheetPort(tempDir);
        ExchangeTemplate template = ExchangeTemplate.create(TEMPLATE_ID, APP_ID, "record-import", ExchangeDirection.IMPORT, MetadataScope.TENANT, TENANT_ID, NOW.minusSeconds(60));
        ExchangeTemplateVersion draft = ExchangeTemplateVersion.draft(
                DRAFT_VERSION_ID,
                TEMPLATE_ID,
                1,
                ExchangeConfigSource.ONLINE,
                ExchangeProcessingMode.STRICT_TEMPLATE,
                "file_draft",
                null,
                "record-import-handler",
                ImportCommitMode.ATOMIC,
                ImportExecutionMode.REQUIRE_CONFIRMATION,
                """
                        {
                          "sheetName": "Records",
                          "headers": ["Name", "Email"],
                          "headerRowNumber": 1,
                          "maxColumns": 10
                        }
                        """,
                1000,
                300,
                7001L,
                NOW.minusSeconds(30)
        );
        when(templates.findVersionForManagement(APP_ID, TENANT_ID, DRAFT_VERSION_ID))
                .thenReturn(Optional.of(draft));
        when(templates.findForManagement(APP_ID, TENANT_ID, TEMPLATE_ID)).thenReturn(Optional.of(template));
        when(templates.updateDraft(eq(APP_ID), any(), eq(draft.contentDigest()))).thenReturn(true);
        ExchangeTemplateApplicationService service = new ExchangeTemplateApplicationService(
                templates,
                queries,
                () -> 9001L,
                Clock.fixed(NOW, ZoneOffset.UTC),

               new SpreadsheetTemplateDefinitionValidator(files, spreadsheets, new tools.jackson.databind.json.JsonMapper())
        );

        ExchangeTemplateApplicationService.TemplateWorkbookValidationView sealed =
                service.validateWorkbookAndSeal(context(), DRAFT_VERSION_ID);

        assertThat(sealed.validationStatus()).isEqualTo("VALID");
        assertThat(files.findByTemplateVersionRole(TENANT_ID, 1L, DRAFT_VERSION_ID, EXCHANGE_TEMPLATE_SOURCE))
                .get()
                .extracting(ArchivedExchangeFile::fileCode)
                .isEqualTo(sealed.templateFileCode());
        assertThat(spreadsheets.validationRequests).singleElement().satisfies(request -> {
            assertThat(request.sheetName()).isEqualTo("Records");
            assertThat(request.expectedHeaders()).containsExactly("Name", "Email");
            assertThat(request.requireTemplateMetadata()).isFalse();
        });
        assertThat(spreadsheets.stampRequests).singleElement().satisfies(request -> {
            assertThat(request.templateCode()).isEqualTo("record-import");
            assertThat(request.templateVersionId()).isEqualTo(DRAFT_VERSION_ID);
            ExchangeTemplateVersion withoutFileReference = ExchangeTemplateVersion.draft(
                    draft.versionId(), draft.templateId(), draft.versionNo(), draft.source(),
                    draft.processingMode(), null, draft.queryVersionId(), draft.importHandlerCode(),
                    draft.importCommitMode(), draft.importExecutionMode(), draft.definitionJson(),
                    draft.maxRows(), draft.timeoutSeconds(), 7001L, draft.createdAt());
            assertThat(request.contentDigest()).isEqualTo(withoutFileReference.contentDigest());
        });
        ArgumentCaptor<ExchangeTemplateVersion> versionCaptor =
                ArgumentCaptor.forClass(ExchangeTemplateVersion.class);
        verify(templates).updateDraft(eq(APP_ID), versionCaptor.capture(), eq(draft.contentDigest()));
        assertThat(versionCaptor.getValue().templateFileCode()).isEqualTo(sealed.templateFileCode());
        assertThat(versionCaptor.getValue().contentDigest()).isNotEqualTo(draft.contentDigest());
    }

    @Test
    void preparationReadsVerifiedBoundedBytesWithTheOriginalCallerAndStampsTheAllocatedTargetIdentity() throws Exception {
        var files = new RecordingExchangeFilePort(tempDir);
        byte[] bytes;
        try (var workbook = new XSSFWorkbook(); var output = new java.io.ByteArrayOutputStream()) {
            var headers = workbook.createSheet("Records").createRow(1);
            headers.createCell(0).setCellValue("Name"); headers.createCell(1).setCellValue("Email");
            workbook.write(output); bytes = output.toByteArray();
        }
        var spreadsheets = new FesodSpreadsheetAdapter(new TemporaryExchangeFileManager(tempDir));
        var template = ExchangeTemplate.create(TEMPLATE_ID, APP_ID, "records", ExchangeDirection.IMPORT, MetadataScope.TENANT, TENANT_ID, NOW);
        var handler = mock(io.saasforge.dataexchange.application.port.ImportHandler.class);
        when(handler.handlerCode()).thenReturn("registered-handler");
        when(handler.contractVersion()).thenReturn("fixture-v1");
        when(handler.supportedCommitModes()).thenReturn(Set.of(ImportCommitMode.ATOMIC));
        var validator = new SpreadsheetTemplateDefinitionValidator(files, spreadsheets, new tools.jackson.databind.json.JsonMapper(),
                new io.saasforge.dataexchange.application.importing.ImportHandlerRegistry(List.of(handler)));
        var original = new SecurityContext(context().tenantContext(), new io.saasforge.security.AppContext(APP_ID, "app", "App", 1L),
                context().actor(), context().roleCodes(), context().permissionCodes(), context().dataScopes(), "workbook-preparation");
        var closed = new java.util.concurrent.atomic.AtomicBoolean();
        var source = new io.saasforge.dataexchange.application.port.ExchangeInstallationWorkbookSource() {
            public Descriptor descriptor() {
                return new Descriptor(APP_ID, TENANT_ID, "workbook", "file_uploaded", "received.xlsx", SpreadsheetFormat.XLSX.contentType(),
                        bytes.length, io.saasforge.common.crypto.Sha256Digests.bytes(bytes));
            }
            public java.io.InputStream open(SecurityContext caller, int maxBytes) {
                assertThat(caller).isSameAs(original);
                assertThat(maxBytes).isLessThanOrEqualTo(16 * 1024 * 1024);
                return new java.io.FilterInputStream(new java.io.ByteArrayInputStream(bytes)) {
                    public void close() throws IOException { closed.set(true); super.close(); }
                };
            }
        };
        var draft = strictDraft("file_uploaded");
        var prepared = validator.prepareInstallationWorkbook(original, TENANT_ID, template, draft, source);
        assertThat(closed).isTrue();
        assertThat(prepared.fileCode()).isNotEqualTo(source.descriptor().fileCode());
        var sealed = draft.replaceTemplateFile(prepared.fileCode(), original.actor().actorId(), NOW).seal();
        validator.validateSealedWorkbook(APP_ID, TENANT_ID, template, sealed, prepared);
        var wrongBytes = new io.saasforge.dataexchange.application.port.ExchangeInstallationWorkbookSource() {
            public Descriptor descriptor() { return source.descriptor(); }
            public java.io.InputStream open(SecurityContext caller, int maxBytes) { return new java.io.ByteArrayInputStream(new byte[]{1, 2, 3}); }
        };
        assertThatThrownBy(() -> validator.prepareInstallationWorkbook(original, TENANT_ID, template, draft, wrongBytes))
                .hasMessageContaining("workbook bytes changed");
        org.springframework.transaction.support.TransactionSynchronizationManager.setActualTransactionActive(true);
        try {
            assertThatThrownBy(() -> validator.prepareInstallationWorkbook(original, TENANT_ID, template, draft, source))
                    .hasMessageContaining("transaction");
        } finally { org.springframework.transaction.support.TransactionSynchronizationManager.setActualTransactionActive(false); }
    }

    @Test
    void installationWorkbookValidatesRealTargetStampAndFrozenBytesBeforeReview() throws Exception {
        var files = new RecordingExchangeFilePort(tempDir);
        try (var workbook = new XSSFWorkbook(); var output = Files.newOutputStream(files.sourcePath)) {
            var headers = workbook.createSheet("Records").createRow(1);
            headers.createCell(0).setCellValue("Name"); headers.createCell(1).setCellValue("Email"); workbook.write(output);
        }
        var spreadsheets = new FesodSpreadsheetAdapter(new TemporaryExchangeFileManager(tempDir));
        var template = ExchangeTemplate.create(TEMPLATE_ID, APP_ID, "records", ExchangeDirection.IMPORT, MetadataScope.TENANT, TENANT_ID, NOW);
        var handler = org.mockito.Mockito.mock(io.saasforge.dataexchange.application.port.ImportHandler.class);
        when(handler.handlerCode()).thenReturn("registered-handler");
        when(handler.contractVersion()).thenReturn("fixture-v1");
        when(handler.supportedCommitModes()).thenReturn(Set.of(ImportCommitMode.ATOMIC));
        var validator = new SpreadsheetTemplateDefinitionValidator(files, spreadsheets, new tools.jackson.databind.json.JsonMapper(),
                new io.saasforge.dataexchange.application.importing.ImportHandlerRegistry(List.of(handler)));
        var draft = strictDraft("file_uploaded");
        var prepared = validator.validateWorkbookAndSeal(APP_ID, TENANT_ID, template, draft);
        var sealed = draft.replaceTemplateFile(prepared.archivedFile().fileCode(), 7001L, NOW).seal();
        validator.validateSealedWorkbook(APP_ID, TENANT_ID, template, sealed, prepared.archivedFile());
        var wrongTargetVersion = ExchangeTemplateVersion.draft(DRAFT_VERSION_ID+1, TEMPLATE_ID, 2, sealed.source(),
                sealed.processingMode(), sealed.templateFileCode(), sealed.queryVersionId(), sealed.importHandlerCode(),
                sealed.importCommitMode(), sealed.importExecutionMode(), sealed.definitionJson(), sealed.maxRows(), sealed.timeoutSeconds(), 7001L, NOW).seal();
        assertThatThrownBy(() -> validator.validateSealedWorkbook(APP_ID, TENANT_ID, template, wrongTargetVersion, prepared.archivedFile()))
                .isInstanceOf(ExchangeConfigurationException.class);
        try (var workbook = new XSSFWorkbook(Files.newInputStream(files.archivedPath));
             var output = Files.newOutputStream(files.archivedPath)) {
            workbook.getSheet("Records").createRow(2).createCell(0).setCellValue("changed"); workbook.write(output);
        }
        assertThatThrownBy(() -> validator.validateSealedWorkbook(APP_ID, TENANT_ID, template, sealed, prepared.archivedFile()))
                .hasMessageContaining("workbook bytes changed");
    }

    @Test
    void realSealedWorkbookRemainsValidAfterPersistedFileReferenceChanges() throws Exception {
        RecordingExchangeFilePort files = new RecordingExchangeFilePort(tempDir);
        try (XSSFWorkbook workbook = new XSSFWorkbook(); var output = Files.newOutputStream(files.sourcePath)) {
            var headers = workbook.createSheet("Records").createRow(1);
            headers.createCell(0).setCellValue("Name");
            headers.createCell(1).setCellValue("Email");
            workbook.write(output);
        }
        FesodSpreadsheetAdapter spreadsheets = new FesodSpreadsheetAdapter(new TemporaryExchangeFileManager(tempDir));
        ExchangeTemplate template = ExchangeTemplate.create(TEMPLATE_ID, APP_ID, "records", ExchangeDirection.IMPORT, MetadataScope.TENANT, TENANT_ID, NOW);
        ExchangeTemplateVersion draft = strictDraft("file_uploaded");
        SpreadsheetTemplateDefinitionValidator validator = new SpreadsheetTemplateDefinitionValidator(files, spreadsheets, new tools.jackson.databind.json.JsonMapper());

        var sealed = validator.validateWorkbookAndSeal(APP_ID, TENANT_ID, template, draft);
        var persisted = draft.replaceTemplateFile(sealed.archivedFile().fileCode(), 7001L, NOW);

        assertThat(persisted.contentDigest()).isNotEqualTo(draft.contentDigest());
        assertThat(spreadsheets.validate(new SpreadsheetValidationRequest(files.archivedPath, SpreadsheetFormat.XLSX,
                "Records", List.of("Name", "Email"), 2, 1000, 10, true, "records", DRAFT_VERSION_ID,
                persisted.workbookDigest())).valid()).isTrue();
        assertThat(files.openedAppId).isEqualTo(APP_ID);
        assertThat(files.openedTenantId).isEqualTo(TENANT_ID);
        assertThat(files.openedBizId).isEqualTo(DRAFT_VERSION_ID.toString());
    }

    @Test
    void staleWorkbookAttachmentIsRejectedBeforeOpeningOrArchivingAFile() {
        ExchangeTemplateRepository templates = mock(ExchangeTemplateRepository.class);
        ExchangeFilePort files = mock(ExchangeFilePort.class);
        SpreadsheetPort spreadsheets = mock(SpreadsheetPort.class);
        ExchangeTemplateVersion draft = strictDraft(null);
        when(templates.findVersionForManagement(APP_ID, TENANT_ID, DRAFT_VERSION_ID)).thenReturn(Optional.of(draft));
        ExchangeTemplateApplicationService service = new ExchangeTemplateApplicationService(templates,
                mock(ExchangeQueryRepository.class), () -> 9001L, Clock.fixed(NOW, ZoneOffset.UTC),
               new SpreadsheetTemplateDefinitionValidator(files, spreadsheets, new tools.jackson.databind.json.JsonMapper()));

        assertThatThrownBy(() -> service.uploadWorkbookAndSeal(context(), DRAFT_VERSION_ID, "stale", "file_uploaded"))
                .isInstanceOf(ExchangeConfigurationException.class);
        verifyNoInteractions(files, spreadsheets);
    }

    @Test
    void versionManagementAndWorkbookAttachmentNeverFallBackToAnotherApp() {
        ExchangeTemplateRepository templates = mock(ExchangeTemplateRepository.class);
        ExchangeFilePort files = mock(ExchangeFilePort.class);
        SpreadsheetPort spreadsheets = mock(SpreadsheetPort.class);
        ExchangeTemplateVersion draft = strictDraft(null);
        ExchangeTemplate template = ExchangeTemplate.create(TEMPLATE_ID, APP_ID, "records", ExchangeDirection.IMPORT, MetadataScope.TENANT, TENANT_ID, NOW);
        when(templates.findVersionForManagement(APP_ID, TENANT_ID, DRAFT_VERSION_ID)).thenReturn(Optional.of(draft));
        when(templates.findForManagement(APP_ID, TENANT_ID, TEMPLATE_ID)).thenReturn(Optional.of(template));
        when(templates.pageExactVersions(APP_ID, TENANT_ID, TEMPLATE_ID, 20, 20)).thenReturn(List.of(draft));
        when(templates.countExactVersions(APP_ID, TENANT_ID, TEMPLATE_ID)).thenReturn(21L);
        ExchangeTemplateApplicationService service = new ExchangeTemplateApplicationService(templates,
                mock(ExchangeQueryRepository.class), () -> 9001L, Clock.fixed(NOW, ZoneOffset.UTC),
               new SpreadsheetTemplateDefinitionValidator(files, spreadsheets, new tools.jackson.databind.json.JsonMapper()));

        assertThat(service.getVersion(context(), DRAFT_VERSION_ID)).isEqualTo(draft);
        assertThat(service.versions(context(), TEMPLATE_ID, 2, 20).items()).containsExactly(draft);
        assertThatThrownBy(() -> service.getVersion(context(3L), DRAFT_VERSION_ID))
                .isInstanceOf(ExchangeConfigurationException.class);
        assertThatThrownBy(() -> service.uploadWorkbookAndSeal(context(3L), DRAFT_VERSION_ID,
                draft.contentDigest(), "file_from_other_app")).isInstanceOf(ExchangeConfigurationException.class);
        verifyNoInteractions(files, spreadsheets);
    }

    private static ExchangeTemplateVersion strictDraft(String fileCode) {
        return ExchangeTemplateVersion.draft(DRAFT_VERSION_ID, TEMPLATE_ID, 1, ExchangeConfigSource.ONLINE,
                ExchangeProcessingMode.STRICT_TEMPLATE, fileCode, null, "registered-handler", ImportCommitMode.ATOMIC,
                ImportExecutionMode.REQUIRE_CONFIRMATION,
                "{\"sheetName\":\"Records\",\"headers\":[\"Name\",\"Email\"],\"headerRowNumber\":2,\"maxColumns\":10}",
                1000, 300, 7001L, NOW);
    }

    private static SecurityContext context() { return context(APP_ID); }

    private static SecurityContext context(Long appId) {
        return new SecurityContext(
                new TenantContext(TENANT_ID, "tenant-101", "INTERNAL", "Tenant 101", 1L),
                new io.saasforge.security.AppContext(appId, "app-" + appId, "App " + appId, 1L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 7001L, "operator", "INTERNAL"),
                Set.of("OPERATIONS"),
                Set.of(ExchangePermissionCodes.TEMPLATE_UPDATE, ExchangePermissionCodes.TEMPLATE_READ),
                List.of(new SecurityDataScope("data-exchange", DataScopeType.ALL, null)),
                "trace-test"
        );
    }

    private static final class RecordingExchangeFilePort implements ExchangeFilePort {
        @Override
        public io.saasforge.dataexchange.application.file.OwnedExchangeFile findOwnedTemplateSource(
                io.saasforge.security.SecurityContext original, Long versionId, String fileCode, ExchangeFileRole role) {
            throw new AssertionError("owned source discovery is exercised by dedicated native PostgreSQL tests");
        }

        private final Path sourcePath;
        private ArchivedExchangeFile archived;
        private Path archivedPath;
        private Long openedAppId;
        private Long openedTenantId;
        private String openedBizId;

        private RecordingExchangeFilePort(Path tempDir) throws IOException {
            this.sourcePath = tempDir.resolve("template.xlsx");
            Files.writeString(sourcePath, "xlsx");
        }

        @Override
        public InternalFileHandle openInternal(
                Long tenantId,
                Long sourceAppId,
                String fileCode,
                String bizType,
                String bizId,
                ExchangeFileRole role
        ) {
            openedAppId = sourceAppId;
            openedTenantId = tenantId;
            openedBizId = bizId;
            assertThat(bizType).isEqualTo("exchange_template_version");
            assertThat(role).isEqualTo(EXCHANGE_TEMPLATE_SOURCE);
            return new InternalFileHandle(
                    (archived != null && archived.fileCode().equals(fileCode) ? archivedPath : sourcePath).toUri(),
                    "template.xlsx",
                    SpreadsheetFormat.XLSX.contentType(),
                    Instant.parse("2026-07-15T08:05:00Z")
            );
        }

        @Override
        public ArchivedExchangeFile archive(ArchiveExchangeFileCommand command) {
            archivedPath = sourcePath.getParent().resolve("archived-template.xlsx");
            try { Files.copy(command.path(), archivedPath, java.nio.file.StandardCopyOption.REPLACE_EXISTING); }
            catch (IOException exception) { throw new java.io.UncheckedIOException(exception); }
            archived = new ArchivedExchangeFile(
                    "file_sealed",
                    command.filename(),
                    command.contentType(),
                    command.sizeBytes(),
                    command.checksumSha256(),
                    command.role()
            );
            return archived;
        }

        @Override
        public Optional<ArchivedExchangeFile> findByJobRole(Long tenantId, Long sourceAppId, Long jobId, ExchangeFileRole role) {
            return Optional.empty();
        }

        @Override
        public Optional<ArchivedExchangeFile> findByTemplateVersionRole(
                Long tenantId, Long sourceAppId,
                Long templateVersionId,
                ExchangeFileRole role
        ) {
            return Optional.ofNullable(archived)
                    .filter(value -> role == value.role());
        }

        @Override
        public java.util.Optional<io.saasforge.dataexchange.application.file.ArchivedExchangeFile> lockByTemplateVersionRole(
                Long tenantId, Long appId, Long versionId, io.saasforge.dataexchange.application.file.ExchangeFileRole role) {
            return findByTemplateVersionRole(tenantId, appId, versionId, role);
        }

        @Override
        public void deleteJobFiles(Long tenantId, Long sourceAppId, Long jobId, Set<ExchangeFileRole> roles, String reason) {
        }
    }

    private static final class RecordingSpreadsheetPort implements SpreadsheetPort {

        private final Path tempDir;
        private final List<SpreadsheetValidationRequest> validationRequests = new ArrayList<>();
        private final List<SpreadsheetTemplateStampRequest> stampRequests = new ArrayList<>();

        private RecordingSpreadsheetPort(Path tempDir) {
            this.tempDir = tempDir;
        }

        @Override
        public SpreadsheetValidationResult validate(SpreadsheetValidationRequest request) {
            validationRequests.add(request);
            return SpreadsheetValidationResult.validResult();
        }

        @Override
        public void readBatches(SpreadsheetReadRequest request, SpreadsheetBatchConsumer consumer) {
            throw new UnsupportedOperationException();
        }

        @Override
        public GeneratedSpreadsheet writeDirect(SpreadsheetWriteRequest request, RowBatchSource rows) {
            throw new UnsupportedOperationException();
        }

        @Override
        public GeneratedSpreadsheet fillTemplate(SpreadsheetFillRequest request, RowBatchSource rows) {
            throw new UnsupportedOperationException();
        }

        @Override
        public GeneratedSpreadsheet stampTemplate(SpreadsheetTemplateStampRequest request) {
            stampRequests.add(request);
            Path output = tempDir.resolve("sealed.xlsx");
            try {
                Files.writeString(output, "sealed");
                return new GeneratedSpreadsheet(
                        output,
                        "sealed.xlsx",
                        SpreadsheetFormat.XLSX.contentType(),
                        Files.size(output),
                        "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",
                        0
                );
            } catch (IOException exception) {
                throw new IllegalStateException(exception);
            }
        }

        @Override
        public io.saasforge.dataexchange.application.spreadsheet.GeneratedSpreadsheet writeWorkbook(io.saasforge.dataexchange.application.spreadsheet.SpreadsheetWorkbookWriteRequest request) {
            throw new AssertionError("Unused repository capability: writeWorkbook");
        }
}
}
