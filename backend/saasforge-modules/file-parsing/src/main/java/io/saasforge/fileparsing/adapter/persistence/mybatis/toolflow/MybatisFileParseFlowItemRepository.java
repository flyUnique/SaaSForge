package io.saasforge.fileparsing.adapter.persistence.mybatis.toolflow;

import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords;
import io.saasforge.fileparsing.core.toolflow.runtime.FlowDecision;
import io.saasforge.fileparsing.core.toolflow.runtime.FlowNodeRef;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowItemRepository;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import static io.saasforge.fileparsing.adapter.persistence.mybatis.toolflow.FileParseFlowPersistenceSupport.require;

public final class MybatisFileParseFlowItemRepository implements FileParseFlowItemRepository {
    private final FileParseFlowPersistenceSupport s;
    public MybatisFileParseFlowItemRepository(FileParseFlowPersistenceSupport support) { this.s=Objects.requireNonNull(support); }
    @Override public void freeze(FlowNodeRef ref,List<FileParseFlowRuntimeRecords.ManifestItem> supplied) {
        var manifest=List.copyOf(supplied);
        if(manifest.size()>10000) throw new IllegalArgumentException("manifest exceeds item budget");
        s.tx.executeWithoutResult(status -> {
            var run=s.lock(ref.run());var node=s.nodes.scoped(ref.run().scope(),ref.nodeId());require(node!=null && node.flowRunId.equals(run.id),"manifest node belongs to another flow");
            var keys=new HashSet<String>();String collection=manifest.isEmpty()?CanonicalJson.sha256Hex(s.json.valueToTree(List.of())):manifest.getFirst().collectionDigest();
            long bytes=0;
            for(int i=0;i<manifest.size();i++) {
                var item=manifest.get(i);require(item.scope().equals(ref.run().scope()) && item.flowRunId().equals(run.id) && item.foreachNodeId().equals(node.id)
                        && item.stableOrder()==i && keys.add(item.itemKey()) && collection.equals(item.collectionDigest()),"manifest has invalid ownership/order or duplicate identity");
                if(item.inputPayload()!=null)bytes=Math.addExact(bytes,item.inputPayload().json().toString().getBytes(StandardCharsets.UTF_8).length);
            }
            var normalized=s.json.valueToTree(manifest.stream().map(item -> Map.of("key",item.itemKey(),"order",item.stableOrder(),"kind",item.sourceKind(),"source",item.sourceId(),"sourceDigest",item.sourceDigest(),"input",item.inputPayload()==null?s.json.nullNode():item.inputPayload().json())).toList());
            var evidence=s.json.valueToTree(Map.of("itemCount",manifest.size(),"collectionDigest",collection,"manifestDigest",CanonicalJson.sha256Hex(normalized)));
            var decision=new MybatisFileParseFlowDecisionRepository(s);
            boolean frozen=decision.list(ref.run(),ref.nodeId()).stream().anyMatch(d -> d.type()==FileParseFlowRuntimeRecords.DecisionType.FOREACH_MANIFEST && d.slot().equals("manifest"));
            // This immutable marker also distinguishes a frozen empty manifest from an unexpanded collection.
            decision.append(new FlowDecision(ref,run.generation,FileParseFlowRuntimeRecords.DecisionType.FOREACH_MANIFEST,"manifest",null,null,run.inputDigest,run.planDigest,evidence,null,null,null,node.executionRef));
            if(frozen)return;
            s.reserve(s.converter.owner(run),run,new FileParseFlowRuntimeRecords.Budget(0,bytes,0));
            for(var item:manifest) {
                var v=new FileParseFlowItemEntity();v.id=item.id();v.tenantId=run.tenantId;v.sourceAppId=run.sourceAppId;v.flowRunId=run.id;v.foreachNodeId=node.id;
                v.itemKey=item.itemKey();v.stableOrder=item.stableOrder();v.sourceKind=item.sourceKind().name();v.sourceId=item.sourceId();v.sourceDigest=item.sourceDigest();v.collectionDigest=item.collectionDigest();
                v.inputPayload=item.inputPayload()==null?null:item.inputPayload().json().toString();v.frozenAt=s.clock.instant();v.executionRef=item.executionRef();s.items.insert(v);
            }
        });
    }
    @Override public List<FileParseFlowRuntimeRecords.ManifestItem> page(FlowNodeRef ref,int offset,int limit) {
        FileParseFlowPersistenceSupport.page(offset,limit);
        return s.items.selectList(FileParseFlowPersistenceSupport.<FileParseFlowItemEntity>scope(ref.run().scope()).eq("flow_run_id",ref.run().runId()).eq("foreach_node_id",ref.nodeId())
                .orderByAsc("stable_order").last("limit "+limit+" offset "+offset)).stream().map(s.converter::item).toList();
    }
}
