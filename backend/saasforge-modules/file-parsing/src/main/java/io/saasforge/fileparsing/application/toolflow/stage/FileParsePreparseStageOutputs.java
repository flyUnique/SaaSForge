package io.saasforge.fileparsing.application.toolflow.stage;

import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.stage.FileParseProcessorContext;
import io.saasforge.fileparsing.core.stage.FileParseProcessorDescriptor;
import io.saasforge.fileparsing.core.stage.FileParseProcessorResult;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowPortSchema;
import io.saasforge.fileparsing.core.toolflow.proof.FileParseFlowProof;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner;
import io.saasforge.fileparsing.core.toolflow.schema.FileParseToolSchemas;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolResult;
import io.saasforge.fileparsing.core.workspace.FileParseGroupState;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowStageOutputPort;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import tools.jackson.databind.ObjectMapper;

/** Only typed group features cross PREPARSE; candidate and native source authority cannot be replaced. */
public final class FileParsePreparseStageOutputs implements FileParseFlowStageOutputPort {
    private final FileParseProductionStageInputs inputs;
    private final ObjectMapper json;
    public FileParsePreparseStageOutputs(FileParseProductionStageInputs inputs,ObjectMapper json) {
        this.inputs=Objects.requireNonNull(inputs);this.json=Objects.requireNonNull(json);
    }
    public static FileParseProcessorDescriptor descriptor() {
        var contract=FileParseToolSchemas.object(Map.of("featureSchema",FileParseToolSchemas.jsonObject()),Set.of("featureSchema"));
        return FileParseProcessorDescriptor.builder("flow.preparse","1",FileParseStageCode.PREPARSE)
                .safeParameters(FileParseToolSchemas.object(Map.of("flow",FileParseToolSchemas.jsonObject(),"contract",contract),Set.of("flow","contract"))).build();
    }
    @Override public FileParseProcessorResult accept(FileParseProcessorContext context,FileParseFlowProof proof,FileParseToolResult output) {
        require(context.stageCode()==FileParseStageCode.PREPARSE && proof.owner() instanceof FileParseFlowOwner.StageOwner);
        var owner=(FileParseFlowOwner.StageOwner)proof.owner();
        require(owner.owningStage()==FileParseStageCode.PREPARSE && owner.projectionGroupId()==null && owner.scope().tenantId().equals(context.tenantId())
                && owner.scope().sourceAppId().equals(context.sourceAppId()) && owner.requestId().equals(context.requestId())
                && proof.inputDigest().equals(CanonicalJson.sha256Hex(inputs.build(context))) && output.failure()==null
                && proof.outputDigest().equals(CanonicalJson.sha256Hex(output.value())));
        var features=featureSchema(context);var probes=probes(context,output.value());
        var expected=new java.util.HashSet<String>();
        for(var group:context.requireWorkspace().groups()) {
            require(group.state()==FileParseGroupState.CONFIRMED && group.tenantId().equals(context.tenantId()) && group.sourceAppId().equals(context.sourceAppId())
                    && group.requestId().equals(context.requestId()) && expected.add(group.groupId().toString()));
        }
        require(!expected.isEmpty() && probes.propertyNames().equals(expected));
        probes.forEach(probe->{require(probe.isObject());features.validateValue(probe);});
        var accepted=new LinkedHashMap<>(context.safeInputs());accepted.put("documentProbes",probes);
        return FileParseProcessorResult.success(accepted);
    }
    private tools.jackson.databind.JsonNode probes(FileParseProcessorContext context,tools.jackson.databind.JsonNode value) {
        require(value.isObject());
        if(value.has("documentProbes")) {
            require(value.size()==1 && value.path("documentProbes").isObject());return value.path("documentProbes");
        }
        require(value.propertyNames().equals(Set.of("collectionDigest","items")) && value.path("items").isArray());
        var groups=inputs.build(context).path("groups");
        require(value.path("collectionDigest").asString().equals(CanonicalJson.sha256Hex(groups)) && value.path("items").size()==groups.size());
        var result=json.createObjectNode();
        for(int index=0;index<groups.size();index++) {
            var row=value.path("items").get(index);var id=groups.get(index).at("/source/groupId").asString();
            require(row.isObject() && row.propertyNames().equals(Set.of("itemKey","order","outcome","value")) && row.path("order").isIntegralNumber()
                    && row.path("order").canConvertToInt() && row.path("order").intValue()==index && row.path("itemKey").asString().equals("group:"+id)
                    && row.path("outcome").asString().equals("SUCCEEDED") && row.path("value").isObject() && !result.has(id));
            result.set(id,row.path("value"));
        }
        return result;
    }
    public void validateConfiguration(FileParseProcessorContext context) {featureSchema(context);}
    private FileParseFlowPortSchema featureSchema(FileParseProcessorContext context) {
        require(context.safeParameters().keySet().equals(Set.of("featureSchema")));
        var schema=json.valueToTree(context.safeParameters().get("featureSchema"));require(schema.isObject() && schema.path("type").asString().equals("object"));
        return new FileParseFlowPortSchema(schema);
    }
    private static void require(boolean valid) {if(!valid)throw new IllegalArgumentException("FLOW_PREPARSE_FEATURES_INVALID");}
}
