package io.saasforge.fileparsing.port.toolflow;

import io.saasforge.fileparsing.core.preprocess.FileParsePreprocessIdentity;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;

/** Exact native operation binding; a Flow Tool never receives a multi-step recipe or alternate list. */
public interface FileParseAtomicPreprocessTool extends FileParseTool {
    FileParsePreprocessIdentity operation();
    FileParseArtifactRole outputRole();
}
