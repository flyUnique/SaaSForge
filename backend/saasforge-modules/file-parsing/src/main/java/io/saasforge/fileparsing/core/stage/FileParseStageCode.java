package io.saasforge.fileparsing.core.stage;

import java.util.List;

public enum FileParseStageCode {
    INPUT_VALIDATE,
    PREPROCESS,
    INITIALIZE,
    PREPARSE,
    ROUTE,
    EXTRACT,
    CLEAN,
    NORMALIZE,
    MAP,
    AGGREGATE,
    BUSINESS_MATCH,
    BUSINESS_VALIDATE,
    BUILD_CANDIDATE;

    private static final List<FileParseStageCode> ORDERED = List.of(values());

    public static List<FileParseStageCode> orderedStages() {
        return ORDERED;
    }
}
