package io.saasforge.sandbox.adapter.persistence.mybatis.runtime;

import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.sandbox.application.SandboxProviderRequestCodec;
import io.saasforge.sandbox.application.execution.SandboxExecutionResult;
import io.saasforge.sandbox.application.execution.SandboxNativeExecutionResult;
import io.saasforge.sandbox.application.file.SandboxFileReadResult;
import io.saasforge.sandbox.core.runtime.SandboxOperationType;
import io.saasforge.sandbox.port.SandboxNativeExecutionRepository;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxFileReadRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxFileStatRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProcessStartRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProcessWaitRequest;
import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.ObjectMapper;

/** Original protected facts only. Missing/ambiguous/incomplete evidence remains unknown; this never calls the provider. */
final class SandboxNativeExecutionResultRecovery {
    private final JdbcTemplate jdbc;
    private final ObjectMapper json=JsonContractSupport.strictMapper();
    private final SandboxProviderRequestCodec requests=new SandboxProviderRequestCodec(json);
    SandboxNativeExecutionResultRecovery(JdbcTemplate jdbc) {this.jdbc=jdbc;}
    Optional<SandboxNativeExecutionResult> find(SandboxNativeExecutionRepository.Fact original) {
        try {return reconstruct(original);}
        catch(RuntimeException unavailable) {return Optional.empty();}
    }
    private Optional<SandboxNativeExecutionResult> reconstruct(SandboxNativeExecutionRepository.Fact original) {
        var scope=original.call().scope();String key=io.saasforge.sandbox.application.execution.SandboxNativeExecutionReferences.key(original.id());
        var rows=jdbc.queryForList("""
                select * from sandbox_operation where tenant_id=? and source_app_id=? and request_execution_reference=? order by id limit 50001
                """,scope.tenantId(),scope.sourceAppId(),io.saasforge.sandbox.application.execution.SandboxNativeExecutionReferences.execution(original.id()));
        if(rows.isEmpty() || rows.size()>50000)return Optional.empty();
        var starts=rows.stream().filter(row -> "PROCESS_START".equals(row.get("operation_type")) && (key+":process-start").equals(row.get("idempotency_key"))).toList();
        if(starts.size()!=1)return Optional.empty();var start=starts.getFirst();
        var starting=(SandboxProcessStartRequest)requests.decode(SandboxOperationType.PROCESS_START,start.get("request_json").toString());
        Long sandboxId=number(start,"sandbox_id");Long processId=starting.logicalProcessId();
        var waits=new ArrayList<Map<String,Object>>();
        for(var row:rows)if("PROCESS_WAIT".equals(row.get("operation_type")) && (row.get("idempotency_key").equals(key+":process-wait")
                || row.get("idempotency_key").toString().startsWith(key+":process-wait:"))) {
            var request=(SandboxProcessWaitRequest)requests.decode(SandboxOperationType.PROCESS_WAIT,row.get("request_json").toString());
            if(!request.logicalProcessId().equals(processId))continue;
            var payload=payload(original,number(row,"id"));
            if("EXITED".equals(payload.path("status").asString()))waits.add(row);
        }
        if(waits.size()!=1)return Optional.empty();var wait=waits.getFirst();var processPayload=payload(original,number(wait,"id"));
        if(!processPayload.path("exitCode").isIntegralNumber())return Optional.empty();int exit=processPayload.path("exitCode").intValue();
        var outputs=new ArrayList<SandboxFileReadResult>();
        for(String path:original.call().target().outputPaths().stream().sorted().toList()) {
            String statKey=key+":output-read:"+path+":file-stat:"+path;
            var stats=rows.stream().filter(row -> "FILE_STAT".equals(row.get("operation_type")) && statKey.equals(row.get("idempotency_key"))).toList();
            if(stats.size()!=1)return Optional.empty();var stat=stats.getFirst();
            var request=(SandboxFileStatRequest)requests.decode(SandboxOperationType.FILE_STAT,stat.get("request_json").toString());
            if(!request.path().value().equals(path))return Optional.empty();var meta=payload(original,number(stat,"id"));
            if(!meta.path("sizeBytes").isIntegralNumber())return Optional.empty();long size=meta.path("sizeBytes").longValue();
            if(size<0 || size>original.call().target().maximumResultBytes())return Optional.empty();
            String readPrefix=key+":output-read:"+path+":file-read:"+path+":";
            var chunks=new ArrayList<Chunk>();
            for(var row:rows)if("FILE_READ".equals(row.get("operation_type")) && row.get("idempotency_key").toString().startsWith(readPrefix)) {
                var read=(SandboxFileReadRequest)requests.decode(SandboxOperationType.FILE_READ,row.get("request_json").toString());
                if(!read.path().value().equals(path))return Optional.empty();chunks.add(new Chunk(row,read));
            }
            chunks.sort(Comparator.comparingLong(chunk -> chunk.request().offset()));
            var bytes=new ByteArrayOutputStream();var ids=new ArrayList<Long>();
            for(var chunk:chunks) {
                if(chunk.request().offset()!=bytes.size())return Optional.empty();Long id=number(chunk.row(),"id");
                byte[] data=Base64.getDecoder().decode(payload(original,id).path("bytesBase64").asString());
                if((long)bytes.size()+data.length>size)return Optional.empty();bytes.writeBytes(data);ids.add(id);
            }
            if(bytes.size()!=size)return Optional.empty();
            outputs.add(new SandboxFileReadResult(sandboxId,number(stat,"id"),ids,request.path(),bytes.toByteArray(),size,meta.path("digest").asString()));
        }
        Map<String,Object> safe=json.convertValue(processPayload,new tools.jackson.core.type.TypeReference<Map<String,Object>>() {});
        var execution=new SandboxExecutionResult(exit==0?SandboxExecutionResult.Status.SUCCEEDED:SandboxExecutionResult.Status.FAILED,
                sandboxId,processId,number(wait,"id"),exit,safe,List.of(),Map.of(),null,false);
        var result=new SandboxNativeExecutionResult(execution,outputs);
        new SandboxNativeExecutionResultProof(jdbc).verify(original,result);
        return Optional.of(result);
    }
    private tools.jackson.databind.JsonNode payload(SandboxNativeExecutionRepository.Fact original,Long id) {
        var scope=original.call().scope();var rows=jdbc.queryForList("select payload_json from sandbox_operation_result where tenant_id=? and source_app_id=? and operation_id=?",
                scope.tenantId(),scope.sourceAppId(),id);
        if(rows.size()!=1)throw new IllegalStateException("native result source unavailable");return json.readTree(rows.getFirst().get("payload_json").toString());
    }
    private record Chunk(Map<String,Object> row,SandboxFileReadRequest request) { }
    private static Long number(Map<String,Object> row,String key) {return ((Number)row.get(key)).longValue();}
}
