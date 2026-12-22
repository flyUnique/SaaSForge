package io.saasforge.dataexchange.application.port;

import io.saasforge.dataexchange.application.export.ExportFileAttempt;
import io.saasforge.dataexchange.application.file.ArchiveExchangeFileCommand;
import io.saasforge.dataexchange.application.file.ArchivedExchangeFile;
import io.saasforge.dataexchange.application.file.ExchangeFileRole;
import io.saasforge.dataexchange.application.file.InternalFileHandle;

import java.util.Optional;
import java.util.Set;

public interface ExchangeFilePort {
    io.saasforge.dataexchange.application.file.OwnedExchangeFile findOwnedTemplateSource(
            io.saasforge.security.SecurityContext original, Long templateVersionId, String fileCode, ExchangeFileRole role);


    InternalFileHandle openInternal(
            Long tenantId,
            Long sourceAppId,
            String fileCode,
            String bizType,
            String bizId,
            ExchangeFileRole role
    );

    default InternalFileHandle openExportTemplate(ExportFileAttempt attempt, String fileCode) {
        throw new UnsupportedOperationException("Export template access requires the owning file adapter");
    }

    ArchivedExchangeFile archive(ArchiveExchangeFileCommand command);

    Optional<ArchivedExchangeFile> findByJobRole(Long tenantId, Long sourceAppId, Long jobId, ExchangeFileRole role);

    Optional<ArchivedExchangeFile> findByTemplateVersionRole(
            Long tenantId,
            Long sourceAppId,
            Long templateVersionId,
            ExchangeFileRole role
    );

    /** Joins the publication transaction, locking the exact active File module asset and binding without storage I/O. */
    Optional<ArchivedExchangeFile> lockByTemplateVersionRole(Long tenantId, Long sourceAppId, Long templateVersionId, ExchangeFileRole role);

    void deleteJobFiles(Long tenantId, Long sourceAppId, Long jobId, Set<ExchangeFileRole> roles, String reason);
}
