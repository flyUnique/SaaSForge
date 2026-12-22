package io.saasforge.sandbox.application.execution;

import io.saasforge.asynctask.core.AsyncJobRequester;
import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.common.persistence.DatabaseTimestampPrecision;
import io.saasforge.sandbox.core.scope.SandboxResourceScopes;
import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxWorkspacePath;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.Set;
import tools.jackson.databind.JsonNode;

/** Original composite execution source. Process/transport bytes are hashed; input URLs and credentials are transient. */
public record SandboxNativeExecutionCall(SandboxRuntimeScope scope,String callIdentity,Long jobId,int jobAttempt,
        AsyncJobRequester requestedBy,String executionReference,String targetCode,String targetVersion,String inputDigest,String targetBindingDigest,
        Target target,JsonNode sourceSnapshot,Instant issuedAt,Instant deadline) {
    public SandboxNativeExecutionCall {
        Objects.requireNonNull(scope); Objects.requireNonNull(requestedBy); Objects.requireNonNull(target);
        if(jobId==null || jobId<1 || jobAttempt<1 || requestedBy.actorType()==io.saasforge.security.PrincipalType.ANONYMOUS) throw invalid();
        text(callIdentity,200); text(executionReference,1000); text(targetCode,128); text(targetVersion,128); hash(inputDigest); hash(targetBindingDigest);
        if(!callIdentity.matches("[A-Za-z0-9:._-]{1,200}")) throw invalid();
        issuedAt=DatabaseTimestampPrecision.microseconds(Objects.requireNonNull(issuedAt));
        deadline=DatabaseTimestampPrecision.microseconds(Objects.requireNonNull(deadline));
        if(!deadline.isAfter(issuedAt) || Duration.between(issuedAt,deadline).compareTo(Duration.ofDays(30))>0) throw invalid();
        sourceSnapshot=JsonContractSupport.canonicalTree(Objects.requireNonNull(sourceSnapshot));
        if(!sourceSnapshot.isObject() || JsonContractSupport.canonicalJson(sourceSnapshot).getBytes(StandardCharsets.UTF_8).length>524288) throw invalid();
    }
    public record Target(String ownerType,String ownerRef,String actorType,String templateCode,int templateVersion,String profileCode,int profileVersion,
            String providerRouteCode,int providerRouteVersion,SandboxResourceScopes resourceScopes,String templateDigest,String profileDigest,String providerRouteDigest,String processDigest,Set<String> outputPaths,
            long maximumInputBytes,long maximumResultBytes) {
        public Target {
            text(ownerType,64); text(ownerRef,128); text(actorType,100); text(templateCode,128); text(profileCode,128); text(providerRouteCode,128);
            Objects.requireNonNull(resourceScopes); hash(processDigest); outputPaths=Set.copyOf(outputPaths);
            for(var digest:new String[]{templateDigest,profileDigest,providerRouteDigest})
                if(digest==null || !digest.matches("sha256:[a-f0-9]{64}")) throw invalid();
            if(templateVersion<1 || profileVersion<1 || providerRouteVersion<1 || outputPaths.size()>16 || maximumInputBytes<1 || maximumInputBytes>67108864
                    || maximumResultBytes<1 || maximumResultBytes>1048576) throw invalid();
            outputPaths.forEach(SandboxWorkspacePath::new);
        }
    }
    @Override public JsonNode sourceSnapshot() {return sourceSnapshot.deepCopy();}
    public String digest() {return Sha256Digests.bytes(JsonContractSupport.canonicalJson(JsonContractSupport.strictMapper().valueToTree(this)).getBytes(StandardCharsets.UTF_8));}
    private static void hash(String value) {if(value==null || !value.matches("[a-f0-9]{64}")) throw invalid();}
    private static void text(String value,int max) {if(value==null || value.isBlank() || value.length()>max || !value.equals(value.trim())) throw invalid();}
    private static IllegalArgumentException invalid() {return new IllegalArgumentException("SANDBOX_NATIVE_CALL_INVALID");}
}
