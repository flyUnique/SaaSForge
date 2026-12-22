package io.saasforge.fileparsing.adapter.toolflow.stage;

import io.saasforge.fileparsing.core.stage.FileParseProcessorContext;
import io.saasforge.fileparsing.core.stage.FileParseProcessorResult;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.toolflow.proof.FileParseFlowProof;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolResult;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowStageAdmissionPort;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowStageOutputPort;
import java.util.Objects;

/** Native ROOT/target and RAW/projection verification precedes standard candidate export. */
public final class ExtractionStageContract extends AbstractStageContract {
    private final FileParseFlowStageOutputPort outputs;
    public ExtractionStageContract(FileParseFlowStageAdmissionPort admission, FileParseFlowStageOutputPort outputs) {
        super(FileParseStageCode.EXTRACT, admission); this.outputs = Objects.requireNonNull(outputs);
    }
    @Override public FileParseProcessorResult finish(FileParseProcessorContext context, FileParseFlowProof proof, FileParseToolResult output) {
        requireContext(context); Objects.requireNonNull(proof);
        if (output.failure() != null || !output.value().isObject()) throw new IllegalArgumentException("FLOW_EXTRACTION_OUTPUT_INVALID");
        return outputs.accept(nativeContext(context), proof, output);
    }
}
