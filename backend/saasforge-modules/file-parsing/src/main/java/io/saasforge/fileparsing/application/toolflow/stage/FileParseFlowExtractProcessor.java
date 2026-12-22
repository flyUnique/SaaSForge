package io.saasforge.fileparsing.application.toolflow.stage;

import io.saasforge.fileparsing.adapter.capability.DocumentRoutedExtractProcessor;
import io.saasforge.fileparsing.core.stage.FileParseProcessorContext;
import io.saasforge.fileparsing.core.stage.FileParseProcessorDescriptor;
import io.saasforge.fileparsing.core.stage.FileParseProcessorResult;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowHosts;
import io.saasforge.fileparsing.port.FileParseStageProcessor;
import java.util.Objects;

/** Outer native group coordination and inner real UNIT graph execution share the same registered processor identity. */
public final class FileParseFlowExtractProcessor implements FileParseStageProcessor {
    private final FileParseToolFlowHostProcessor unit;
    private final FileParseUnroutedFlowRoots roots;
    private final DocumentRoutedExtractProcessor aggregation;
    public FileParseFlowExtractProcessor(FileParseToolFlowHostProcessor unit,FileParseUnroutedFlowRoots roots,DocumentRoutedExtractProcessor aggregation) {
        this.unit=Objects.requireNonNull(unit);this.roots=Objects.requireNonNull(roots);this.aggregation=Objects.requireNonNull(aggregation);
        var descriptor=unit.descriptor();
        if(!FileParseFlowHosts.isHost(FileParseStageCode.EXTRACT,descriptor.processorCode(),descriptor.processorVersion()))throw new IllegalArgumentException("FLOW_EXTRACTION_HOST_REQUIRED");
    }
    @Override public FileParseProcessorDescriptor descriptor() {return unit.descriptor();}
    @Override public long maximumInputBytes() {return unit.maximumInputBytes();}
    @Override public long maximumOutputBytes() {return unit.maximumOutputBytes();}
    @Override public FileParseProcessorResult execute(FileParseProcessorContext context) {
        if(context.stageCode()!=FileParseStageCode.EXTRACT)throw new IllegalArgumentException("FLOW_EXTRACTION_STAGE_REQUIRED");
        if(context.safeInputs().containsKey("_fileParseUnitId"))return unit.execute(context);
        return aggregation.execute(context,roots.plan(context));
    }
}
