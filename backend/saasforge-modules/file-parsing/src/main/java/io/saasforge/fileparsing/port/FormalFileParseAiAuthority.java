package io.saasforge.fileparsing.port;

import io.saasforge.fileparsing.core.stage.FormalFileParseAiSource;

import java.time.Instant;

/** Final authority for the persisted formal group and its currently running execution. */
public interface FormalFileParseAiAuthority {
    Instant requireCurrent(FormalFileParseAiSource source);
}
