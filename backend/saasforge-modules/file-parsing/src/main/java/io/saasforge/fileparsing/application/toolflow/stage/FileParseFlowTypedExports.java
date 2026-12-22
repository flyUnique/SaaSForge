package io.saasforge.fileparsing.application.toolflow.stage;

import io.saasforge.common.id.InternalIdStrings;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowPlan;
import io.saasforge.fileparsing.core.toolflow.proof.FileParseFlowProof;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolResult;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import tools.jackson.databind.JsonNode;

/** Reads declared final exports after owning proof verification; arbitrary business JSON never selects Files. */
public final class FileParseFlowTypedExports {
    private FileParseFlowTypedExports() { }
    public static List<FileParseFlowProof.Dependency> read(FileParseFlowPlan plan,FileParseToolResult output,FileParseFlowProof proof) {
        require(output.failure()==null && output.value()!=null && plan.digest().equals(proof.planDigest())
                && proof.outputDigest().equals(CanonicalJson.sha256Hex(output.value())));
        var schema=plan.nodeSchemas().get(plan.definition().body().id());require(schema!=null);schema.validateValue(output.value());
        var selected=new LinkedHashSet<FileParseFlowProof.Dependency>();
        walk(schema.schema(),output.value(),proof,selected,0,new int[]{0});return List.copyOf(selected);
    }
    private static void walk(JsonNode schema,JsonNode value,FileParseFlowProof proof,Set<FileParseFlowProof.Dependency> selected,int depth,int[] visited) {
        require(depth<=64 && ++visited[0]<=100000);
        if(value.isMissingNode() || value.isNull())return;
        if("ARTIFACT_REF".equals(schema.path("x-flow-port").asString())) {
            boolean debug=value.has("debugTechnicalFileId");String key=debug?"debugTechnicalFileId":"artifactId",kind=debug?"DEBUG_TECHNICAL_FILE":"ARTIFACT";
            require(value.isObject() && value.size()==2 && value.path(key).isString() && value.path("checksumSha256").isString()
                    && (!debug || proof.owner() instanceof FileParseFlowOwner.DebugOwner));
            Long id=InternalIdStrings.requirePositive(value.path(key).asString());String digest=value.path("checksumSha256").asString();
            var matches=proof.dependencies().stream().filter(item->item.kind().equals(kind) && item.referenceId().equals(id) && item.digest().equals(digest)
                    && Set.of("SOURCE","OUTPUT").contains(item.role())).toList();require(!matches.isEmpty());
            selected.add(matches.stream().filter(item->item.role().equals("OUTPUT")).findFirst().orElse(matches.getFirst()));return;
        }
        if(value.isArray()) {
            if(schema.path("items").isObject())for(var item:value)walk(schema.path("items"),item,proof,selected,depth+1,visited);
        } else if(value.isObject()) {
            for(var field:schema.path("properties").properties())if(value.has(field.getKey()))
                walk(field.getValue(),value.path(field.getKey()),proof,selected,depth+1,visited);
        }
    }
    private static void require(boolean valid) {if(!valid)throw new IllegalArgumentException("FLOW_STAGE_OUTPUT_REFERENCE_UNPROVEN");}
}
