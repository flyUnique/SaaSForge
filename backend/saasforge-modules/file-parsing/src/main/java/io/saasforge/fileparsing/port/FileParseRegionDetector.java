package io.saasforge.fileparsing.port;

import io.saasforge.fileparsing.core.region.FileParseRegion;

import java.util.List;

/** Registered server extension. Proposals carry no caller-provided artifact identity. */
public interface FileParseRegionDetector {
    String detectorCode();

    List<FileParseRegion> detect(FileParseRegionDetectionCommand command);
}
