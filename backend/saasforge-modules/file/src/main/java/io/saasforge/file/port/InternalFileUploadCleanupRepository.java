package io.saasforge.file.port;

import io.saasforge.file.domain.FileAsset;
import java.time.Instant;
import java.util.List;

/** Cursor scan of incomplete remote uploads; finalized assets are never cleanup candidates. */
public interface InternalFileUploadCleanupRepository {
    List<FileAsset> findCandidates(Long tenantId, Long sourceAppId, Instant cutoff, Instant cursorExpiresAt, Long cursorId, int limit);
}
