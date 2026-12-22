package io.saasforge.sandbox.adapter.persistence.mybatis.runtime;

import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.sandbox.application.SandboxProviderRequestCodec;
import io.saasforge.sandbox.application.execution.SandboxExecutionResult;
import io.saasforge.sandbox.application.execution.SandboxProcessSpec;
import io.saasforge.sandbox.core.runtime.SandboxOperationType;
import io.saasforge.sandbox.application.execution.SandboxNativeExecutionResult;
import io.saasforge.sandbox.application.file.SandboxFileReadResult;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxFileStatRequest;
import io.saasforge.sandbox.port.SandboxNativeExecutionRepository;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxFileReadRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProcessStartRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProcessWaitRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProviderRequest;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** Only original protected Sandbox records prove a composite return. No provider, File or caller-state I/O occurs here. */
final class SandboxNativeExecutionResultProof {
    private final JdbcTemplate jdbc;
    private final ObjectMapper json=JsonContractSupport.strictMapper();
    private final SandboxProviderRequestCodec requests=new SandboxProviderRequestCodec(json);
    SandboxNativeExecutionResultProof(JdbcTemplate jdbc) {this.jdbc=Objects.requireNonNull(jdbc);}
    void verify(SandboxNativeExecutionRepository.Fact original,SandboxNativeExecutionResult result) {
        try {closed(original,result);}
        catch(RuntimeException rejected) {throw new IllegalStateException("SANDBOX_NATIVE_RESULT_SOURCE_INVALID");}
    }
    private void closed(SandboxNativeExecutionRepository.Fact original,SandboxNativeExecutionResult captured) {
        var result=Objects.requireNonNull(captured).execution();
        var call=original.call();var scope=call.scope();var target=call.target();
        require(result!=null && !result.sideEffectMayHaveOccurred() && result.error()==null && result.processId()!=null && result.operationId()!=null
                && result.exitCode()!=null && (result.status()==SandboxExecutionResult.Status.SUCCEEDED || result.status()==SandboxExecutionResult.Status.FAILED));
        require((result.exitCode()==0)==(result.status()==SandboxExecutionResult.Status.SUCCEEDED));
        var instances=jdbc.queryForList("select * from sandbox_instance where tenant_id=? and source_app_id=? and id=?",scope.tenantId(),scope.sourceAppId(),result.sandboxId());
        require(instances.size()==1);var instance=instances.getFirst();
        require(target.ownerType().equals(instance.get("owner_type")) && target.ownerRef().equals(instance.get("owner_ref"))
                && target.templateCode().equals(instance.get("template_code")) && target.templateVersion()==number(instance,"template_version")
                && target.profileCode().equals(instance.get("profile_code")) && target.profileVersion()==number(instance,"profile_version")
                && target.templateDigest().equals(instance.get("template_digest")) && target.profileDigest().equals(instance.get("profile_digest"))
                && target.providerRouteDigest().equals(instance.get("provider_route_digest")) && instance.get("provider_binding_digest")!=null
                && instance.get("provider_instance_reference")!=null);
        String reference=(String)instance.get("provider_instance_reference");
        var processes=jdbc.queryForList("select * from sandbox_process where tenant_id=? and source_app_id=? and sandbox_id=? and id=?",
                scope.tenantId(),scope.sourceAppId(),result.sandboxId(),result.processId());
        require(processes.size()==1);var process=processes.getFirst();
        require("EXITED".equals(process.get("status")) && Objects.equals(result.exitCode(),process.get("exit_code"))
                && Objects.equals(instance.get("provider_binding_digest"),process.get("provider_binding_digest")));
        String executionRef=io.saasforge.sandbox.application.execution.SandboxNativeExecutionReferences.execution(original.id());
        var rows=jdbc.queryForList("""
                select * from sandbox_operation where tenant_id=? and source_app_id=? and request_execution_reference=? order by id limit 50001
                """,scope.tenantId(),scope.sourceAppId(),executionRef);
        require(!rows.isEmpty() && rows.size()<=50000);var operations=new HashMap<Long,Operation>();
        for(var row:rows) {
            require(number(row,"sandbox_id")==result.sandboxId() && SetHolder.TERMINAL.contains(row.get("status"))
                    && ("COMPLETE".equals(row.get("provider_effect_phase")) || "CANCELLED".equals(row.get("status")) && "NOT_STARTED".equals(row.get("provider_effect_phase")))
                    && "SYSTEM".equals(row.get("requested_by_type")) && row.get("requested_by_id")==null);
            var type=SandboxOperationType.valueOf(row.get("operation_type").toString());String raw=row.get("request_json").toString();
            var request=requests.decode(type,raw);
            require(tag(requests.encode(type,request).getBytes(StandardCharsets.UTF_8)).equals(row.get("request_digest")));
            Long id=number(row,"id");var resultRows=jdbc.queryForList("select * from sandbox_operation_result where tenant_id=? and source_app_id=? and operation_id=?",
                    scope.tenantId(),scope.sourceAppId(),id);
            JsonNode payload=null;
            if(!resultRows.isEmpty()) {
                require(resultRows.size()==1);var resultRow=resultRows.getFirst();payload=json.readTree(resultRow.get("payload_json").toString());
                require(number(resultRow,"sandbox_id")==result.sandboxId() && type.name().equals(resultRow.get("operation_type")));
                if(type==SandboxOperationType.PROCESS_START || type==SandboxOperationType.PROCESS_WAIT || type==SandboxOperationType.FILE_READ || type==SandboxOperationType.FILE_STAT)
                    verifyOwnedResultDigest(row,resultRow,payload,type,scope);
            }
            operations.put(id,new Operation(id,type,request,payload,(String)row.get("status")));
        }
        var start=operations.get(number(process,"operation_id"));var wait=operations.get(result.operationId());
        require(start!=null && start.request() instanceof SandboxProcessStartRequest && "SUCCEEDED".equals(start.status())
                && wait!=null && wait.request() instanceof SandboxProcessWaitRequest && "SUCCEEDED".equals(wait.status()) && wait.payload()!=null);
        var starting=(SandboxProcessStartRequest)start.request();var waiting=(SandboxProcessWaitRequest)wait.request();
        require(starting.logicalProcessId().equals(result.processId()) && waiting.logicalProcessId().equals(result.processId())
                && starting.instance().value().equals(reference) && waiting.instance().value().equals(reference)
                && waiting.process().value().equals(process.get("provider_process_id")) && !starting.pty());
        var spec=new SandboxProcessSpec(starting.executable(),starting.args(),starting.cwd(),starting.environmentLiterals(),starting.limits());
        require(Sha256Digests.bytes(canonical(spec).getBytes(StandardCharsets.UTF_8)).equals(target.processDigest()));
        require(wait.payload().path("logicalProcessId").asString().equals(result.processId().toString()) && "EXITED".equals(wait.payload().path("status").asString())
                && wait.payload().path("exitCode").isIntegralNumber() && wait.payload().path("exitCode").intValue()==result.exitCode());
        require(canonical(result.safeOutput()).equals(canonical(wait.payload())) && result.artifacts().isEmpty());
        var paths=new HashSet<String>();long bytes=0;
        for(var output:captured.outputs()) {
            require(paths.add(output.path().value()));bytes=Math.addExact(bytes,output.sizeBytes());require(bytes<=target.maximumResultBytes());
            verifyOutput(original,result,output,operations,reference);
        }
        require(paths.equals(target.outputPaths()));
    }
    private void verifyOutput(SandboxNativeExecutionRepository.Fact original,SandboxExecutionResult result,SandboxFileReadResult output,
            Map<Long,Operation> operations,String reference) {
        require(output.sandboxId().equals(result.sandboxId()));
        var stat=operations.get(output.statOperationId());
        require(stat!=null && stat.request() instanceof SandboxFileStatRequest && "SUCCEEDED".equals(stat.status()) && stat.payload()!=null);
        var request=(SandboxFileStatRequest)stat.request();var meta=stat.payload();
        require(request.instance().value().equals(reference) && request.path().equals(output.path())
                && meta.path("path").asString().equals(output.path().value()) && meta.path("directory").isBoolean() && !meta.path("directory").booleanValue()
                && meta.path("sizeBytes").isIntegralNumber() && meta.path("sizeBytes").longValue()==output.sizeBytes() && meta.path("digest").asString().equals(output.digest()));
        var declared=new HashSet<Long>(output.readOperationIds());require(declared.size()==output.readOperationIds().size());
        var actual=new HashSet<Long>();
        for(var operation:operations.values())if(operation.request() instanceof SandboxFileReadRequest read && read.path().equals(output.path()))actual.add(operation.id());
        require(declared.equals(actual));
        var body=new ByteArrayOutputStream();long offset=0;
        for(int i=0;i<output.readOperationIds().size();i++) {
            var chunk=operations.get(output.readOperationIds().get(i));require(chunk!=null && chunk.request() instanceof SandboxFileReadRequest);
            var read=(SandboxFileReadRequest)chunk.request();var payload=chunk.payload();
            require("SUCCEEDED".equals(chunk.status()) && payload!=null && read.instance().value().equals(reference) && read.path().equals(output.path()) && read.offset()==offset
                    && payload.path("offset").isIntegralNumber() && payload.path("offset").longValue()==offset && payload.path("bytesBase64").isString()
                    && payload.path("eof").isBoolean() && payload.path("eof").booleanValue()==(i==output.readOperationIds().size()-1));
            byte[] bytes=Base64.getDecoder().decode(payload.path("bytesBase64").asString());
            require(bytes.length<=read.maximumBytes() && tag(bytes).equals(payload.path("chunkDigest").asString()));
            offset=Math.addExact(offset,bytes.length);require(offset<=original.call().target().maximumResultBytes());body.writeBytes(bytes);
        }
        byte[] bytes=body.toByteArray();
        require(bytes.length==output.sizeBytes() && tag(bytes).equals(output.digest()) && Arrays.equals(bytes,output.bytes()));
    }
    /** Reuse the owning writer's exact protocol order; JSONB key ordering is not its payload digest contract. */
    private void verifyOwnedResultDigest(Map<String,Object> operation,Map<String,Object> stored,JsonNode payload,SandboxOperationType type,
            io.saasforge.sandbox.core.scope.SandboxRuntimeScope scope) {
        io.saasforge.sandbox.provider.SandboxProviderResultPayload value;
        if(type==SandboxOperationType.FILE_READ) {
            value=new io.saasforge.sandbox.provider.SandboxProviderViews.SandboxFileReadResult(
                    Base64.getDecoder().decode(payload.path("bytesBase64").asString()),payload.path("offset").longValue(),
                    payload.path("eof").booleanValue(),payload.path("chunkDigest").asString());
        } else if(type==SandboxOperationType.FILE_STAT) {
            value=new io.saasforge.sandbox.provider.SandboxProviderViews.SandboxFileStat(
                    new io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxWorkspacePath(payload.path("path").asString()),
                    payload.path("directory").booleanValue(),payload.path("sizeBytes").longValue(),payload.path("digest").asString());
        } else {
            value=new io.saasforge.sandbox.provider.SandboxProviderViews.SandboxProviderProcessView(
                    io.saasforge.common.id.InternalIdStrings.requirePositive(payload.path("logicalProcessId").asString()),
                    payload.path("providerProcessId").asString(),payload.path("status").asString(),
                    payload.hasNonNull("exitCode")?payload.path("exitCode").intValue():null);
        }
        var actual=io.saasforge.sandbox.core.runtime.SandboxOperation.reconstitute(number(operation,"id"),scope,number(operation,"sandbox_id"),type,
                operation.get("request_digest").toString(),operation.get("idempotency_key").toString(),
                io.saasforge.sandbox.core.runtime.SandboxOperationStatus.valueOf(operation.get("status").toString()),null,
                number(operation,"fencing_token"),((java.sql.Timestamp)operation.get("created_at")).toInstant(),((java.sql.Timestamp)operation.get("updated_at")).toInstant());
        var encoded=new io.saasforge.sandbox.application.SandboxOperationResultCodec(json).record(actual,value,((java.sql.Timestamp)stored.get("created_at")).toInstant());
        require(encoded.payloadKind().equals(stored.get("payload_kind")) && encoded.payloadDigest().equals(stored.get("payload_digest"))
                && Objects.equals(encoded.processId(),stored.get("process_id")) && canonical(json.readTree(encoded.payloadJson())).equals(canonical(payload)));
    }
    private record Operation(Long id,SandboxOperationType type,SandboxProviderRequest request,JsonNode payload,String status) { }
    private static final class SetHolder {static final java.util.Set<String> TERMINAL=java.util.Set.of("SUCCEEDED","FAILED","CANCELLED");}
    private String canonical(Object value) {return JsonContractSupport.canonicalJson(json.valueToTree(value));}
    private static String tag(byte[] bytes) {return "sha256:"+Sha256Digests.bytes(bytes);}
    private static long number(Map<String,Object> row,String key) {return ((Number)Objects.requireNonNull(row.get(key))).longValue();}
    private static void require(boolean value) {if(!value)throw new IllegalStateException("SANDBOX_NATIVE_RESULT_SOURCE_INVALID");}
}
