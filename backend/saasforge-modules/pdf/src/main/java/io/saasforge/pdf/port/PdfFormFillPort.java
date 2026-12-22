package io.saasforge.pdf.port;

import java.util.Map;

public interface PdfFormFillPort {

    byte[] fill(byte[] templatePdf, Map<String, String> fields);
}
