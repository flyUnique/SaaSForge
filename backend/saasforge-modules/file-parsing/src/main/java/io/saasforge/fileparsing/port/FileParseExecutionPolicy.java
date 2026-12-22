package io.saasforge.fileparsing.port;

import io.saasforge.fileparsing.core.stage.FileParseExecutionPlan;
import io.saasforge.fileparsing.core.stage.FileParseProcessorContext;

public interface FileParseExecutionPolicy {

    String policyCode();

    /** Pure contract inspection: no runtime request, external IO, processor invocation or side effects. */
    java.util.Set<io.saasforge.fileparsing.core.stage.FileParseExecutionTarget> targetsForDefinition(
            io.saasforge.fileparsing.core.stage.FileParseDefinitionRoutingContext definition);

    FileParseExecutionPlan resolve(FileParseProcessorContext context);
}
