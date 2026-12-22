package io.saasforge.fileparsing.port.toolflow;

import io.saasforge.fileparsing.core.toolflow.proof.AcceptedArtifactRef;
import io.saasforge.fileparsing.core.toolflow.remote.FileParseToolCompletion;
import io.saasforge.fileparsing.core.toolflow.remote.VerifiedRemoteExecution;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolInput;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolResult;
import java.util.Map;

/** Server-registered software and deterministic return projection; native IDs and effects belong to its owner adapter. */
public interface FileParseRemoteTool extends FileParseTool {
    VerifiedRemoteExecution.Producer producer();

    /** Replayed independently from original native facts and actually published local File references, without IO. */
    FileParseToolResult project(FileParseToolInput declared, FileParseToolCompletion completion,
            Map<String, AcceptedArtifactRef> published);

    /** Each signed upload is bound to one declared MIME. Software may narrow a role's existing platform MIME policy. */
    default Map<io.saasforge.fileparsing.core.workspace.FileParseArtifactRole,String> outputContentTypes() {
        var values=new java.util.LinkedHashMap<io.saasforge.fileparsing.core.workspace.FileParseArtifactRole,String>();
        for(var role:descriptor().outputRoles()) values.put(role,switch(role) {
            case PREPROCESS_PAGE -> "image/png";
            case ARCHIVE_MEMBER -> "application/octet-stream";
            case NATIVE_TEXT,OCR_RAW,AI_RAW,EXTRACTED_JSON,EVIDENCE -> "application/json";
            case INPUT -> throw new IllegalArgumentException("FLOW_REMOTE_INPUT_IS_NOT_OUTPUT");
        });
        return Map.copyOf(values);
    }

    /** Server-owned coordinate mapping; image outputs require an explicit registered software policy. */
    default io.saasforge.fileparsing.core.preprocess.FileParseAffineGeometry outputGeometry(FileParseToolInput input,
            io.saasforge.fileparsing.core.workspace.FileParseArtifact source, FileParseToolCompletion.Output output) { return null; }

    @Override
    default FileParseToolResult execute(FileParseToolInput input, FileParseToolExecutionContext context) {
        if (!(context instanceof FileParseToolExecutionContext.Native nativeContext))
            throw new IllegalArgumentException("FLOW_REMOTE_TOOL_NATIVE_CONTEXT_REQUIRED");
        nativeContext.requireActive();
        var result = nativeContext.requirePort(FileParseRemoteToolPort.class).invoke(this, input);
        nativeContext.requireActive();
        return result;
    }
}
