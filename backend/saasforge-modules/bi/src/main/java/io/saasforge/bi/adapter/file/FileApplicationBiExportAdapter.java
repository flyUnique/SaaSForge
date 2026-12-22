package io.saasforge.bi.adapter.file;

import io.saasforge.bi.application.export.BiCsvExportService;
import io.saasforge.bi.application.export.BiCsvExportService.AcceptedCsv;
import io.saasforge.bi.application.port.BiExportFilePort;
import io.saasforge.file.application.DirectFileUploadCommand;
import io.saasforge.file.application.FileApplicationService;
import io.saasforge.file.domain.FileAsset;
import io.saasforge.file.domain.FileSensitivityLevel;
import io.saasforge.file.domain.FileVisibility;
import io.saasforge.security.SecurityContext;

import java.io.InputStream;
import java.util.Objects;

public final class FileApplicationBiExportAdapter implements BiExportFilePort {

    private final FileApplicationService files;

    public FileApplicationBiExportAdapter(FileApplicationService files) {
        this.files = Objects.requireNonNull(files, "files");
    }

    @Override
    public String createCsv(AcceptedCsv output, InputStream content) {
        var proof = new BiCsvStorageProof(output);
        var viewer = output.viewer();
        var execution = SecurityContext.systemExecution(viewer.tenantContext(), viewer.appContext(), viewer.traceId(),
                proof.reference());
        FileAsset asset = files.directUpload(new DirectFileUploadCommand(
                execution,
                output.dashboardCode() + "-" + output.widgetKey() + ".csv",
                "text/csv",
                output.sizeBytes(),
                output.checksumSha256(),
                BiCsvStorageProof.PURPOSE,
                BiCsvExportService.BIZ_TYPE,
                output.binding().encode(),
                BiCsvExportService.BIZ_ROLE,
                FileVisibility.INTERNAL,
                FileSensitivityLevel.INTERNAL,
                proof.reference(),
                content,
                proof));
        return asset.fileCode();
    }
}
