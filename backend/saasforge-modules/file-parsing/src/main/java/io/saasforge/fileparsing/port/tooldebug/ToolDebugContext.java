package io.saasforge.fileparsing.port.tooldebug;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.fileparsing.core.tooldebug.ToolDebugRecords.Artifact;
import io.saasforge.fileparsing.core.tooldebug.ToolDebugRecords.FileInput;
import io.saasforge.fileparsing.core.tooldebug.ToolDebugRecords.Run;
import io.saasforge.fileparsing.core.tooldebug.ToolDebugRecords.NativeCall;
import io.saasforge.security.SecurityContext;
import tools.jackson.databind.JsonNode;
import java.net.URI;
import java.util.Optional;

/** Capability issued by the owning runtime for one actual persisted AsyncJob attempt. */
public interface ToolDebugContext {
    Run run();
    AsyncJob job();
    SecurityContext requester();
    SecurityContext systemExecution();
    String executionReference();
    Optional<FileInput> inputFile();
    byte[] readFile(FileInput input);
    URI processingUrl(FileInput input);
    Artifact store(String role, String contentType, byte[] bytes);
    void requireCurrent();
    Optional<NativeCall> nativeCall(String callIdentity);
    void associateNative(String callIdentity, String nativeKind, Long nativeId, String state, JsonNode fact);
}
