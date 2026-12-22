package io.saasforge.fileparsing.port.tooldebug;

import io.saasforge.fileparsing.core.tooldebug.ToolDebugScope;
import io.saasforge.fileparsing.core.tooldebug.ToolDebugRecords.Artifact;
import io.saasforge.fileparsing.core.tooldebug.ToolDebugRecords.NativeCall;
import io.saasforge.fileparsing.core.tooldebug.ToolDebugRecords.Run;
import io.saasforge.fileparsing.core.tooldebug.ToolDebugRecords.Session;
import io.saasforge.fileparsing.core.tooldebug.ToolDebugRecords.Staging;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface ToolDebugRepository {
    void insertSession(Session session);
    Optional<Session> session(ToolDebugScope scope, Long id, boolean lock);
    void insertRun(Run run);
    Optional<Run> run(ToolDebugScope scope, Long id, boolean lock);
    Optional<Run> byKey(ToolDebugScope scope, Long sessionId, String key);
    boolean updateRun(Run before, Run after);
    void insertArtifact(Artifact artifact);
    Optional<Artifact> artifact(ToolDebugScope scope, Long id);
    Optional<Artifact> ownedArtifactByCode(ToolDebugScope scope, String fileCode);
    boolean hasArtifactConsumers(ToolDebugScope scope, Long artifactId);
    Optional<Artifact> sessionInput(ToolDebugScope scope, Long sessionId, String fileCode);
    List<Artifact> artifacts(ToolDebugScope scope, Long runId, int offset, int limit);
    void insertStaging(Staging staging);
    Optional<Staging> staging(ToolDebugScope scope, Long id, boolean lock);
    boolean updateStaging(Staging before, Staging after);
    List<Staging> stagedFiles(ToolDebugScope scope, Long sessionId, Long runId);
    Optional<Run> retentionRun(Long tenantId, Long appId, Long id);
    Optional<Staging> retentionStaging(Long tenantId, Long appId, Long id);
    Optional<Staging> stagingByFile(Long tenantId, Long appId, Long fileId);
    List<Staging> dueStaging(Long tenantId, Long appId, Instant now, Instant afterTime, Long afterId, int limit);
    List<Run> dueRuns(Long tenantId, Long appId, Instant now, Instant afterTime, Long afterId, int limit);
    List<Run> activeRuns(Long after, int limit);
    void associateNative(NativeCall call);
    List<NativeCall> nativeCalls(ToolDebugScope scope, Long runId);
    boolean hasUnresolvedNative(ToolDebugScope scope, Long runId);
    boolean hasUnresolvedNativeExcept(ToolDebugScope scope, Long runId, java.util.Set<String> knownCalls);
}
