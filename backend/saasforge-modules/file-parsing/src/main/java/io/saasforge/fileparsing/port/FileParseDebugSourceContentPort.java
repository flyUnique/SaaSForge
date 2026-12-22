package io.saasforge.fileparsing.port;

import io.saasforge.fileparsing.core.debug.FileParseDebugRecords.Scope;
import io.saasforge.fileparsing.core.workspace.FileParseArtifact;
import java.util.Objects;

/** Debug reads retain the original File binding but carry the actual debug execution origin. */
public interface FileParseDebugSourceContentPort {
    record Read(Scope scope, Long debugRequester, String executionReference, FileParseArtifact artifact) {
        public Read {
            Objects.requireNonNull(scope); Objects.requireNonNull(artifact);
            if (debugRequester == null || debugRequester < 1 || executionReference == null || executionReference.isBlank()
                    || !scope.tenantId().equals(artifact.tenantId()) || !scope.sourceAppId().equals(artifact.sourceAppId()))
                throw new IllegalArgumentException("invalid debug file read origin");
        }
    }
    FileParseArtifactContent read(Read command);
    /** Metadata/binding/status only. No object download, suitable inside caller-owned file locks. */
    void requireAvailable(Read command);
}
