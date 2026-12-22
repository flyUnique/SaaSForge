package io.saasforge.fileparsing.port;

import io.saasforge.fileparsing.core.stage.FileParseInputInspection;

import java.util.Set;

public interface FileParseInputAdapter {

    String adapterCode();

    Set<String> supportedContentTypes();

    FileParseInputInspection inspect(String contentType, byte[] header);
}
