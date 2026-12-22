package io.saasforge.fileparsing.adapter.persistence.mybatis.toolflow;

import io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowNodeDefinition;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowNodeLease;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRunRef;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords;
import io.saasforge.fileparsing.core.toolflow.runtime.FlowExecutionAuthority;
import io.saasforge.fileparsing.core.toolflow.runtime.FlowNodeRef;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowNodeRepository;

import java.time.Clock;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

import static io.saasforge.fileparsing.adapter.persistence.mybatis.toolflow.FileParseFlowPersistenceSupport.at;
import static io.saasforge.fileparsing.adapter.persistence.mybatis.toolflow.FileParseFlowPersistenceSupport.require;

public final class MybatisFileParseFlowNodeRepository implements FileParseFlowNodeRepository {
    private final FileParseFlowPersistenceSupport s;
    public MybatisFileParseFlowNodeRepository(FileParseFlowPersistenceSupport support) { this.s=Objects.requireNonNull(support); }
    @Override public FileParseFlowRuntimeRecords.NodeSnapshot activate(FileParseFlowRunRef ref,String path,String instanceKey,Long parentNodeId,
            String itemKey,Integer order,FileParseFlowNodeDefinition.Kind kind,Long jobId,String executionRef) {
        return s.tx.execute(status -> {
            var run=s.lock(ref);require(List.of("RUNNING","WAITING").contains(run.state) && run.deadline.isAfter(s.clock.instant()),"flow is not active");
            var facts=s.lockOwner(s.converter.owner(run));require(facts.generation()==run.ownerGeneration && facts.jobId().equals(run.parentJobId),"flow owner changed");
            if(parentNodeId!=null) {var parent=s.nodes.scoped(ref.scope(),parentNodeId);require(parent!=null && parent.flowRunId.equals(run.id),"node parent belongs to another flow");}
            if(jobId!=null) require(s.jobCurrent(ref.scope(),jobId,null,run.deadline,s.clock.instant(),false),"node child Job does not belong to this execution");
            var existing=s.nodes.selectList(FileParseFlowPersistenceSupport.<FileParseFlowNodeEntity>scope(ref.scope()).eq("flow_run_id",run.id).eq("instance_key",instanceKey));
            if(!existing.isEmpty()) {
                var saved=existing.getFirst();require(saved.nodePath.equals(path) && Objects.equals(saved.parentNodeId,parentNodeId)
                        && Objects.equals(saved.itemKey,itemKey) && Objects.equals(saved.itemOrder,order) && saved.kind.equals(kind.name()),"node instance identity collision");
                require(Objects.equals(saved.currentJobId,jobId),"child Job changes require a fenced retry transition");return s.converter.node(saved);
            }
            var v=new FileParseFlowNodeEntity();v.id=s.ids.get();v.tenantId=ref.scope().tenantId();v.sourceAppId=ref.scope().sourceAppId();v.flowRunId=run.id;
            v.nodePath=path;v.instanceKey=instanceKey;v.parentNodeId=parentNodeId;v.itemKey=itemKey;v.itemOrder=order;v.kind=kind.name();v.state="READY";
            v.currentAttempt=0;v.activationNo=1;v.currentJobId=jobId;v.executionRef=executionRef;v.createdAt=s.clock.instant();v.updatedAt=v.createdAt;v.versionNo=0L;
            s.converter.node(v);s.reserve(s.converter.owner(run),run,new FileParseFlowRuntimeRecords.Budget(1,0,0));s.nodes.insert(v);return s.converter.node(v);
        });
    }
    @Override public Optional<FileParseFlowNodeLease> claim(FlowNodeRef ref,FlowExecutionAuthority a,Clock time) {
        return s.tx.execute(status -> {
            FileParseFlowRunEntity run;
            try {run=s.lock(ref.run());if(!s.live(run,a,time.instant()))return Optional.empty();}
            catch(IllegalArgumentException|IllegalStateException stale) { return Optional.empty(); }
            s.row("file_parse_flow_node","id",ref.nodeId(),ref.run().scope(),true);
            var node=s.nodes.scoped(ref.run().scope(),ref.nodeId());
            if(node==null || !node.flowRunId.equals(run.id) || !node.kind.equals("TOOL") || !Objects.equals(node.currentJobId,a.childJobId())
                    || !List.of("READY","WAITING_RETRY","WAITING_RESOURCE").contains(node.state) || node.currentAttempt>=3
                    || node.nextRunAt!=null && node.nextRunAt.isAfter(time.instant())) return Optional.empty();
            var attempt=new FileParseFlowAttemptEntity();attempt.id=s.ids.get();attempt.tenantId=run.tenantId;attempt.sourceAppId=run.sourceAppId;
            attempt.flowRunId=run.id;attempt.nodeId=node.id;attempt.attemptNo=node.currentAttempt+1;attempt.ownerKind=run.ownerKind;attempt.ownerId=run.ownerId;
            attempt.ownerGeneration=run.ownerGeneration;attempt.flowGeneration=run.generation;attempt.parentJobId=run.parentJobId;attempt.jobId=a.childJobId();attempt.jobAttempt=a.childJobAttempt();
            attempt.stageReceiptId=run.activeReceiptId;
            if(run.ownerKind.equals("PRODUCTION_UNIT")) {attempt.rootSupervisionGeneration=a.supervisionGeneration();attempt.rootSupervisionAttempt=a.supervisionAttempt();}
            attempt.executionWindowNo=run.executionWindowNo;attempt.leaseToken=UUID.randomUUID().toString();attempt.leaseUntil=a.leaseUntil();attempt.deadline=run.deadline;
            attempt.inputDigest=a.inputDigest();attempt.toolDigest=a.toolDigest();attempt.outcome="RUNNING";attempt.executedByType="SYSTEM";
            attempt.executionRef="async-job:"+a.childJobId()+"/attempt:"+a.childJobAttempt();attempt.startedAt=time.instant();
            s.converter.attempt(attempt);s.attempts.insert(attempt);
            s.jdbc.update("update file_parse_flow_node set state='RUNNING',current_attempt=?,next_run_at=null,updated_at=?,version_no=version_no+1 where tenant_id=? and source_app_id=? and id=?",
                    attempt.attemptNo,at(time.instant()),run.tenantId,run.sourceAppId,node.id);
            s.jdbc.update("update file_parse_flow_run set updated_at=?,version_no=version_no+1 where tenant_id=? and source_app_id=? and id=?",at(time.instant()),run.tenantId,run.sourceAppId,run.id);
            return Optional.of(new FileParseFlowNodeLease(ref,attempt.id,attempt.attemptNo,a,attempt.leaseToken,attempt.executionRef));
        });
    }
    @Override public Optional<FileParseFlowRuntimeRecords.NodeSnapshot> find(FlowNodeRef ref) {
        var v=s.nodes.scoped(ref.run().scope(),ref.nodeId());return v==null || !v.flowRunId.equals(ref.run().runId())?Optional.empty():Optional.of(s.converter.node(v));
    }
    @Override public List<FileParseFlowRuntimeRecords.NodeSnapshot> children(FileParseFlowRunRef ref,Long parent,int offset,int limit) {
        FileParseFlowPersistenceSupport.page(offset,limit);
        if(s.runs.scoped(ref.scope(),ref.runId())==null)return List.of();
        var query=FileParseFlowPersistenceSupport.<FileParseFlowNodeEntity>scope(ref.scope()).eq("flow_run_id",ref.runId());
        if(parent==null)query.isNull("parent_node_id");else query.eq("parent_node_id",parent);
        return s.nodes.selectList(query.orderByAsc("item_order","id").last("limit "+limit+" offset "+offset)).stream().map(s.converter::node).toList();
    }
}
