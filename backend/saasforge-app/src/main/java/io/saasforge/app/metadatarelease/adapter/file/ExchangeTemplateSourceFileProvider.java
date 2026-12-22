package io.saasforge.app.metadatarelease.adapter.file;

import io.saasforge.app.metadatarelease.adapter.ExchangePortableArtifactExporter;
import io.saasforge.dataexchange.application.port.ExchangeInstallationWorkbookSource;
import io.saasforge.dataexchange.application.template.SpreadsheetTemplateDefinitionValidator.DataExchangeTemplateFileBinding;
import io.saasforge.file.application.ExpectedFileBinding;
import io.saasforge.metadatarelease.core.model.ArtifactRef;
import io.saasforge.metadatarelease.core.model.ReleaseAccess;

import java.util.Objects;

/** Exact native file role, complete source artifact, and original caller authorization precede any byte read. */
public final class ExchangeTemplateSourceFileProvider implements ReleaseFileSourceProvider {
    private final ExchangePortableArtifactExporter exporter;

    public ExchangeTemplateSourceFileProvider(ExchangePortableArtifactExporter exporter) {
        this.exporter = Objects.requireNonNull(exporter);
    }

    @Override
    public String resourceType() { return "EXCHANGE_TEMPLATE"; }

    @Override
    public SourceFile resolveSource(ReleaseAccess original, ArtifactRef source, String logicalKey) {
        if (!"workbook".equals(logicalKey)) throw new IllegalArgumentException("EXCHANGE_RELEASE_SOURCE_FILE_ROLE_INVALID");
        var workbook = exporter.sourceWorkbook(original, source);
        var file = workbook.file();
        return new SourceFile(workbook.fileTenantId(), file.fileCode(), new ExpectedFileBinding(DataExchangeTemplateFileBinding.BIZ_TYPE,
                workbook.versionId().toString(), file.role().name()), ExchangePortableArtifactExporter.workbookAttachment(workbook),
                ExchangeInstallationWorkbookSource.MAX_BYTES);
    }
}
