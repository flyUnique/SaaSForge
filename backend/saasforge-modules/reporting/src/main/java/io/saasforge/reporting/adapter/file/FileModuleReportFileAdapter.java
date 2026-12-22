package io.saasforge.reporting.adapter.file;

import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.file.application.CreateInternalArtifactCommand;
import io.saasforge.file.application.ExpectedFileBinding;
import io.saasforge.file.application.FileApplicationService;
import io.saasforge.file.application.InternalArtifactApplicationService;
import io.saasforge.file.application.InternalArtifactFilenamePolicy;
import io.saasforge.file.application.InternalFileContent;
import io.saasforge.file.application.InternalFileExecutionContext;
import io.saasforge.file.application.ReadInternalFileContentCommand;
import io.saasforge.file.application.ReadOwnedInternalFileCommand;
import io.saasforge.file.domain.StorageWriteObligation.Execution;
import io.saasforge.file.port.DirectFileStorageAuthority;
import io.saasforge.security.AppContextResolver;
import io.saasforge.reporting.application.business.ReportBusinessSnapshotApplicationService;
import io.saasforge.reporting.application.export.ReportExportAttempt;
import io.saasforge.reporting.application.port.ReportExportRepository;
import io.saasforge.reporting.application.port.ReportFilePort;
import io.saasforge.reporting.domain.export.ReportExport;
import io.saasforge.reporting.domain.export.ReportExportStatus;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityContextHolder;

import java.io.ByteArrayInputStream;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;

public final class FileModuleReportFileAdapter implements ReportFilePort {

    public static final String BIZ_TYPE = "REPORT_SNAPSHOT";
    public static final String BIZ_ROLE = "PAYLOAD";
    public static final String EXPORT_XLSX_BIZ_ROLE = "EXPORT_XLSX";
    public static final String EXPORT_PDF_BIZ_ROLE = "EXPORT_PDF";
    public static final String EXPORT_PNG_BIZ_ROLE = "EXPORT_PNG";

    private static final InternalArtifactFilenamePolicy ARTIFACT_TYPES = new InternalArtifactFilenamePolicy();

    private final FileApplicationService files;
    private final InternalArtifactApplicationService artifacts;
    private final Supplier<ReportExportRepository> exports;
    private final Supplier<ReportBusinessSnapshotApplicationService> business;
    private final AppContextResolver appContextResolver;

    public FileModuleReportFileAdapter(FileApplicationService files, AppContextResolver appContextResolver) {
        this(files, null, () -> null, () -> null, appContextResolver);
    }

    public FileModuleReportFileAdapter(FileApplicationService files, InternalArtifactApplicationService artifacts,
            Supplier<ReportExportRepository> exports, Supplier<ReportBusinessSnapshotApplicationService> business,
            AppContextResolver appContextResolver) {
        this.files = Objects.requireNonNull(files, "files");
        this.artifacts = artifacts;
        this.exports = Objects.requireNonNull(exports);
        this.business = Objects.requireNonNull(business);
        this.appContextResolver = Objects.requireNonNull(appContextResolver, "appContextResolver");
    }

    @Override
    public StoredFile save(WriteRequest request) {
        WriteRequest required = Objects.requireNonNull(request, "request");
        if (required.exportAttempt() != null) return saveExport(required);
        SecurityContext context = SecurityContextHolder.requireContext();
        if (!required.sourceAppId().equals(context.appId()) || !required.tenantId().equals(context.tenantId())
                || !BIZ_ROLE.equals(required.bizRole()) || artifacts == null) {
            throw new IllegalStateException("report snapshot file scope or internal artifact service is unavailable");
        }
        var artifact = artifacts.createDirectForExecution(new CreateInternalArtifactCommand(
                context.tenantId(), new ExpectedFileBinding(BIZ_TYPE, required.snapshotId().toString(), required.bizRole()),
                required.contentType(), required.bytes().length, required.checksumSha256(), new ByteArrayInputStream(required.bytes()),
                "report-snapshot:" + context.appId() + ":" + required.snapshotId() + ":" + required.bizRole() + ":" + required.checksumSha256(),
                context.appContext(), "report-snapshot:" + required.snapshotId()));
        return new StoredFile(artifact.fileCode(), artifact.contentType(), artifact.sizeBytes(), artifact.checksumSha256());
    }

    @Override
    public boolean usesManagedExportStorage() {
        return artifacts != null && artifacts.protectsOwnedDirect(ReportExportInternalArtifactBindingPolicy.BIZ_TYPE, EXPORT_XLSX_BIZ_ROLE);
    }

    @Override
    public Optional<StoredFile> recoverExport(ReportExportAttempt attempt) {
        var context = SecurityContextHolder.requireContext();
        var export = requireRunningExport(context, attempt);
        var execution = Execution.system(context.tenantId(), context.appId(), attempt.executionReference());
        var intent = new DirectFileStorageAuthority.Intent(execution, ReportExportStorageProof.outputBinding(export),
                ReportExportStorageProof.writeKey(export), null, new ReportExportStorageProof.Recovery(attempt),
                ReportExportStorageProof.RECOVERY_PURPOSE);
        return artifacts.recoverOwnedDirectForExecution(intent)
                .map(artifact -> new StoredFile(artifact.fileCode(), artifact.contentType(), artifact.sizeBytes(), artifact.checksumSha256()));
    }

    private StoredFile saveExport(WriteRequest request) {
        var context = SecurityContextHolder.requireContext();
        var attempt = request.exportAttempt();
        var export = requireRunningExport(context, attempt);
        var binding = ReportExportStorageProof.outputBinding(export);
        if (!binding.bizRole().equals(request.bizRole())) throw new IllegalStateException("report export binding mismatch");
        if (export.businessReference() != null) {
            var owner = business.get();
            if (owner == null) throw new IllegalStateException("report business authorization is unavailable");
            owner.authorizeBackgroundExport(context, export.businessReference(), export.snapshotId());
        }
        byte[] bytes = request.bytes();
        String contentType = ARTIFACT_TYPES.canonicalMimeType(request.contentType());
        String checksum = request.checksumSha256().toLowerCase(Locale.ROOT);
        var proof = new ReportExportStorageProof.Output(attempt, contentType, bytes.length, checksum);
        var artifact = artifacts.createDirectForExecution(new CreateInternalArtifactCommand(
                context.tenantId(), binding, contentType, bytes.length, checksum,
                new ByteArrayInputStream(bytes), ReportExportStorageProof.writeKey(export), context.appContext(),
                attempt.executionReference(), proof, ReportExportStorageProof.OUTPUT_PURPOSE));
        return new StoredFile(artifact.fileCode(), artifact.contentType(), artifact.sizeBytes(), artifact.checksumSha256());
    }

    private ReportExport requireRunningExport(SecurityContext context, ReportExportAttempt attempt) {
        var repository = exports.get();
        if (!attempt.sourceAppId().equals(context.appId()) || !attempt.tenantId().equals(context.tenantId())
                || !attempt.sourceAppCode().equals(context.appCode()) || context.actor().actorType() != PrincipalType.SYS_USER
                || !attempt.requesterId().equals(context.actor().actorId()) || artifacts == null || repository == null) {
            throw new IllegalStateException("report export write denied");
        }
        var export = repository.findById(context.appId(), context.tenantId(), attempt.exportId()).orElseThrow();
        if (!attempt.matchesExport(export) || export.status() != ReportExportStatus.RUNNING) {
            throw new IllegalStateException("report export binding mismatch");
        }
        return export;
    }

    @Override
    public void deleteSnapshotPayload(DeleteRequest request) {
        DeleteRequest required = Objects.requireNonNull(request, "request");
        files.deleteInternal(new io.saasforge.file.application.DeleteInternalFilesCommand(
                        required.tenantId(), BIZ_TYPE, required.snapshotId().toString(), Set.of(BIZ_ROLE),
                        "Expired report snapshot payload"),
                new InternalFileExecutionContext(appContextResolver.requireAppContext(required.sourceAppId()),
                        "report-retention-job:" + required.cleanupJobId() + ":snapshot:" + required.snapshotId()));
    }

    @Override
    public byte[] read(ReadRequest request) {
        ReadRequest required = Objects.requireNonNull(request, "request");
        var app = appContextResolver.requireAppContext(required.sourceAppId());
        var binding = new ExpectedFileBinding(BIZ_TYPE, required.snapshotId().toString(), BIZ_ROLE);
        var source = required.exportSource();
        var allowedTypes = Set.of(ReportExportStorageProof.SOURCE_CONTENT_TYPE);
        InternalFileContent content;
        if (source != null && files.usesScopedStorageDispatch()) {
            var attempt = source.attempt();
            var proof = new ReportExportStorageProof.SnapshotPayload(attempt, source.payload());
            content = files.readOwnedInternalFile(new ReadOwnedInternalFileCommand(
                    new InternalFileExecutionContext(app, attempt.executionReference(), proof), required.tenantId(),
                    required.tenantId(), required.fileCode(), binding, allowedTypes, ReportExportStorageProof.SOURCE_PURPOSE),
                    Math.toIntExact(source.payload().byteSize()));
        } else {
            content = files.readInternalContent(
                    new ReadInternalFileContentCommand(required.tenantId(), required.fileCode(), BIZ_TYPE, allowedTypes, binding),
                    new InternalFileExecutionContext(app, BIZ_TYPE + ":" + required.snapshotId()));
        }
        byte[] bytes = content.bytes();
        if (!required.checksumSha256().equals(content.checksumSha256())
                || !required.checksumSha256().equals(Sha256Digests.bytes(bytes))) {
            throw new IllegalStateException("report snapshot file checksum does not match");
        }
        return bytes;
    }
}
