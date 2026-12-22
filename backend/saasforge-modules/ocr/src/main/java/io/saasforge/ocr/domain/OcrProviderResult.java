package io.saasforge.ocr.domain;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;

public record OcrProviderResult(
        String providerRequestId,
        String documentType,
        List<OcrField> fields,
        List<OcrTextBlock> textBlocks,
        List<OcrTable> tables,
        List<String> warnings,
        @JsonInclude(JsonInclude.Include.NON_NULL) OcrLayout layout,
        @JsonInclude(JsonInclude.Include.NON_NULL) OcrNativeEvidence nativeEvidence
) {
    public OcrProviderResult(String providerRequestId, String documentType, List<OcrField> fields,
            List<OcrTextBlock> textBlocks, List<OcrTable> tables, List<String> warnings) {
        this(providerRequestId, documentType, fields, textBlocks, tables, warnings, null);
    }
    public OcrProviderResult(String providerRequestId, String documentType, List<OcrField> fields,
            List<OcrTextBlock> textBlocks, List<OcrTable> tables, List<String> warnings, OcrLayout layout) {
        this(providerRequestId, documentType, fields, textBlocks, tables, warnings, layout, null);
    }

    public OcrProviderResult withNativeEvidence(OcrNativeEvidence evidence) {
        return new OcrProviderResult(providerRequestId, documentType, fields, textBlocks, tables, warnings, layout, evidence);
    }

    public OcrProviderResult {
        fields = fields == null ? List.of() : List.copyOf(fields);
        textBlocks = textBlocks == null ? List.of() : List.copyOf(textBlocks);
        tables = tables == null ? List.of() : List.copyOf(tables);
        warnings = warnings == null ? List.of() : List.copyOf(warnings);
    }
}
