package io.saasforge.fileparsing.port;

import io.saasforge.fileparsing.core.debug.FileParseDebugRecords.Scope;
import io.saasforge.retention.core.RetentionCandidate;
import io.saasforge.retention.core.RetentionCursor;
import java.time.Instant;
import java.util.List;

/** Scoped technical retention facts. Immutable Case/revision/action history is never deleted. */
public interface FileParseDebugRetentionRepository {
    record Closure(List<Long> sourceIds, List<Long> caseIds, List<Long> runIds, List<String> fileCodes) { }
    List<RetentionCandidate> candidates(Scope scope, boolean expected, Instant now, RetentionCursor cursor, int limit);
    Closure closure(Scope scope, List<Long> runIds, List<Long> revisionIds);
    List<Long> fileIds(Scope scope, List<String> fileCodes);
    boolean runDue(Scope scope, Long runId, Instant now);
    boolean hasActiveDescendants(Scope scope, Long runId, Instant now);
    boolean revisionDue(Scope scope, Long revisionId, Instant now);
    boolean released(Scope scope, Long runId);
    void markReleased(Scope scope, Long runId, Long cleanupJobId, Instant now);
}
