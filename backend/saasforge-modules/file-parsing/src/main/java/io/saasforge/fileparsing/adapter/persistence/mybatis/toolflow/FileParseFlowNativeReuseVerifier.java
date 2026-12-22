package io.saasforge.fileparsing.adapter.persistence.mybatis.toolflow;

import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.toolflow.nativecall.NativeCallPlan;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowNodeLease;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords.NativeReference;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords.NativeUse;
import java.util.HashSet;
import java.util.Map;
import java.util.Objects;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** Verifies the exact auxiliary native slot through at most three real attempts; primary pointers are insufficient. */
public final class FileParseFlowNativeReuseVerifier {
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    public FileParseFlowNativeReuseVerifier(JdbcTemplate jdbc,ObjectMapper json) {this.jdbc=Objects.requireNonNull(jdbc);this.json=Objects.requireNonNull(json);}
    public void requireReuse(FileParseFlowNodeLease lease,Long originalProducer,NativeReference reference,NativeCallPlan plan,String callIdentity) {
        Long current=lease.attemptId();var visited=new HashSet<Long>();
        for(int count=0;count<3;count++) {
            require(visited.add(current));var attempt=attempt(lease,current);
            var preparation=decision(lease,current,"NATIVE_PREPARATION",plan);
            verifyPreparation(preparation,lease,reference,plan,callIdentity,current.equals(originalProducer)?NativeUse.DISPATCH:NativeUse.REUSE);
            require(number(preparation,"flow_generation").equals(number(attempt,"flow_generation")));
            if(current.equals(originalProducer))return;
            var reuse=decision(lease,current,"REUSE",plan);var proof=evidence(reuse);
            require(plan.digest().equals(proof.path("nativePlanDigest").asText()) && same(reference,json.treeToValue(proof.path("nativeReference"),NativeReference.class),NativeUse.REUSE)
                    && Objects.equals(preparation.get("decision_slot"),reuse.get("decision_slot")) && number(preparation,"id").equals(id(proof.path("preparationDecisionId")))
                    && lease.authority().toolDigest().equals(reuse.get("rule_digest")));
            Long previous=number(reuse,"original_attempt_id");require(previous!=null);
            var sourceAttempt=attempt(lease,previous);require(number(sourceAttempt,"attempt_no")<number(attempt,"attempt_no"));
            var source=decision(lease,previous,"NATIVE_PREPARATION",plan);
            require(number(source,"id").equals(number(reuse,"reuse_source_decision_id")));
            current=previous;
        }
        throw rejected();
    }
    private Map<String,Object> attempt(FileParseFlowNodeLease lease,Long id) {
        var scope=lease.node().run().scope();
        var rows=jdbc.queryForList("select id,attempt_no,flow_generation,input_digest,tool_digest from file_parse_flow_attempt where tenant_id=? and source_app_id=? and flow_run_id=? and node_id=? and id=?",
                scope.tenantId(),scope.sourceAppId(),lease.node().run().runId(),lease.node().nodeId(),id);
        require(rows.size()==1);var row=rows.getFirst();require(lease.authority().inputDigest().equals(row.get("input_digest")) && lease.authority().toolDigest().equals(row.get("tool_digest")));return row;
    }
    private Map<String,Object> decision(FileParseFlowNodeLease lease,Long attempt,String type,NativeCallPlan plan) {
        var scope=lease.node().run().scope();String slot="native/"+attempt+"/"+plan.purpose()+"/"+plan.ordinal();
        var rows=jdbc.queryForList("select * from file_parse_flow_decision where tenant_id=? and source_app_id=? and flow_run_id=? and node_id=? and attempt_id=? and decision_type=? and decision_slot=?",
                scope.tenantId(),scope.sourceAppId(),lease.node().run().runId(),lease.node().nodeId(),attempt,type,slot);
        require(rows.size()==1);var row=rows.getFirst();evidence(row);require(lease.authority().inputDigest().equals(row.get("input_digest")));return row;
    }
    private void verifyPreparation(Map<String,Object> row,FileParseFlowNodeLease lease,NativeReference reference,NativeCallPlan plan,String identity,NativeUse use) {
        var proof=evidence(row);
        require(plan.equals(json.treeToValue(proof.path("nativePlan"),NativeCallPlan.class)) && identity.equals(proof.path("callIdentity").asText())
                && lease.authority().toolDigest().equals(proof.path("toolDigest").asText()) && plan.targetBindingDigest().equals(row.get("rule_digest"))
                && same(reference,json.treeToValue(proof.path("nativeReference"),NativeReference.class),use));
    }
    private JsonNode evidence(Map<String,Object> row) {
        var value=json.readTree(row.get("evidence").toString());require(CanonicalJson.sha256Hex(value).equals(row.get("evidence_digest")));return value;
    }
    private static boolean same(NativeReference expected,NativeReference actual,NativeUse use) {
        return actual!=null && actual.use()==use && expected.kind().equals(actual.kind()) && expected.id().equals(actual.id())
                && expected.slot().equals(actual.slot()) && expected.targetBindingDigest().equals(actual.targetBindingDigest());
    }
    private static Long id(JsonNode node) {try {long value=Long.parseLong(node.asText());require(value>0);return value;}catch(NumberFormatException invalid) {throw rejected();}}
    private static Long number(Map<String,Object> row,String key) {var value=row.get(key);return value==null?null:((Number)value).longValue();}
    private static void require(boolean valid) {if(!valid)throw rejected();}
    private static IllegalStateException rejected() {return new IllegalStateException("FLOW_NATIVE_REUSE_PROOF_REQUIRED");}
}
