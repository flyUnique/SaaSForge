package io.saasforge.fileparsing.application.toolflow.runtime;

import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.toolflow.nativecall.NativeCallOutcome;
import io.saasforge.fileparsing.core.toolflow.remote.FileParseToolCompletion;
import io.saasforge.fileparsing.core.toolflow.remote.VerifiedRemoteExecution;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolResult;
import io.saasforge.fileparsing.port.toolflow.FileParseRemoteToolSourcePort;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Objects;

/** Validates the original native return. No node/candidate publication, upload, quota or source-status mutation occurs here. */
public final class FileParseRemoteToolCompletionService {
    private final FileParseRemoteToolSourcePort sources;
    public FileParseRemoteToolCompletionService(FileParseRemoteToolSourcePort sources){this.sources=Objects.requireNonNull(sources);}
    public NativeCallOutcome accept(VerifiedRemoteExecution execution,FileParseToolCompletion completion) {
        var source=validateSource(execution,completion);
        var reference=source.invocation().nativeReference();
        if(source.outcome() instanceof NativeCallOutcome.Unknown unknown)return unknown;
        require(source.completion()!=null && digest(source.completion()).equals(execution.completionDigest()),"REMOTE_TOOL_SOURCE_MISMATCH");
        if(completion.result().failure()!=null && completion.result().failure().kind()==FileParseToolResult.FailureKind.UNKNOWN)
            return new NativeCallOutcome.Unknown(reference,"REMOTE_TOOL_EFFECT_UNKNOWN");
        return source.outcome();
    }
    /** Before an authenticated callback is recorded, bind its entire original header and reserved slots. This grants no output acceptance. */
    public FileParseRemoteToolSourcePort.Stored validateSource(VerifiedRemoteExecution execution,FileParseToolCompletion completion) {
        Objects.requireNonNull(execution); Objects.requireNonNull(completion);
        var source=sources.find(execution).orElseThrow(() -> new IllegalStateException("REMOTE_TOOL_EXECUTION_UNAVAILABLE"));
        var identity=source.invocation();var reference=identity.nativeReference();
        require(execution.scope().equals(identity.owner().scope()) && execution.producer().nativeKind().equals(reference.kind())
                && execution.nativeId().equals(reference.id()) && identity.equals(completion.identity())
                && execution.completionDigest().equals(digest(completion)),"REMOTE_TOOL_SOURCE_MISMATCH");
        if(source.completion()!=null) require(digest(source.completion()).equals(execution.completionDigest()),"REMOTE_TOOL_SOURCE_MISMATCH");
        validateOutputs(source,completion); return source;
    }
    private static void validateOutputs(FileParseRemoteToolSourcePort.Stored source,FileParseToolCompletion completion) {
        var slots=new HashMap<String,FileParseRemoteToolSourcePort.Reservation>();var files=new HashSet<String>();
        for(var slot:source.reservations())require(slots.putIfAbsent(slot.slotCode(),slot)==null && files.add(slot.fileCode()),"REMOTE_TOOL_OUTPUT_SLOT_MISMATCH");
        var completed=new HashSet<String>();
        for(var output:completion.outputs()) {
            var slot=slots.get(output.slotCode());var file=output.artifact();
            require(slot!=null && completed.add(slot.slotCode()) && slot.fileCode().equals(file.fileCode()) && slot.artifactRole().equals(file.artifactRole())
                    && slot.allowedContentTypes().contains(file.contentType()) && file.sizeBytes()<=slot.maximumBytes(),"REMOTE_TOOL_OUTPUT_SLOT_MISMATCH");
        }
        if(completion.result().failure()==null)for(var slot:slots.values())
            require(!slot.required() || completed.contains(slot.slotCode()),"REMOTE_TOOL_OUTPUT_SLOT_MISMATCH");
    }
    private static String digest(Object value){return CanonicalJson.sha256Hex(JsonContractSupport.strictMapper().valueToTree(value));}
    private static void require(boolean valid,String code){if(!valid)throw new IllegalArgumentException(code);}
}
