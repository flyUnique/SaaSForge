package io.saasforge.fileparsing.application.toolflow.runtime;

import io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowNodeDefinition;
import java.util.LinkedHashMap;
import java.util.Map;

/** One canonical static path vocabulary for input preparation, native grants and runtime queries. */
public final class FileParseFlowDefinitionIndex {
    private FileParseFlowDefinitionIndex() { }
    public static Map<String,FileParseFlowNodeDefinition> of(FileParseFlowNodeDefinition root) {
        var result=new LinkedHashMap<String,FileParseFlowNodeDefinition>(); index(root,"body",result); return Map.copyOf(result);
    }
    private static void index(FileParseFlowNodeDefinition node,String path,Map<String,FileParseFlowNodeDefinition> output) {
        output.put(path,node);
        switch (node) {
            case FileParseFlowNodeDefinition.Tool ignored -> { }
            case FileParseFlowNodeDefinition.Sequence sequence -> sequence.steps().forEach(child -> index(child,path+"/steps/"+child.id(),output));
            case FileParseFlowNodeDefinition.Switch choice -> {
                choice.cases().forEach(branch -> index(branch.body(),path+"/cases/"+branch.code()+"/body",output));
                index(choice.defaultBranch().body(),path+"/default/"+choice.defaultBranch().code(),output);
            }
            case FileParseFlowNodeDefinition.Parallel parallel -> parallel.branches().forEach(branch -> index(branch.body(),path+"/branches/"+branch.code(),output));
            case FileParseFlowNodeDefinition.Foreach foreach -> index(foreach.body(),path+"/body",output);
            case FileParseFlowNodeDefinition.Fallback fallback -> fallback.attempts().forEach(attempt -> index(attempt.body(),path+"/attempts/"+attempt.code(),output));
        }
    }
}
