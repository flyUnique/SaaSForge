package io.saasforge.fileparsing.adapter.toolflow.extract;

import io.saasforge.fileparsing.port.toolflow.FileParseTool;
import java.util.List;

public final class FileParseExtractionTools {
    private FileParseExtractionTools() { }
    public static List<FileParseTool> defaults() {return List.of(new DocumentInspectPageTool(),new NativeExtractTool(),new OcrExtractTool(),new LayoutExtractTool(),new MultimodalExtractTool(),new CollectPagesTool());}
}
