package io.saasforge.fileparsing.port;

import io.saasforge.fileparsing.core.workspace.FileParseGroup;
import io.saasforge.fileparsing.core.workspace.FileParseGroupItem;

import java.util.List;
import java.util.Optional;

public interface FileParseGroupRepository {

    void save(FileParseGroup group);

    default Optional<FileParseGroup> findById(Long tenantId, Long sourceAppId, Long requestId, Long groupId) {
        throw new UnsupportedOperationException("exact group metadata unavailable");
    }
    default List<FileParseGroupItem> findItemsByGroup(Long tenantId, Long sourceAppId, Long requestId, Long groupId, int maximum) {
        throw new UnsupportedOperationException("bounded group metadata unavailable");
    }
    default boolean containsPage(Long tenantId, Long sourceAppId, Long requestId, Long groupId, Long artifactId) {
        throw new UnsupportedOperationException("exact group page unavailable");
    }

    List<FileParseGroup> findByRequestId(Long tenantId, Long sourceAppId, Long requestId);

    List<FileParseGroup> findByRequestIds(Long tenantId, Long sourceAppId, List<Long> requestIds);

    Optional<FileParseGroup> findByGroupCode(Long tenantId, Long sourceAppId, Long requestId, String groupCode);

    List<FileParseGroupItem> findItemsByRequestId(Long tenantId, Long sourceAppId, Long requestId);

    boolean compareAndUpdate(FileParseGroup group, long expectedVersionNo);

    void replaceGroupItems(Long tenantId, Long sourceAppId, Long requestId, Long groupId, List<FileParseGroupItem> items);
}
