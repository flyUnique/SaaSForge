package io.saasforge.fileparsing.port.toolflow;

import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords;
import tools.jackson.databind.JsonNode;
import java.util.List;

/** Verifies actual published references under the owning lock; cannot fetch files or do external IO. */
@FunctionalInterface
public interface FileParseFlowManifestPort {
    List<FileParseFlowRuntimeRecords.ManifestItem> resolve(FileParseFlowRuntimeRecords.FlowRunSnapshot run,FileParseFlowRuntimeRecords.NodeSnapshot node,JsonNode source);
}
