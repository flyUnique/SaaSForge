package io.saasforge.fileparsing.port;

import io.saasforge.fileparsing.core.stage.FileParseProcessorContext;
import java.util.Map;

/** Supplies versioned dictionaries/reference configuration from the owning business module. */
public interface FileParseInitializationContributor {
    String code();
    Map<String, Object> snapshot(FileParseProcessorContext context);
}
