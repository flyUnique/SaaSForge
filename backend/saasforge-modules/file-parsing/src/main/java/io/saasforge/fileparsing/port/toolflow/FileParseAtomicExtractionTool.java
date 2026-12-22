package io.saasforge.fileparsing.port.toolflow;

public interface FileParseAtomicExtractionTool extends FileParseTool {
    enum Kind { NATIVE, OCR, LAYOUT, MULTIMODAL }
    Kind extractionKind();
}
