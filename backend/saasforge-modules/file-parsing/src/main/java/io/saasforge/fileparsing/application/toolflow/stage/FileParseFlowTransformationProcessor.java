package io.saasforge.fileparsing.application.toolflow.stage;

import io.saasforge.fileparsing.adapter.capability.FileParseTransformationProcessor;
import io.saasforge.fileparsing.core.stage.FileParseProcessorContext;
import io.saasforge.fileparsing.core.stage.FileParseProcessorDescriptor;
import io.saasforge.fileparsing.core.stage.FileParseProcessorResult;
import io.saasforge.fileparsing.port.FileParseStageProcessor;

/** Keeps the native whole-Stage coordinator while each actual group executes its frozen effective graph. */
public final class FileParseFlowTransformationProcessor implements FileParseStageProcessor {
    private final FileParseTransformationProcessor nativeAction;
    private final FileParseProcessorDescriptor descriptor;
    public FileParseFlowTransformationProcessor(FileParseTransformationProcessor nativeAction) {
        this.nativeAction = java.util.Objects.requireNonNull(nativeAction);
        descriptor = FileParseFlowHostDescriptors.of(nativeAction.descriptor());
    }
    @Override public FileParseProcessorDescriptor descriptor() { return descriptor; }
    @Override public long maximumInputBytes() { return nativeAction.maximumInputBytes(); }
    @Override public long maximumOutputBytes() { return nativeAction.maximumOutputBytes(); }
    @Override public FileParseProcessorResult execute(FileParseProcessorContext context) { return nativeAction.execute(context); }
}
