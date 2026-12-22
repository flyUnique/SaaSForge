package io.saasforge.fileparsing.port;

import io.saasforge.fileparsing.core.stage.FileParseProcessorContext;
import io.saasforge.security.SecurityContext;

@FunctionalInterface
public interface FileParseAiExecutionContextResolver {

    SecurityContext resolve(FileParseProcessorContext context);
}
