package io.saasforge.dataexchange.adapter.file;

import io.saasforge.dataexchange.application.export.ExportFileAttempt;
import io.saasforge.dataexchange.application.file.ArchiveExchangeFileCommand;
import io.saasforge.dataexchange.application.file.ArchivedExchangeFile;
import io.saasforge.dataexchange.application.file.ExchangeFileRole;
import io.saasforge.dataexchange.application.file.InternalFileHandle;
import io.saasforge.dataexchange.application.port.ExchangeFilePort;
import io.saasforge.dataexchange.application.spreadsheet.SpreadsheetFormat;
import io.saasforge.file.application.CreateInternalFileProcessingUrlCommand;
import io.saasforge.file.application.DeleteInternalFilesCommand;
import io.saasforge.file.application.DirectFileUploadCommand;
import io.saasforge.file.application.ExpectedFileBinding;
import io.saasforge.file.application.FileAccessDeniedException;
import io.saasforge.file.application.FileApplicationService;
import io.saasforge.file.application.InternalFileExecutionContext;
import io.saasforge.file.application.FileStorageException;
import io.saasforge.file.application.InternalFileProcessingUrl;
import io.saasforge.file.domain.FileAsset;
import io.saasforge.file.domain.FileBinding;
import io.saasforge.file.port.FileRepository;
import io.saasforge.security.AppContextResolver;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;

import java.io.IOException;
import java.nio.file.Files;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

public final class FileApplicationExchangeFileAdapter implements ExchangeFilePort {

    private static final Set<String> INTERNAL_SPREADSHEET_CONTENT_TYPES = Set.of(
            SpreadsheetFormat.XLSX.contentType(),
            SpreadsheetFormat.CSV.contentType()
    );

    private final FileApplicationService files;
    private final FileRepository repository;
    private final AppContextResolver appContextResolver;

    public FileApplicationExchangeFileAdapter(
            FileApplicationService files,
            FileRepository repository,
            AppContextResolver appContextResolver
    ) {
        this.files = Objects.requireNonNull(files, "files must not be null");
        this.repository = Objects.requireNonNull(repository, "repository must not be null");
        this.appContextResolver = Objects.requireNonNull(appContextResolver, "appContextResolver must not be null");
    }

    @Override
    public io.saasforge.dataexchange.application.file.OwnedExchangeFile findOwnedTemplateSource(
            SecurityContext original, Long templateVersionId, String fileCode, ExchangeFileRole role) {
        if (templateVersionId == null || templateVersionId <= 0 || role != ExchangeFileRole.EXCHANGE_TEMPLATE_SOURCE)
            throw new IllegalArgumentException("Exact template source role required");
        var source = files.resolveOwnedContentAccess(original, fileCode,
                new ExpectedFileBinding(DataExchangeFileReferences.TEMPLATE_VERSION_BIZ_TYPE, templateVersionId.toString(), role.name()),
                INTERNAL_SPREADSHEET_CONTENT_TYPES);
        var file = source.metadata();
        return new io.saasforge.dataexchange.application.file.OwnedExchangeFile(source.command().ownerTenantId(),
                new ArchivedExchangeFile(file.fileCode(), file.filename(), file.contentType(), file.sizeBytes(), file.checksumSha256(), role));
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
        InternalFileProcessingUrl url = files.createInternalProcessingUrl(
                new CreateInternalFileProcessingUrlCommand(
                        tenantId,
                        fileCode,
                        "data-exchange:" + role.name(),
                        INTERNAL_SPREADSHEET_CONTENT_TYPES,
                        new ExpectedFileBinding(bizType, bizId, role.name())
                ),
                new InternalFileExecutionContext(
                        appContextResolver.requireAppContext(sourceAppId),
                        bizType + ":" + bizId + ":" + role.name()
                )
        );
        return new InternalFileHandle(
                url.url(),
                url.filename(),
                url.contentType(),
                url.expiresAt()
        );
    }

    @Override
    public InternalFileHandle openExportTemplate(ExportFileAttempt attempt, String fileCode) {
        String bizType = DataExchangeFileReferences.TEMPLATE_VERSION_BIZ_TYPE;
        String bizId = attempt.payload().templateVersionId().toString();
        String role = ExchangeFileRole.EXCHANGE_TEMPLATE_SOURCE.name();
        var asset = repository.findAssetByCode(attempt.tenantId(), fileCode)
                .orElseThrow(() -> new FileAccessDeniedException("Export template source is unavailable"));
        var binding = repository.findBindingsByFileId(attempt.tenantId(), attempt.appId(), asset.fileId()).stream()
                .filter(candidate -> candidate.matchesRole(bizType, bizId, role)).findFirst()
                .orElseThrow(() -> new FileAccessDeniedException("Export template binding is unavailable"));
        var proof = new DataExchangeExportStorageProof.Template(attempt, fileCode, binding.bindingId());
        var url = files.createInternalProcessingUrl(new CreateInternalFileProcessingUrlCommand(attempt.tenantId(),
                fileCode, DataExchangeExportStorageProof.TEMPLATE_PURPOSE, INTERNAL_SPREADSHEET_CONTENT_TYPES,
                new ExpectedFileBinding(bizType, bizId, role)), new InternalFileExecutionContext(
                        appContextResolver.requireAppContext(attempt.appId()), attempt.executionReference(), proof), binding.bindingId());
        return new InternalFileHandle(url.url(), url.filename(), url.contentType(), url.expiresAt());
    }

    @Override
    public ArchivedExchangeFile archive(ArchiveExchangeFileCommand command) {
        Objects.requireNonNull(command, "command must not be null");
        var attempt = command.exportAttempt();
        if (attempt != null && (!attempt.appId().equals(command.sourceAppId()) || !attempt.tenantId().equals(command.tenantId())
                || !DataExchangeFileReferences.ASYNC_JOB_BIZ_TYPE.equals(command.bizType())
                || !attempt.jobId().toString().equals(command.bizId()) || command.role() != ExchangeFileRole.EXPORT_RESULT)) {
            throw new FileAccessDeniedException("Exact export result binding required");
        }
        var proof = attempt == null ? null : new DataExchangeExportStorageProof.Result(attempt,
                command.contentType(), command.sizeBytes(), command.checksumSha256());
        try (var inputStream = Files.newInputStream(command.path())) {
            FileAsset asset = files.directUploadReplacingActiveRole(new DirectFileUploadCommand(
                    systemContext(command),
                    command.filename(),
                    command.contentType(),
                    command.sizeBytes(),
                    command.checksumSha256(),
                    "DATA_EXCHANGE_" + command.role().name(),
                    command.bizType(),
                    command.bizId(),
                    command.role().name(),
                    command.visibility(),
                    command.sensitivityLevel(),
                    command.bizType() + ":" + command.bizId() + ":" + command.role().name(),
                    inputStream,
                    proof
            ));
            return archived(asset, command.role());
        } catch (IOException exception) {
            throw new FileStorageException("failed to open exchange file for archive", exception);
        }
    }

    @Override
    public Optional<ArchivedExchangeFile> findByJobRole(Long tenantId, Long sourceAppId, Long jobId, ExchangeFileRole role) {
        return findByRole(tenantId, sourceAppId, DataExchangeFileReferences.ASYNC_JOB_BIZ_TYPE, jobId.toString(), role);
    }

    @Override
    public Optional<ArchivedExchangeFile> findByTemplateVersionRole(
            Long tenantId, Long sourceAppId,
            Long templateVersionId,
            ExchangeFileRole role
    ) {
        return findByRole(
                tenantId,
                sourceAppId,
                DataExchangeFileReferences.TEMPLATE_VERSION_BIZ_TYPE,
                templateVersionId.toString(),
                role
        );
    }

    @Override
    public Optional<ArchivedExchangeFile> lockByTemplateVersionRole(Long tenantId, Long sourceAppId, Long versionId, ExchangeFileRole role) {
        var selected = findByTemplateVersionRole(tenantId, sourceAppId, versionId, role);
        return selected.map(value -> {
            var locked = files.lockInternalFile(new io.saasforge.file.application.DescribeInternalFileCommand(tenantId,
                    io.saasforge.file.application.InternalFileReference.fileCode(value.fileCode()),
                    new ExpectedFileBinding(DataExchangeFileReferences.TEMPLATE_VERSION_BIZ_TYPE, versionId.toString(), role.name()),
                    appContextResolver.requireAppContext(sourceAppId)));
            return new ArchivedExchangeFile(locked.fileCode(), locked.filename(), locked.contentType(), locked.sizeBytes(), locked.checksumSha256(), role);
        });
    }

    @Override
    public void deleteJobFiles(
            Long tenantId,
            Long sourceAppId,
            Long jobId,
            Set<ExchangeFileRole> roles,
            String reason
    ) {
        files.deleteInternal(
                new DeleteInternalFilesCommand(
                        tenantId,
                        DataExchangeFileReferences.ASYNC_JOB_BIZ_TYPE,
                        jobId.toString(),
                        roles.stream().map(Enum::name).collect(Collectors.toSet()),
                        reason
                ),
                new InternalFileExecutionContext(
                        appContextResolver.requireAppContext(sourceAppId),
                        "data-exchange-job:" + jobId
                )
        );
    }

    private Optional<ArchivedExchangeFile> findByRole(
            Long tenantId,
            Long sourceAppId,
            String bizType,
            String bizId,
            ExchangeFileRole role
    ) {
        List<FileBinding> bindings = repository.findActiveBindingsByBizRef(tenantId, sourceAppId, bizType, bizId);
        List<FileAsset> assets = repository.findAssetsByBizRef(tenantId, sourceAppId, bizType, bizId);
        return bindings.stream()
                .filter(binding -> binding.bizRole().equals(role.name()))
                .flatMap(binding -> assets.stream()
                        .filter(asset -> asset.fileId().equals(binding.fileId()))
                        .map(asset -> archived(asset, role)))
                .findFirst();
    }

    private static ArchivedExchangeFile archived(FileAsset asset, ExchangeFileRole role) {
        return new ArchivedExchangeFile(
                asset.fileCode(),
                asset.originalFilename(),
                asset.contentType(),
                asset.sizeBytes(),
                asset.checksumSha256(),
                role
        );
    }

    private SecurityContext systemContext(ArchiveExchangeFileCommand command) {
        Long tenantId = command.tenantId();
        return SecurityContext.systemExecution(
                new TenantContext(tenantId, "tenant-" + tenantId, "INTERNAL", "Tenant " + tenantId, 1L),
                appContextResolver.requireAppContext(command.sourceAppId()),
                "data-exchange",
                command.exportAttempt() == null ? "data-exchange:" + command.role().name() + ":" + command.checksumSha256()
                        : command.exportAttempt().executionReference(),
                Set.of(),
                List.of()
        );
    }
}
