package io.saasforge.fileparsing.port;

import io.saasforge.fileparsing.core.debug.FileParseDebugRecords.Revision;
import io.saasforge.fileparsing.core.debug.FileParseVerifiedDebugSource;
import io.saasforge.security.SecurityContext;

/** Dedicated Golden material, staged against an actual case; all publication joins its caller's transaction. */
public interface FileParseDebugFilePort {
    record Staged(Long caseId, Long revisionId, Long fileId, String fileCode, String digest, long sizeBytes) { }
    Staged reserveExpected(SecurityContext actor, Long caseId, Long revisionId, java.util.List<Long> sourceRequestIds, byte[] bytes, int maximumBytes);
    void uploadExpected(SecurityContext actor, Staged staged, byte[] bytes);
    /** Locks all actual files in ascending physical file ID order, then validates their exact native binding. */
    void lockAndComplete(SecurityContext actor, FileParseVerifiedDebugSource source, Staged expected);
    /** Metadata-only fence for actual source/Golden files, returning physical expected-file dependencies. */
    java.util.List<io.saasforge.fileparsing.core.debug.FileParseDebugRecords.Dependency> lockReferences(
            SecurityContext actor, java.util.List<FileParseVerifiedDebugSource> sources, java.util.List<Revision> revisions);
    void lockForRelease(SecurityContext actor, java.util.List<String> fileCodes);
    void discardExpected(SecurityContext actor, Staged staged);
    byte[] readExpected(SecurityContext actor, Revision revision, int maximumBytes);
}
