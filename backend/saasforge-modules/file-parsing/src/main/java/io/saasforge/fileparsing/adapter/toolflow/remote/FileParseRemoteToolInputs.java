package io.saasforge.fileparsing.adapter.toolflow.remote;

import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.common.id.InternalIdStrings;
import io.saasforge.fileparsing.core.flow.FileParseExecutionScope;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolInput;
import io.saasforge.fileparsing.core.workspace.FileParseArtifact;
import io.saasforge.fileparsing.port.FileParseArtifactRepository;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import tools.jackson.databind.JsonNode;

/** Only ARTIFACT_REF Schema ports can select File sources; ordinary JSON retains its business semantics. */
public final class FileParseRemoteToolInputs {
    private FileParseRemoteToolInputs() { }
    public static List<FileParseArtifact> resolve(FileParseExecutionScope scope, FileParseToolInput input, JsonNode schema, FileParseArtifactRepository repository) {
        var values=JsonContractSupport.strictMapper().valueToTree(input.values());
        new io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowPortSchema(schema).validateValue(values);
        var resolved = new LinkedHashMap<Long, FileParseArtifact>();
        visit(scope, values, schema, repository, resolved);
        return List.copyOf(resolved.values());
    }
    private static void visit(FileParseExecutionScope scope, JsonNode value, JsonNode schema, FileParseArtifactRepository repository, Map<Long, FileParseArtifact> result) {
        if(value==null || value.isNull())return;
        if ("ARTIFACT_REF".equals(schema.path("x-flow-port").asString())) {
            if (value.size() != 2 || !value.path("artifactId").isString() || !value.path("checksumSha256").isString()) throw invalid();
            var id = InternalIdStrings.requirePositive(value.path("artifactId").asString());
            var actual = repository.findById(scope.tenantId(), scope.sourceAppId(), scope.requestId(), id).orElseThrow(FileParseRemoteToolInputs::invalid);
            if (!actual.artifactId().equals(id) || !actual.tenantId().equals(scope.tenantId()) || !actual.sourceAppId().equals(scope.sourceAppId())
                    || !actual.requestId().equals(scope.requestId()) || !actual.checksumSha256().equals(value.path("checksumSha256").asString())) throw invalid();
            result.putIfAbsent(id, actual); return;
        }
        if(schema.path("oneOf").isArray()) {
            var matching=new java.util.ArrayList<JsonNode>();
            for(var branch:schema.path("oneOf")) {
                try { new io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowPortSchema(branch).validateValue(value); matching.add(branch); }
                catch(IllegalArgumentException mismatch) { /* Exactly one branch must own the value. */ }
            }
            if(matching.size()!=1)throw invalid();visit(scope,value,matching.getFirst(),repository,result);return;
        }
        if(value.isArray() && schema.path("items").isObject()) for(var child:value)visit(scope,child,schema.path("items"),repository,result);
        else if(value.isObject())for(var property:schema.path("properties").properties())
            if(value.has(property.getKey()))visit(scope,value.path(property.getKey()),property.getValue(),repository,result);
    }
    private static IllegalArgumentException invalid() { return new IllegalArgumentException("FLOW_REMOTE_SOURCE_NOT_OWNED"); }
}
