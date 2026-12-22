package io.saasforge.fileparsing.application.toolflow.stage;

import io.saasforge.fileparsing.adapter.capability.BuiltinNormalizeProcessor;
import io.saasforge.fileparsing.core.stage.FileParseProcessorContext;
import io.saasforge.fileparsing.core.stage.FileParseProcessorDescriptor;
import io.saasforge.fileparsing.core.stage.FileParseProcessorResult;
import io.saasforge.fileparsing.port.FileParseStageProcessor;
import java.util.Objects;

/** Native receipt coordinator; this Host does not make NORMALIZE a quality pure Stage. */
public final class FileParseFlowNormalizationProcessor implements FileParseStageProcessor {
    private final BuiltinNormalizeProcessor action;
    private final FileParseProcessorDescriptor descriptor;
    public FileParseFlowNormalizationProcessor(BuiltinNormalizeProcessor action) {
        this.action=Objects.requireNonNull(action);descriptor=FileParseFlowHostDescriptors.of(action.descriptor());
    }
    @Override public FileParseProcessorDescriptor descriptor() {return descriptor;}
    @Override public long maximumInputBytes() {return action.maximumInputBytes();}
    @Override public long maximumOutputBytes() {return action.maximumOutputBytes();}
    @Override public FileParseProcessorResult execute(FileParseProcessorContext context) {return action.execute(context);}
}
