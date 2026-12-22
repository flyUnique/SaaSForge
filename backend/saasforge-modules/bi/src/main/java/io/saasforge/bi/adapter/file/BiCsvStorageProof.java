package io.saasforge.bi.adapter.file;

import io.saasforge.bi.application.export.BiCsvExportService.AcceptedCsv;
import io.saasforge.file.port.SystemFileStorageProof;

import java.util.Objects;

public record BiCsvStorageProof(AcceptedCsv output) implements SystemFileStorageProof {
    public static final String PURPOSE = "BI_DASHBOARD_EXPORT";
    public static final String REFERENCE_PREFIX = "bi-export:";

    public BiCsvStorageProof {
        Objects.requireNonNull(output);
    }

    public String reference() {
        return REFERENCE_PREFIX + output.binding().encode();
    }
}
