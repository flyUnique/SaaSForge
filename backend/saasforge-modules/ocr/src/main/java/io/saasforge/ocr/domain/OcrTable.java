package io.saasforge.ocr.domain;

import java.util.List;

public record OcrTable(List<List<String>> rows) {
    public OcrTable { rows = rows == null ? List.of() : rows.stream().map(List::copyOf).toList(); }
}
