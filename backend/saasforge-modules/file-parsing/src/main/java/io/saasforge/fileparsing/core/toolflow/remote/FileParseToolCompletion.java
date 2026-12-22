package io.saasforge.fileparsing.core.toolflow.remote;

import io.saasforge.fileparsing.core.quality.FileParseContentFailureReason;
import io.saasforge.fileparsing.core.stage.CompletedArtifactRef;
import io.saasforge.fileparsing.core.toolflow.FileParseFlowContracts;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolResult;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import tools.jackson.databind.JsonNode;

/** Untrusted remote statement. Only local native-source acceptance can grant provenance and actual artifact IDs. */
public record FileParseToolCompletion(String contractVersion,FileParseToolInvocation.Identity identity,Result result,List<Output> outputs) {
    public record Failure(FileParseToolResult.FailureKind kind,String code,Set<FileParseContentFailureReason> contentReasons,Set<String> evidenceSlots) {
        public Failure {
            Objects.requireNonNull(kind);code=FileParseFlowContracts.text(code,"remote error code");
            if(!code.matches("[A-Z][A-Z0-9_]{0,127}"))throw new IllegalArgumentException("invalid remote error code");
            contentReasons=FileParseFlowContracts.orderedEnums(contentReasons);
            evidenceSlots=java.util.Collections.unmodifiableSet(new java.util.LinkedHashSet<>(evidenceSlots.stream().sorted().toList()));
            if(kind==FileParseToolResult.FailureKind.CONTENT && (contentReasons.isEmpty() || evidenceSlots.isEmpty())
                    || kind!=FileParseToolResult.FailureKind.CONTENT && (!contentReasons.isEmpty() || !evidenceSlots.isEmpty()))
                throw new IllegalArgumentException("remote content failure requires reserved evidence slots");
        }
    }
    public record Result(JsonNode value,Failure failure) {
        public Result {
            if(failure!=null && value!=null && value.isNull())value=null;
            if((value==null)==(failure==null))throw new IllegalArgumentException("remote Tool requires a value or typed failure");
            if(value!=null)value=FileParseFlowContracts.json(value,262144);
        }
        @Override public JsonNode value(){return value==null?null:value.deepCopy();}
    }
    public record Output(String slotCode,CompletedArtifactRef artifact) {
        public Output {slotCode=FileParseFlowContracts.id(slotCode);Objects.requireNonNull(artifact);}
    }
    public FileParseToolCompletion {
        if(!FileParseToolInvocation.VERSION.equals(contractVersion))throw new IllegalArgumentException("unsupported remote Tool contract");
        Objects.requireNonNull(identity);Objects.requireNonNull(result);outputs=List.copyOf(outputs);
        if(outputs.size()>256)throw new IllegalArgumentException("remote output budget exceeded");
        var slots=new HashSet<String>();var files=new HashSet<String>();
        for(var output:outputs)if(!slots.add(output.slotCode()) || !files.add(output.artifact().fileCode()))throw new IllegalArgumentException("duplicate remote output");
        if(result.failure()!=null && !slots.containsAll(result.failure().evidenceSlots()))throw new IllegalArgumentException("remote evidence slot is missing");
    }
}
