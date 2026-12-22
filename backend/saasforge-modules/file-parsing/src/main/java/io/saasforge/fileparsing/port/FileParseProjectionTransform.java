package io.saasforge.fileparsing.port;

import io.saasforge.fileparsing.core.transform.FileParseProjectionDescriptor;
import io.saasforge.fileparsing.core.transform.FileParseProjectionInput;
import io.saasforge.fileparsing.core.transform.FileParseTransformEngine;

/**
 * Trusted, server-installed Java extension, never an untrusted-code sandbox. Implementations must be pure
 * and deterministic. No workspace, identity writer, clock, repository or external client is supplied.
 * Source pointers address the single input for CLEAN/MAP, or /index/... for AGGREGATE.
 */
public interface FileParseProjectionTransform {
    FileParseProjectionDescriptor descriptor();
    FileParseTransformEngine.Result execute(FileParseProjectionInput input);
}
