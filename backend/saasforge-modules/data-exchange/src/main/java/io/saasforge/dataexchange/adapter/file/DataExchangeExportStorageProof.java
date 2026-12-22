package io.saasforge.dataexchange.adapter.file;

import io.saasforge.dataexchange.application.export.ExportFileAttempt;
import io.saasforge.file.port.SystemFileStorageProof;

/** Storage operations selected by the export owner for one physical export attempt. */
public sealed interface DataExchangeExportStorageProof extends SystemFileStorageProof {
    String RESULT_PURPOSE = "DATA_EXCHANGE_EXPORT_RESULT";
    String TEMPLATE_PURPOSE = "data-exchange:EXCHANGE_TEMPLATE_SOURCE";

    ExportFileAttempt attempt();

    record Result(ExportFileAttempt attempt, String contentType, long sizeBytes, String checksumSha256)
            implements DataExchangeExportStorageProof { }

    record Template(ExportFileAttempt attempt, String fileCode, Long bindingId)
            implements DataExchangeExportStorageProof { }
}
