package io.saasforge.fileparsing.adapter.persistence.mybatis.toolflow;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowExecutionWindow;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRunRef;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowScope;
import io.saasforge.fileparsing.core.toolflow.runtime.FlowExecutionAuthority;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;

/** One transaction manager for MyBatis facts and short JDBC owner locks; no external IO is performed here. */
public final class FileParseFlowPersistenceSupport {
    final JdbcTemplate jdbc;
    final TransactionTemplate tx;
    final ObjectMapper json;
    final Supplier<Long> ids;
    final Clock clock;
    final FileParseFlowRunMapper runs;
    final FileParseFlowNodeMapper nodes;
    final FileParseFlowAttemptMapper attempts;
    final FileParseFlowDecisionMapper decisions;
    final FileParseFlowItemMapper items;
    final FileParseFlowDependencyMapper dependencies;
    final FileParseFlowEntityConverter converter;

    public FileParseFlowPersistenceSupport(JdbcTemplate jdbc,TransactionTemplate tx,ObjectMapper json,Supplier<Long> ids,Clock clock,
            FileParseFlowRunMapper runs,FileParseFlowNodeMapper nodes,FileParseFlowAttemptMapper attempts,
            FileParseFlowDecisionMapper decisions,FileParseFlowItemMapper items,FileParseFlowDependencyMapper dependencies) {
        this.jdbc=Objects.requireNonNull(jdbc);this.tx=Objects.requireNonNull(tx);this.json=JsonContractSupport.strictCopy(json);
        this.ids=Objects.requireNonNull(ids);this.clock=Objects.requireNonNull(clock);this.runs=runs;this.nodes=nodes;
        this.attempts=attempts;this.decisions=decisions;this.items=items;this.dependencies=dependencies;
        this.converter=new FileParseFlowEntityConverter(this.json);
    }
    static <T> QueryWrapper<T> scope(FileParseFlowScope scope) { return new QueryWrapper<T>().eq("tenant_id",scope.tenantId()).eq("source_app_id",scope.sourceAppId()); }
    static Timestamp at(Instant time) { return time==null?null:Timestamp.from(time); }
    static Long number(Map<String,Object> row,String field) { Object value=row.get(field);return value==null?null:((Number)value).longValue(); }
    static Instant instant(Map<String,Object> row,String field) { Object value=row.get(field);return value==null?null:((Timestamp)value).toInstant(); }
    static void require(boolean valid,String message) { if(!valid) throw new IllegalStateException(message); }
    static void page(int offset,int limit) { if(offset<0 || limit<1 || limit>100) throw new IllegalArgumentException("flow page must be bounded to 100"); }
    Map<String,Object> row(String table,String key,Long id,FileParseFlowScope scope,boolean lock) {
        // Identifiers are owning-module constants, never configuration or client input.
        var result=jdbc.queryForList("select * from "+table+" where tenant_id=? and source_app_id=? and "+key+"=?"+(lock?" for update":""),scope.tenantId(),scope.sourceAppId(),id);
        if(result.size()!=1) throw new IllegalArgumentException("flow reference not found in owner scope");
        return result.getFirst();
    }
    FileParseFlowRunEntity lock(FileParseFlowRunRef ref) {
        var before=runs.scoped(ref.scope(),ref.runId());
        if(before==null) throw new IllegalArgumentException("flow run not found in owner scope");
        lockOwner(converter.owner(before));
        row("file_parse_flow_run","id",ref.runId(),ref.scope(),true);
        return runs.scoped(ref.scope(),ref.runId());
    }
    record OwnerFacts(long generation,Long jobId,FileParseFlowRuntimeRecords.Requester requester,Long profileVersionId,
            Map<String,Object> ownerRow,Map<String,Object> rootRow) { }
    OwnerFacts lockOwner(FileParseFlowOwner owner) {
        var scope=owner.scope(); Instant now=clock.instant();
        if(owner instanceof FileParseFlowOwner.DebugOwner debug) {
            var run=row("file_parse_debug_run","id",debug.runId(),scope,true);
            require(List.of("RUNNING","WAITING_NODES","WAITING_RESOURCE").contains(run.get("state")) && instant(run,"deadline").isAfter(now),"debug run is inactive");
            var selected=row("file_parse_debug_run_case","id",debug.runCaseId(),scope,true);
            require(Objects.equals(number(selected,"run_id"),debug.runId()) && List.of("RUNNING","WAITING_NODES","WAITING_RESOURCE").contains(selected.get("state")),"debug case is inactive");
            if("RUNNING".equals(selected.get("state"))) require(instant(selected,"lease_until")!=null && instant(selected,"lease_until").isAfter(now),"debug owner lease expired");
            return new OwnerFacts(number(run,"generation"),number(run,"async_job_id"),new FileParseFlowRuntimeRecords.Requester("SYS_USER",number(run,"requested_by"),null),null,selected,run);
        }
        Long requestId=owner instanceof FileParseFlowOwner.StageOwner stage?stage.requestId():((FileParseFlowOwner.UnitOwner)owner).requestId();
        var request=row("file_parse_request","id",requestId,scope,true);
        require("PROCESSING".equals(request.get("status")),"production request is inactive");
        var requester=new FileParseFlowRuntimeRecords.Requester((String)request.get("requested_by_type"),number(request,"requested_by_id"),
                "SYSTEM".equals(request.get("requested_by_type"))?"async-job:"+number(request,"async_job_id"):null);
        if(owner instanceof FileParseFlowOwner.StageOwner stage) {
            require(owner.owningStage().name().equals(request.get("current_stage_code")),"stage is not current");
            Long definition=stage.projectionGroupId()==null?number(request,"profile_version_id"):projectionDefinition(stage,request);
            return new OwnerFacts(number(request,"version_no"),number(request,"async_job_id"),requester,definition,request,request);
        }
        var unit=(FileParseFlowOwner.UnitOwner)owner;
        var selected=row("file_parse_execution_unit","id",unit.unitId(),scope,true);
        require(requestId.equals(number(selected,"request_id")) && List.of("RUNNING","WAITING_NODES").contains(selected.get("state")),"unit is inactive or belongs to another request");
        require(number(request,"version_no").equals(number(selected,"generation")),"unit generation is stale");
        if("RUNNING".equals(selected.get("state"))) require(instant(selected,"lease_until")!=null && instant(selected,"lease_until").isAfter(now),"unit lease expired");
        var root=unit.unitId().equals(unit.originalRootUnitId())?selected:row("file_parse_execution_unit","id",unit.originalRootUnitId(),scope,true);
        require(requestId.equals(number(root,"request_id")) && "ROOT".equals(root.get("attempt_kind")),"original root is invalid");
        if(unit.purpose()==FileParseFlowOwner.Purpose.REPAIR) {
            require("REPAIR".equals(selected.get("attempt_kind")) && Objects.equals(selected.get("parent_unit_code"),root.get("unit_code")) && "SUCCEEDED".equals(root.get("state")),"repair has no successful original root");
            var source=json.readTree(Objects.toString(selected.get("repair_source")));
            require(unit.repairSourceDigest().equals(CanonicalJson.sha256Hex(source))
                    && source.path("parentGeneration").asLong(-1)==number(root,"generation")
                    && source.path("parentAttempt").asInt(-1)==number(root,"attempt")
                    && source.path("parentResultDigest").asString().equals(root.get("result_digest")),"repair source is stale");
        } else require("ROOT".equals(selected.get("attempt_kind")),"initial extraction must own a ROOT");
        Long definition=unit.purpose()==FileParseFlowOwner.Purpose.REPAIR?repairPolicyVersion(scope,request,selected):number(selected,"profile_version_id");
        return new OwnerFacts(number(request,"version_no"),number(request,"async_job_id"),requester,definition,selected,request);
    }
    private Long projectionDefinition(FileParseFlowOwner.StageOwner owner,Map<String,Object> request) {
        var group=row("file_parse_group","group_id",owner.projectionGroupId(),owner.scope(),true);
        require(owner.requestId().equals(number(group,"request_id")) && "CONFIRMED".equals(group.get("state")),"FLOW_PROJECTION_GROUP_UNAVAILABLE");
        Long original=number(request,"profile_version_id");
        var bindings=jdbc.queryForList("select distinct profile_version_id,business_handler_code from file_parse_execution_unit where tenant_id=? and source_app_id=? and request_id=? and group_id=? and attempt_kind='ROOT'",
                owner.scope().tenantId(),owner.scope().sourceAppId(),owner.requestId(),owner.projectionGroupId());
        require(bindings.size()<=1,"FLOW_PROJECTION_GROUP_TARGET_AMBIGUOUS");
        if(bindings.isEmpty())return original;
        Long target=number(bindings.getFirst(),"profile_version_id");
        if(original.equals(target))return original;
        var rows=jdbc.queryForList("select stage_config,business_handler_code from file_parse_profile_version where app_id=? and id=? and status in ('PUBLISHED','RETIRED') and published_at is not null",owner.scope().sourceAppId(),target);
        require(rows.size()==1 && Objects.equals(rows.getFirst().get("business_handler_code"),bindings.getFirst().get("business_handler_code")),"FLOW_PROJECTION_GROUP_TARGET_UNAVAILABLE");
        var stages=json.convertValue(json.readTree(Objects.toString(rows.getFirst().get("stage_config"))),
                new tools.jackson.core.type.TypeReference<List<io.saasforge.fileparsing.core.profile.FileParseProfileDefinition.StageDefinition>>() { });
        var selected=stages.stream().filter(stage->!stage.skipped() && stage.stageCode()==owner.owningStage()).toList();
        require(selected.size()<=1,"FLOW_PROJECTION_GROUP_STAGE_AMBIGUOUS");
        return selected.isEmpty()?original:target;
    }
    private Long repairPolicyVersion(FileParseFlowScope scope,Map<String,Object> request,Map<String,Object> unit) {
        Long target=number(unit,"profile_version_id");Long original=number(request,"profile_version_id");
        if(target.equals(original))return original;
        var rows=jdbc.queryForList("select stage_config from file_parse_profile_version where app_id=? and id=? and status in ('PUBLISHED','RETIRED') and published_at is not null",scope.sourceAppId(),target);
        require(rows.size()==1,"FLOW_REPAIR_POLICY_TARGET_UNAVAILABLE");
        var stages=json.convertValue(json.readTree(Objects.toString(rows.getFirst().get("stage_config"))),
                new tools.jackson.core.type.TypeReference<List<io.saasforge.fileparsing.core.profile.FileParseProfileDefinition.StageDefinition>>() { });
        return io.saasforge.fileparsing.core.quality.PostQualityConfiguration.ownsRepairPolicy(stages)?target:original;
    }
    boolean live(FileParseFlowRunEntity run,FlowExecutionAuthority a,Instant now) {
        return run!=null && List.of("RUNNING","WAITING").contains(run.state) && current(run,a,now);
    }
    boolean current(FileParseFlowRunEntity run,FlowExecutionAuthority a,Instant now) {
        return a.leaseUntil().isAfter(now) && currentWindow(run,a,now);
    }
    /** All durable fences remain mandatory when distinguishing a spent coordinator tick from stale ownership. */
    boolean currentWindow(FileParseFlowRunEntity run,FlowExecutionAuthority a,Instant now) {
        if(run==null || run.ownerGeneration!=a.ownerGeneration()
                || run.generation!=a.flowGeneration() || !run.parentJobId.equals(a.parentJobId()) || run.executionWindowNo!=a.executionWindowNo()
                || !run.deadline.equals(a.deadline()) || !run.deadline.isAfter(now)) return false;
        var owner=converter.owner(run);var facts=lockOwner(owner);
        var initialSupervision=supervisionSnapshot(run);
        if(owner.kind()==FileParseFlowOwner.Kind.PRODUCTION_STAGE) {
            if(a.supervisionGeneration()!=null || a.supervisionAttempt()!=null)return false;
        } else if(a.supervisionGeneration()==null || a.supervisionAttempt()==null
                || initialSupervision.path("generation").asLong(-1)!=a.supervisionGeneration()
                || initialSupervision.path("attempt").asInt(-1)!=a.supervisionAttempt()) return false;
        if(facts.generation()!=run.ownerGeneration || !facts.jobId().equals(run.parentJobId)) return false;
        if(!jobCurrent(owner.scope(),run.parentJobId,null,run.deadline,now,false)
                || !jobCurrent(owner.scope(),a.childJobId(),a.childJobAttempt(),run.deadline,now,true)) return false;
        if(owner instanceof FileParseFlowOwner.DebugOwner) {
            return supervision(facts,a,run,now,true);
        }
        var receipt=row("file_parse_stage_receipt","id",run.activeReceiptId,owner.scope(),false);
        if(!Objects.equals(number(receipt,"request_id"),run.productionRequestId) || !Objects.equals(number(receipt,"request_generation"),run.ownerGeneration)
                || !Objects.equals(number(receipt,"async_job_id"),run.parentJobId) || !run.owningStageCode.equals(receipt.get("stage_code"))
                || !List.of("PREPARED","DEFERRED","WAITING_NODES").contains(receipt.get("status")) || !"IN_PROCESS".equals(receipt.get("execution_target"))) return false;
        return owner.kind()!=FileParseFlowOwner.Kind.PRODUCTION_UNIT || supervision(facts,a,run,now,false);
    }
    tools.jackson.databind.JsonNode supervisionSnapshot(FileParseFlowRunEntity run) {
        if(run.generation==1)return json.readTree(run.planSnapshot).path("initialSupervision");
        var scope=new FileParseFlowScope(run.tenantId,run.sourceAppId);
        var receipts=decisions.selectList(FileParseFlowPersistenceSupport.<FileParseFlowDecisionEntity>scope(scope).eq("flow_run_id",run.id)
                .eq("flow_generation",run.generation).eq("decision_type","EXECUTION_WINDOW"));
        require(receipts.size()==1,"FLOW_WINDOW_PROOF_MISSING");
        var decision=converter.decision(receipts.getFirst());var evidence=decision.evidence().json();
        var window=json.treeToValue(evidence.path("window"),FileParseFlowExecutionWindow.class);
        require("WINDOW_ADOPT".equals(evidence.path("kind").asText()) && window.ownerGeneration()==run.ownerGeneration
                && window.parentJobId().equals(run.parentJobId) && Objects.equals(window.activeReceiptId(),run.activeReceiptId)
                && window.number()==run.executionWindowNo && window.deadline().equals(run.deadline),"FLOW_WINDOW_PROOF_DRIFT");
        return evidence.path("supervision");
    }
    private boolean supervision(OwnerFacts facts,FlowExecutionAuthority a,FileParseFlowRunEntity run,Instant now,boolean debug) {
        if(a.supervisionGeneration()==null || a.supervisionAttempt()==null) return false;
        var selected=facts.ownerRow(); String state=Objects.toString(selected.get("state"));
        if("WAITING_NODES".equals(state)) return (debug || Objects.equals(number(selected,"flow_run_id"),run.id))
                && Objects.equals(number(selected,"flow_supervision_generation"),a.supervisionGeneration())
                && Objects.equals(number(selected,"flow_supervision_attempt"),a.supervisionAttempt().longValue())
                && Objects.equals(number(selected,"flow_execution_window_no"),run.executionWindowNo.longValue())
                && Objects.equals(instant(selected,"flow_deadline"),run.deadline);
        return "RUNNING".equals(state) && instant(selected,"lease_until")!=null && instant(selected,"lease_until").isAfter(now)
                && a.supervisionGeneration()==facts.generation() && Objects.equals(number(selected,"attempt"),a.supervisionAttempt().longValue());
    }
    boolean jobCurrent(FileParseFlowScope scope,Long id,Integer attempt,Instant deadline,Instant now,boolean child) {
        var rows=jdbc.queryForList("select status,attempts,timeout_at,cancellation_requested_at,execution_scope from async_job where tenant_id=? and source_app_id=? and job_id=?",scope.tenantId(),scope.sourceAppId(),id);
        if(rows.size()!=1) return false;var job=rows.getFirst();
        return "APP".equals(job.get("execution_scope")) && job.get("cancellation_requested_at")==null
                && (child?"RUNNING".equals(job.get("status")):List.of("RUNNING","PENDING","WAITING_RETRY").contains(job.get("status")))
                && (attempt==null || Objects.equals(number(job,"attempts"),attempt.longValue()))
                && deadline.equals(instant(job,"timeout_at")) && deadline.isAfter(now);
    }
    void requireWindow(FileParseFlowOwner owner,OwnerFacts facts,FileParseFlowExecutionWindow window) {
        require(facts.generation()==window.ownerGeneration() && facts.jobId().equals(window.parentJobId())
                && window.deadline().isAfter(clock.instant()) && jobCurrent(owner.scope(),window.parentJobId(),null,window.deadline(),clock.instant(),false),"flow window is stale");
        if(owner.kind()==FileParseFlowOwner.Kind.DEBUG_CASE) {
            require(window.activeReceiptId()==null && window.supervisionGeneration()!=null
                    && window.supervisionGeneration()==facts.generation() && Objects.equals(number(facts.ownerRow(),"attempt"),window.supervisionAttempt().longValue()),"debug supervision mismatch");
        } else {
            var receipt=row("file_parse_stage_receipt","id",window.activeReceiptId(),owner.scope(),false);
            Long request=owner instanceof FileParseFlowOwner.StageOwner stage?stage.requestId():((FileParseFlowOwner.UnitOwner)owner).requestId();
            require(request.equals(number(receipt,"request_id")) && facts.generation()==number(receipt,"request_generation")
                    && facts.jobId().equals(number(receipt,"async_job_id")) && owner.owningStage().name().equals(receipt.get("stage_code"))
                    && List.of("PREPARED","DEFERRED","WAITING_NODES").contains(receipt.get("status")) && "IN_PROCESS".equals(receipt.get("execution_target")),"flow stage receipt is stale");
            if(owner.kind()==FileParseFlowOwner.Kind.PRODUCTION_UNIT) require(window.supervisionGeneration()!=null
                    && window.supervisionGeneration()==facts.generation() && Objects.equals(number(facts.ownerRow(),"attempt"),window.supervisionAttempt().longValue()),"unit supervision mismatch");
        }
    }
    FileParseFlowRuntimeRecords.Budget reserve(FileParseFlowOwner owner,FileParseFlowRunEntity target,FileParseFlowRuntimeRecords.Budget delta) {
        var total=reserveOwner(owner,delta);
        jdbc.update("update file_parse_flow_run set dynamic_node_count=dynamic_node_count+?,persisted_bytes=persisted_bytes+?,expression_evaluation_count=expression_evaluation_count+?,updated_at=?,version_no=version_no+1 where tenant_id=? and source_app_id=? and id=?",
                delta.dynamicNodes(),delta.persistedBytes(),delta.expressionEvaluations(),at(clock.instant()),owner.scope().tenantId(),owner.scope().sourceAppId(),target.id);
        return total;
    }
    /** Caller holds the actual request/Debug Run lock. Pure replay has no FlowRun to fabricate or mutate. */
    FileParseFlowRuntimeRecords.Budget reserveOwner(FileParseFlowOwner owner,FileParseFlowRuntimeRecords.Budget delta) {
        String ownerColumn=owner instanceof FileParseFlowOwner.DebugOwner?"debug_run_id":"production_request_id";
        Long ownerId=owner instanceof FileParseFlowOwner.DebugOwner debug?debug.runId():owner instanceof FileParseFlowOwner.StageOwner stage?stage.requestId():((FileParseFlowOwner.UnitOwner)owner).requestId();
        String ownerTable=owner instanceof FileParseFlowOwner.DebugOwner?"file_parse_debug_run":"file_parse_request";
        // Fresh JDBC reads see prior reservations in an enclosing transaction. Retained-detail deletion cannot reset totals.
        var counts=jdbc.queryForMap("""
                select coalesce(min((plan_snapshot->'limits'->>'maximumDynamicNodes')::integer),50000) as max_nodes,
                    coalesce(min((plan_snapshot->'limits'->>'maximumPersistedBytes')::integer),67108864) as max_bytes,
                    coalesce(min((plan_snapshot->'limits'->>'maximumExpressionEvaluations')::integer),100000) as max_evals
                from file_parse_flow_run where tenant_id=? and source_app_id=? and """+" "+ownerColumn+"=?",
                owner.scope().tenantId(),owner.scope().sourceAppId(),ownerId);
        var actual=row(ownerTable,"id",ownerId,owner.scope(),true);
        long nodes=Math.addExact(number(actual,"flow_dynamic_node_count"),delta.dynamicNodes());
        long bytes=Math.addExact(number(actual,"flow_persisted_bytes"),delta.persistedBytes());
        long evals=Math.addExact(number(actual,"flow_expression_evaluation_count"),delta.expressionEvaluations());
        long maxNodes=Math.min(50000,number(counts,"max_nodes")),maxBytes=Math.min(67108864,number(counts,"max_bytes")),maxEvals=Math.min(100000,number(counts,"max_evals"));
        require(nodes<=maxNodes && bytes<=maxBytes && evals<=maxEvals,"FLOW_OWNER_BUDGET_EXCEEDED");
        var total=new FileParseFlowRuntimeRecords.Budget(nodes,bytes,evals);
        jdbc.update("update "+ownerTable+" set flow_dynamic_node_count=?,flow_persisted_bytes=?,flow_expression_evaluation_count=? where tenant_id=? and source_app_id=? and id=?",
                nodes,bytes,evals,owner.scope().tenantId(),owner.scope().sourceAppId(),ownerId);
        return total;
    }
}
