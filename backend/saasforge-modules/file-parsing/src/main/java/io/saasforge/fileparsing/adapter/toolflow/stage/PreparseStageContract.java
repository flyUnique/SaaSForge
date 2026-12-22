package io.saasforge.fileparsing.adapter.toolflow.stage;

import io.saasforge.fileparsing.core.stage.FileParseProcessorContext;
import io.saasforge.fileparsing.core.stage.FileParseProcessorResult;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.toolflow.proof.FileParseFlowProof;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolResult;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowStageAdmissionPort;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowStageOutputPort;
import java.util.Objects;

/** The output acceptor verifies typed features against actual frozen sources, never client classifications. */
public final class PreparseStageContract extends AbstractStageContract {
    private final FileParseFlowStageOutputPort outputs;
    private final java.util.function.Consumer<FileParseProcessorContext> configuration;
    public PreparseStageContract(FileParseFlowStageAdmissionPort admission, FileParseFlowStageOutputPort outputs) {
        this(admission,outputs,ignored -> { });
    }
    public PreparseStageContract(FileParseFlowStageAdmissionPort admission, FileParseFlowStageOutputPort outputs,
            java.util.function.Consumer<FileParseProcessorContext> configuration) {
        super(FileParseStageCode.PREPARSE, admission); this.outputs = Objects.requireNonNull(outputs);this.configuration=Objects.requireNonNull(configuration);
    }
    @Override void validateConfiguration(FileParseProcessorContext context) {configuration.accept(nativeContext(context));}
    @Override public FileParseProcessorResult finish(FileParseProcessorContext context, FileParseFlowProof proof, FileParseToolResult output) {
        requireContext(context); Objects.requireNonNull(proof);
        return outputs.accept(nativeContext(context), proof, output);
    }
}
