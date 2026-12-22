package io.saasforge.dataexchange.application.template;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.dataexchange.application.common.ExchangeConfigurationException;
import io.saasforge.dataexchange.application.file.ArchiveExchangeFileCommand;
import io.saasforge.dataexchange.application.file.ArchivedExchangeFile;
import io.saasforge.dataexchange.application.file.InternalFileHandle;
import io.saasforge.dataexchange.application.file.RemoteExchangeFileDownloader;
import io.saasforge.dataexchange.application.importing.ImportHandlerRegistry;
import io.saasforge.dataexchange.application.port.ExchangeFilePort;
import io.saasforge.dataexchange.application.port.ExchangeTemplateDefinitionValidator;
import io.saasforge.dataexchange.application.port.ExchangeInstallationWorkbookSource;
import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.security.SecurityContext;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import io.saasforge.dataexchange.application.port.SpreadsheetPort;
import io.saasforge.dataexchange.application.spreadsheet.GeneratedSpreadsheet;
import io.saasforge.dataexchange.application.spreadsheet.SpreadsheetFormat;
import io.saasforge.dataexchange.application.spreadsheet.SpreadsheetTemplateStampRequest;
import io.saasforge.dataexchange.application.spreadsheet.SpreadsheetValidationRequest;
import io.saasforge.dataexchange.application.spreadsheet.SpreadsheetValidationResult;
import io.saasforge.dataexchange.domain.common.ExchangeVersionStatus;
import io.saasforge.dataexchange.domain.template.ExchangeDirection;
import io.saasforge.dataexchange.domain.template.ExchangeProcessingMode;
import io.saasforge.dataexchange.domain.template.ExchangeTemplate;
import io.saasforge.dataexchange.domain.template.ExchangeTemplateVersion;
import io.saasforge.file.domain.FileSensitivityLevel;
import io.saasforge.file.domain.FileVisibility;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Objects;

import static io.saasforge.dataexchange.application.file.ExchangeFileRole.EXCHANGE_TEMPLATE_SOURCE;

public final class SpreadsheetTemplateDefinitionValidator implements ExchangeTemplateDefinitionValidator {

    private final ExchangeFilePort files;
    private final SpreadsheetPort spreadsheets;
    private final ObjectMapper objectMapper;
    private final ImportHandlerRegistry importHandlers;

    public SpreadsheetTemplateDefinitionValidator(
            ExchangeFilePort files,
            SpreadsheetPort spreadsheets,
            ObjectMapper objectMapper
    ) {
        this(files, spreadsheets, objectMapper, new ImportHandlerRegistry(List.of()));
    }

    public SpreadsheetTemplateDefinitionValidator(
            ExchangeFilePort files,
            SpreadsheetPort spreadsheets,
            ObjectMapper objectMapper,
            ImportHandlerRegistry importHandlers
    ) {
        this.files = Objects.requireNonNull(files, "files must not be null");
        this.spreadsheets = Objects.requireNonNull(spreadsheets, "spreadsheets must not be null");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper must not be null");
        this.importHandlers = Objects.requireNonNull(importHandlers, "importHandlers must not be null");
    }

    @Override
    public ArchivedExchangeFile prepareInstallationWorkbook(SecurityContext original, Long fileTenantId, ExchangeTemplate template,
            ExchangeTemplateVersion draft, ExchangeInstallationWorkbookSource source) {
        if (TransactionSynchronizationManager.isActualTransactionActive())
            throw ExchangeConfigurationException.stateConflict("installation workbook preparation cannot run in a transaction");
        if (draft.status() != ExchangeVersionStatus.DRAFT)
            throw ExchangeConfigurationException.stateConflict("installation workbook requires an allocated draft");
        validate(template, draft);
        if (draft.processingMode() == ExchangeProcessingMode.DIRECT_WRITE) {
            if (source != null) throw ExchangeConfigurationException.invalidDefinition("DIRECT_WRITE cannot carry a workbook");
            return null;
        }
        var descriptor = Objects.requireNonNull(source, "installation workbook source").descriptor();
        if (!original.appId().equals(descriptor.appId()) || !fileTenantId.equals(descriptor.tenantId())
                || !descriptor.fileCode().equals(draft.templateFileCode()) || !SpreadsheetFormat.XLSX.contentType().equals(descriptor.contentType()))
            throw ExchangeConfigurationException.invalidDefinition("installation workbook owner or reference changed");
        Path local = null;
        try (var stream = source.open(original, ExchangeInstallationWorkbookSource.MAX_BYTES)) {
            byte[] bytes = stream.readNBytes(Math.toIntExact(descriptor.sizeBytes()) + 1);
            if (bytes.length != descriptor.sizeBytes() || !Sha256Digests.bytes(bytes).equals(descriptor.checksumSha256()))
                throw ExchangeConfigurationException.invalidDefinition("installation workbook bytes changed");
            local = Files.createTempFile("exchange-installation-", ".xlsx");
            Files.write(local, bytes);
            return validateAndArchive(original.appId(), fileTenantId, template, draft, local, descriptor.filename()).archivedFile();
        } catch (IOException failure) {
            throw ExchangeConfigurationException.invalidDefinition("installation workbook cannot be opened");
        } finally { if (local != null) deleteQuietly(local); }
    }

    @Override
    public void validate(ExchangeTemplate template, ExchangeTemplateVersion version) {
        Objects.requireNonNull(template, "template must not be null");
        Objects.requireNonNull(version, "version must not be null");
        if (version.processingMode() == ExchangeProcessingMode.DIRECT_WRITE) {
            new DirectWriteTemplateDefinitionValidator().validate(template, version);
            return;
        }
        if (version.processingMode() == ExchangeProcessingMode.TEMPLATE_FILL) {
            requireTemplateFillDefinition(template, version);
            return;
        }
        requireStrictTemplateDefinition(template, version);
    }

    @Override
    public void validateSealedWorkbook(Long appId, Long fileTenantId, ExchangeTemplate template,
                                       ExchangeTemplateVersion version, ArchivedExchangeFile expectedWorkbook) {
        if (version.status() != ExchangeVersionStatus.SEALED)
            throw ExchangeConfigurationException.stateConflict("installation requires a sealed template candidate");
        validateFrozenWorkbook(appId, fileTenantId, template, version, expectedWorkbook);
    }

    @Override
    public void validatePublishedWorkbook(Long appId, Long fileTenantId, ExchangeTemplate template,
            ExchangeTemplateVersion version, ArchivedExchangeFile expectedWorkbook) {
        if (version.status() != ExchangeVersionStatus.PUBLISHED && version.status() != ExchangeVersionStatus.ARCHIVED)
            throw ExchangeConfigurationException.stateConflict("restoration requires a published template version");
        validateFrozenWorkbook(appId, fileTenantId, template, version, expectedWorkbook);
    }

    private void validateFrozenWorkbook(Long appId, Long fileTenantId, ExchangeTemplate template,
            ExchangeTemplateVersion version, ArchivedExchangeFile expectedWorkbook) {
        if (TransactionSynchronizationManager.isActualTransactionActive())
            throw ExchangeConfigurationException.stateConflict("installation workbook validation cannot run in a transaction");
        validate(template, version);
        if (version.processingMode() == ExchangeProcessingMode.DIRECT_WRITE) {
            if (expectedWorkbook != null) throw ExchangeConfigurationException.invalidDefinition("direct export cannot bind a workbook");
            return;
        }
        if (expectedWorkbook == null || !Objects.equals(expectedWorkbook.fileCode(), version.templateFileCode())
                || expectedWorkbook.sizeBytes() <= 0 || expectedWorkbook.sizeBytes() > ExchangeInstallationWorkbookSource.MAX_BYTES
                || expectedWorkbook.role() != EXCHANGE_TEMPLATE_SOURCE
                || !SpreadsheetFormat.XLSX.contentType().equals(expectedWorkbook.contentType()))
            throw ExchangeConfigurationException.invalidDefinition("installation workbook binding changed");
        var handle = files.openInternal(fileTenantId, appId, version.templateFileCode(), DataExchangeTemplateFileBinding.BIZ_TYPE,
                version.versionId().toString(), EXCHANGE_TEMPLATE_SOURCE);
        if (!handle.contentType().equals(expectedWorkbook.contentType()))
            throw ExchangeConfigurationException.invalidDefinition("installation workbook binding changed");
        Path workbook = download(handle.url());
        try {
            if (Files.size(workbook) != expectedWorkbook.sizeBytes() || !sha256(workbook).equals(expectedWorkbook.checksumSha256()))
                throw ExchangeConfigurationException.invalidDefinition("installation workbook bytes changed");
            var result = spreadsheets.validate(validationRequest(workbook, template, version,
                    version.processingMode() == ExchangeProcessingMode.STRICT_TEMPLATE));
            if (!result.valid()) throw ExchangeConfigurationException.invalidDefinition(result.errors().getFirst().message());
        } catch (IOException failure) {
            throw ExchangeConfigurationException.invalidDefinition("installation workbook cannot be opened");
        } finally { deleteQuietly(workbook); }
    }

    public TemplateWorkbookValidationArchive validateWorkbookAndSeal(
            Long sourceAppId,
            Long tenantId,
            ExchangeTemplate template,
            ExchangeTemplateVersion version
    ) {
        Objects.requireNonNull(sourceAppId, "sourceAppId must not be null");
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        Objects.requireNonNull(template, "template must not be null");
        Objects.requireNonNull(version, "version must not be null");
        if (version.status() != ExchangeVersionStatus.DRAFT) {
            throw ExchangeConfigurationException.stateConflict("only draft template version can be validated");
        }
        if (version.processingMode() == ExchangeProcessingMode.DIRECT_WRITE) {
            validate(template, version);
            return new TemplateWorkbookValidationArchive(null, "VALID");
        }
        if (version.templateFileCode() == null || version.templateFileCode().isBlank()) {
            throw ExchangeConfigurationException.invalidDefinition("template version does not have a workbook file");
        }
        InternalFileHandle handle = files.openInternal(
                tenantId,
                sourceAppId,
                version.templateFileCode(),
                DataExchangeTemplateFileBinding.BIZ_TYPE,
                version.versionId().toString(),
                EXCHANGE_TEMPLATE_SOURCE
        );
        if (!SpreadsheetFormat.XLSX.contentType().equals(handle.contentType())) {
            throw ExchangeConfigurationException.invalidDefinition("template workbook must be an .xlsx file");
        }
        Path localWorkbook = download(handle.url());
        try {
            return validateAndArchive(sourceAppId, tenantId, template, version, localWorkbook, handle.filename());
        } finally {
            deleteQuietly(localWorkbook);
        }
    }

    private TemplateWorkbookValidationArchive validateAndArchive(Long sourceAppId, Long tenantId, ExchangeTemplate template,
            ExchangeTemplateVersion version, Path localWorkbook, String filename) {
        SpreadsheetValidationRequest request = validationRequest(localWorkbook, template, version, false);
        SpreadsheetValidationResult result = spreadsheets.validate(request);
        if (!result.valid()) {
            throw ExchangeConfigurationException.invalidDefinition(
                    result.errors().getFirst().message()
            );
        }
        GeneratedSpreadsheet generated = version.processingMode() == ExchangeProcessingMode.STRICT_TEMPLATE
                ? spreadsheets.stampTemplate(new SpreadsheetTemplateStampRequest(
                        localWorkbook,
                        template.templateCode(),
                        version.versionId(),
                        version.workbookDigest(),
                        template.templateCode() + "-v" + version.versionNo()
                ))
                : generatedOriginal(localWorkbook, filename);
        try (generated) {
            ArchivedExchangeFile archived = files.archive(new ArchiveExchangeFileCommand(
                    sourceAppId,
                    tenantId,
                    DataExchangeTemplateFileBinding.BIZ_TYPE,
                    version.versionId().toString(),
                    EXCHANGE_TEMPLATE_SOURCE,
                    generated.filename(),
                    generated.contentType(),
                    generated.sizeBytes(),
                    generated.checksumSha256(),
                    generated.path(),
                    FileVisibility.INTERNAL,
                    FileSensitivityLevel.INTERNAL
            ));
            return new TemplateWorkbookValidationArchive(archived, "VALID");
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
    }

    private void requireTemplateFillDefinition(ExchangeTemplate template, ExchangeTemplateVersion version) {
        if (template.direction() != ExchangeDirection.EXPORT
                || version.queryVersionId() == null
                || version.templateFileCode() == null
                || version.templateFileCode().isBlank()
                || version.importHandlerCode() != null
                || version.importCommitMode() != null
                || version.importExecutionMode() != null) {
            throw ExchangeConfigurationException.invalidDefinition(
                    "TEMPLATE_FILL requires an export query and a workbook template"
            );
        }
    }

    private void requireStrictTemplateDefinition(ExchangeTemplate template, ExchangeTemplateVersion version) {
        if (template.direction() != ExchangeDirection.IMPORT
                || version.queryVersionId() != null
                || version.templateFileCode() == null
                || version.templateFileCode().isBlank()
                || version.importHandlerCode() == null
                || version.importHandlerCode().isBlank()
                || version.importCommitMode() == null
                || version.importExecutionMode() == null) {
            throw ExchangeConfigurationException.invalidDefinition(
                    "STRICT_TEMPLATE requires an import handler, commit mode, execution mode and sealed workbook"
            );
        }
        TemplateWorkbookDefinition.parse(objectMapper, version.definitionJson());
        importHandlers.requireCompatible(version);
    }

    private SpreadsheetValidationRequest validationRequest(
            Path localWorkbook,
            ExchangeTemplate template,
            ExchangeTemplateVersion version,
            boolean requireTemplateMetadata
    ) {
        TemplateWorkbookDefinition definition = TemplateWorkbookDefinition.parse(objectMapper, version.definitionJson());
        return new SpreadsheetValidationRequest(
                localWorkbook,
                SpreadsheetFormat.XLSX,
                definition.sheetName(),
                definition.headers(),
                definition.headerRowNumber(),
                version.maxRows(),
                definition.maxColumns(),
                requireTemplateMetadata,
                requireTemplateMetadata ? template.templateCode() : null,
                requireTemplateMetadata ? version.versionId() : null,
                requireTemplateMetadata ? version.workbookDigest() : null
        );
    }

    private static Path download(URI uri) {
        try {
            return RemoteExchangeFileDownloader.downloadBounded(uri, "exchange-template-", SpreadsheetFormat.XLSX.extension(),
                    ExchangeInstallationWorkbookSource.MAX_BYTES);
        } catch (IOException exception) {
            throw ExchangeConfigurationException.invalidDefinition("template workbook cannot be opened");
        }
    }

    private static GeneratedSpreadsheet generatedOriginal(Path localWorkbook, String filename) {
        try {
            return new GeneratedSpreadsheet(
                    localWorkbook,
                    filename,
                    SpreadsheetFormat.XLSX.contentType(),
                    Files.size(localWorkbook),
                    sha256(localWorkbook),
                    0
            );
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
    }

    private static String sha256(Path path) {
        try {
            return Sha256Digests.bytes(Files.readAllBytes(path));
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
    }

    private static void deleteQuietly(Path path) {
        try {
            Files.deleteIfExists(path);
        } catch (IOException ignored) {
        }
    }

    public record TemplateWorkbookValidationArchive(
            ArchivedExchangeFile archivedFile,
            String validationStatus
    ) {
    }

    public static final class DataExchangeTemplateFileBinding {

        public static final String BIZ_TYPE = "exchange_template_version";

        private DataExchangeTemplateFileBinding() {
        }
    }
}
