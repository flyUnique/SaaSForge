package io.saasforge.file.adapter.persistence.mybatis;

import io.saasforge.file.domain.FileAsset;
import io.saasforge.file.port.InternalFileUploadCleanupRepository;
import io.saasforge.security.ExecutionScope;
import java.time.Instant;
import java.util.List;
import java.util.Objects;

public class MybatisInternalFileUploadCleanupRepository implements InternalFileUploadCleanupRepository {
    private final FileAssetMapper mapper;
    private final FileEntityConverter converter = new FileEntityConverter();
    public MybatisInternalFileUploadCleanupRepository(FileAssetMapper mapper) { this.mapper = Objects.requireNonNull(mapper); }
    public List<FileAsset> findCandidates(Long tenantId, Long sourceAppId, Instant cutoff, Instant cursorExpiresAt, Long cursorId, int limit) {
        ExecutionScope.APP.validate(tenantId, sourceAppId);
        Objects.requireNonNull(cutoff);
        if (limit < 1) throw new IllegalArgumentException("Positive cleanup limit required");
        return mapper.findIncompleteUploads(tenantId, sourceAppId, cutoff, cursorExpiresAt, cursorId, limit).stream().map(converter::toAssetDomain).toList();
    }
}
