package io.saasforge.fileparsing.adapter.toolflow.stage;

import io.saasforge.fileparsing.core.stage.FileParseProcessorContext;
import io.saasforge.fileparsing.core.stage.FileParseProcessorResult;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.toolflow.proof.FileParseFlowProof;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolResult;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowStageAdmissionPort;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowStageOutputPort;
import java.util.Objects;
import java.util.Set;

/** CLEAN/MAP/AGGREGATE require whole pure replay; NORMALIZE retains its authoritative receipt boundary. */
public final class TransformationStageContract extends AbstractStageContract {
    private final FileParseFlowStageOutputPort outputs;
    private final java.util.Optional<io.saasforge.fileparsing.port.toolflow.FileParseProjectionStageAdmissionPort> projections;
    public TransformationStageContract(FileParseStageCode stage, FileParseFlowStageAdmissionPort admission, FileParseFlowStageOutputPort outputs) {
        this(stage, admission, outputs, java.util.Optional.empty());
    }
    public TransformationStageContract(FileParseStageCode stage, FileParseFlowStageAdmissionPort admission, FileParseFlowStageOutputPort outputs,
            java.util.Optional<io.saasforge.fileparsing.port.toolflow.FileParseProjectionStageAdmissionPort> projections) {
        super(stage, admission); this.outputs = Objects.requireNonNull(outputs); this.projections = Objects.requireNonNull(projections);
        if (!Set.of(FileParseStageCode.CLEAN, FileParseStageCode.MAP, FileParseStageCode.AGGREGATE, FileParseStageCode.NORMALIZE).contains(stage))
            throw new IllegalArgumentException("transformation StageContract requires an actual transformation stage");
    }
    @Override public io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowAdmission prepareProjection(FileParseProcessorContext context,
            Long groupId, java.util.function.Supplier<tools.jackson.databind.JsonNode> input) {
        requireContext(context); validateConfiguration(context);
        return projections.orElseThrow(() -> new IllegalStateException("FLOW_GROUP_STAGE_CONTRACT_UNAVAILABLE")).prepare(context, groupId, input);
    }
    @Override public FileParseProcessorResult finish(FileParseProcessorContext context, FileParseFlowProof proof, FileParseToolResult output) {
        requireContext(context); Objects.requireNonNull(proof);
        return outputs.accept(nativeContext(context), proof, output);
    }
}
