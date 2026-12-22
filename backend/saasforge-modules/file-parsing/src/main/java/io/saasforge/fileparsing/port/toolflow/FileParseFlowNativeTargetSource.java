package io.saasforge.fileparsing.port.toolflow;

import io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowNodeDefinition;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowCompileRequest;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowToolTargetBinding;

/** Registered metadata qualification only. Neither matching nor resolution may dispatch, read File bodies, or allocate quota. */
public interface FileParseFlowNativeTargetSource {
    boolean supports(FileParseTool tool);
    FileParseFlowToolTargetBinding qualify(FileParseFlowCompileRequest request,FileParseFlowNodeDefinition.Tool definition,FileParseTool tool);

    default boolean matchesPinned(FileParseFlowCompileRequest request, FileParseFlowNodeDefinition.Tool definition,
            FileParseTool tool, FileParseFlowToolTargetBinding expected) {
        return qualify(request, definition, tool).equals(expected);
    }
}
