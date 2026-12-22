package io.saasforge.fileparsing.adapter.toolflow.remote;

import io.saasforge.fileparsing.core.toolflow.remote.VerifiedRemoteExecution;
import io.saasforge.fileparsing.port.toolflow.FileParseRemoteTool;
import io.saasforge.fileparsing.port.toolflow.FileParseRemoteToolExecutionProvider;
import io.saasforge.managedfunction.application.ManagedFunctionNativeInvocationService;
import io.saasforge.managedfunction.port.ManagedFunctionNativeInvocationRepository;
import java.util.Map;
import java.util.Objects;

/** Binds the qualified App route to Managed Function's actual durable native executor. */
public final class FileParseManagedFunctionToolExecution implements FileParseRemoteToolExecutionProvider {
    private final FileParseManagedFunctionToolTargets targets;
    private final ManagedFunctionNativeInvocationRepository facts;
    private final ManagedFunctionNativeInvocationService service;
    private final FileParseToolEnvelopeCodec codec;
    public FileParseManagedFunctionToolExecution(FileParseManagedFunctionToolTargets targets,ManagedFunctionNativeInvocationRepository facts,
            ManagedFunctionNativeInvocationService service,FileParseToolEnvelopeCodec codec) {
        this.targets=Objects.requireNonNull(targets);this.facts=Objects.requireNonNull(facts);this.service=Objects.requireNonNull(service);this.codec=Objects.requireNonNull(codec);
    }
    @Override public VerifiedRemoteExecution.Producer producer() { return VerifiedRemoteExecution.Producer.MANAGED_FUNCTION; }
    @Override public Resolved resolve(Long appId,Map<String,Object> parameters,FileParseRemoteTool tool) {
        var selected=targets.resolve(appId,parameters,tool);
        return new Resolved(selected.binding(),selected.resource(),selected.timeout(),invocation->new ManagedFunctionToolExecutor(
            invocation.lease(),invocation.snapshot(),selected.target(),invocation.requester(),facts,service,codec,invocation.current(),identity->{
                var scope=identity.owner().scope();
                var original=facts.find(scope.tenantId(),scope.sourceAppId(),identity.nativeReference().id()).orElseThrow(()->new IllegalStateException("REMOTE_TOOL_NATIVE_SOURCE_MISSING"));
                var saved=ManagedFunctionToolSource.snapshot(original);
                if(!saved.identity(original.call().callIdentity(),identity.nativeReference()).equals(identity))throw new IllegalStateException("REMOTE_TOOL_NATIVE_SOURCE_DRIFT");
                return invocation.payload().apply(identity,saved.reservations());
            },id->selected.callbackBase().orElseThrow().resolve("/api/v1/file-parsing/tool-completions/managed-functions/"+id),invocation.reserve()));
    }
}
