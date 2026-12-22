package io.saasforge.fileparsing.port.toolflow;

import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRunRef;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords;

/** All mutations revalidate the real owner under its lock. */
public interface FileParseFlowDependencyRepository {
    FileParseFlowRuntimeRecords.DependencySnapshot bind(FileParseFlowRuntimeRecords.DependencySnapshot reference);
    java.util.List<FileParseFlowRuntimeRecords.DependencySnapshot> list(FileParseFlowRunRef run,Long attemptId);
}
