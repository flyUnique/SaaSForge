package io.saasforge.fileparsing.adapter.toolflow.preprocess;

import io.saasforge.fileparsing.port.toolflow.FileParseTool;
import java.util.List;

/** Mechanism catalog; runtime availability is verified against the owned native adapters before publication. */
public final class FileParsePreprocessTools {
    private FileParsePreprocessTools() { }
    public static List<FileParseTool> defaults() {return List.of(new PdfInspectTool(),new PdfNativeTextTool(),new PdfRenderTool(),new ImageNormalizeTool(),new RegionCropTool(),new ZipMemberTool());}
}
