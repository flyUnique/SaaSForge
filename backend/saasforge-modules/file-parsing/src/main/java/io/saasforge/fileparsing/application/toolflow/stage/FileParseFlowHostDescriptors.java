package io.saasforge.fileparsing.application.toolflow.stage;

import io.saasforge.fileparsing.core.stage.FileParseExecutionTarget;
import io.saasforge.fileparsing.core.stage.FileParseProcessorDescriptor;
import io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowHosts;
import io.saasforge.fileparsing.core.toolflow.schema.FileParseToolSchemas;
import java.util.Map;
import java.util.Set;

/** Preserves mandatory action capabilities while isolating graph and native policy namespaces. */
public final class FileParseFlowHostDescriptors {
    private FileParseFlowHostDescriptors() { }
    public static FileParseProcessorDescriptor of(FileParseProcessorDescriptor nativeAction) {
        var schema=FileParseToolSchemas.object(Map.of("flow",FileParseToolSchemas.jsonObject(),
                "contract",nativeAction.safeParameterSchema()),Set.of("flow"));
        return new FileParseProcessorDescriptor(FileParseFlowHosts.code(nativeAction.stageCode()),"1",nativeAction.stageCode(),
                Set.of(FileParseExecutionTarget.IN_PROCESS),nativeAction.inputArtifactRoles(),nativeAction.outputArtifactRoles(),schema,
                nativeAction.mayCreateCheckpointTypes(),nativeAction.mayCreateGroups(),nativeAction.mayCreateCandidateItems(),false,
                nativeAction.contentFailureReasons());
    }
}
