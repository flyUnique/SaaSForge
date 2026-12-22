package io.saasforge.bi.application.port;

import io.saasforge.bi.application.export.BiCsvExportService.AcceptedCsv;

import java.io.InputStream;

public interface BiExportFilePort {

    String createCsv(AcceptedCsv output, InputStream content);
}
