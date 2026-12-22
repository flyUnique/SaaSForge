package io.saasforge.app.fileparsing.web;

import io.saasforge.app.web.response.WebResponse;
import io.saasforge.app.web.security.AllowAsyncJobWriteback;
import io.saasforge.asynctask.core.AsyncJobWritebackContextHolder;
import io.saasforge.asynctask.core.AsyncJobWritebackException;
import io.saasforge.asynctask.core.AsyncJobWritebackFailure;
import io.saasforge.asynctask.core.AsyncJobWritebackOperation;
import io.saasforge.common.id.InternalIdStrings;
import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.fileparsing.adapter.toolflow.remote.FileParseToolEnvelopeCodec;
import io.saasforge.fileparsing.application.toolflow.runtime.FileParseRemoteToolCompletionService;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.toolflow.nativecall.NativeCallOutcome;
import io.saasforge.fileparsing.core.toolflow.remote.VerifiedRemoteExecution;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowScope;
import io.saasforge.managedfunction.application.ManagedFunctionNativeInvocationService;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Dedicated native callback only. A normal authenticated user never acquires completion authority. */
@RestController
@RequestMapping("/api/v1/file-parsing/tool-completions")
public class FileParseToolCompletionController {
    private final ObjectProvider<ManagedFunctionNativeInvocationService> functions;
    private final ObjectProvider<FileParseRemoteToolCompletionService> completions;
    private final ObjectProvider<FileParseToolEnvelopeCodec> codecs;
    public FileParseToolCompletionController(ObjectProvider<ManagedFunctionNativeInvocationService> functions,
            ObjectProvider<FileParseRemoteToolCompletionService> completions,ObjectProvider<FileParseToolEnvelopeCodec> codecs) {
        this.functions=functions; this.completions=completions; this.codecs=codecs;
    }
    @PutMapping("/managed-functions/{nativeId}")
    @AllowAsyncJobWriteback(AsyncJobWritebackOperation.NATIVE_RESULT)
    public ResponseEntity<WebResponse<Acknowledgement>> managedFunction(@PathVariable String nativeId,@RequestBody String body) {
        var context=AsyncJobWritebackContextHolder.getContext().orElseThrow(() ->
                new AsyncJobWritebackException(AsyncJobWritebackFailure.FORBIDDEN,"native callback authentication required"));
        var codec=required(codecs); var completion=codec.readToolCompletion(body); var id=InternalIdStrings.requirePositive(nativeId);
        if(!completion.identity().nativeReference().kind().equals("MANAGED_FUNCTION_INVOCATION") || !completion.identity().nativeReference().id().equals(id))
            throw new IllegalArgumentException("REMOTE_TOOL_SOURCE_MISMATCH");
        var execution=new VerifiedRemoteExecution(VerifiedRemoteExecution.Producer.MANAGED_FUNCTION,
                new FileParseFlowScope(context.tenantId(),context.sourceAppId()),id,
                CanonicalJson.sha256Hex(JsonContractSupport.strictMapper().valueToTree(completion)));
        var service=required(completions);
        try { service.validateSource(execution,completion); }
        catch(IllegalStateException missing) {
            if(!"REMOTE_TOOL_EXECUTION_UNAVAILABLE".equals(missing.getMessage())) throw missing;
            throw new AsyncJobWritebackException(AsyncJobWritebackFailure.FORBIDDEN,"native callback source unavailable");
        }
        // The protected original source may be recorded after cancellation. Graph/File acceptance still needs fresh local authority.
        required(functions).complete(context,id,JsonContractSupport.strictMapper().readTree(body));
        var outcome=service.accept(execution,completion);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(WebResponse.success(new Acknowledgement(id.toString(),
                execution.completionDigest(),outcome instanceof NativeCallOutcome.Unknown?"UNKNOWN":"RECORDED")));
    }
    public record Acknowledgement(String nativeId,String completionDigest,String state) { }
    private static <T> T required(ObjectProvider<T> provider) {
        var value=provider.getIfAvailable(); if(value==null) throw new AsyncJobWritebackException(AsyncJobWritebackFailure.HANDLER_NOT_FOUND,"native callback service unavailable");
        return value;
    }
}
