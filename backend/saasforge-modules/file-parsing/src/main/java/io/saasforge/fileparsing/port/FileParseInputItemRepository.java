package io.saasforge.fileparsing.port;

import io.saasforge.fileparsing.core.workspace.FileParseInputItem;

import java.util.List;

public interface FileParseInputItemRepository {

    void save(FileParseInputItem item);

    List<FileParseInputItem> findByRequestId(Long tenantId, Long sourceAppId, Long requestId);

    List<FileParseInputItem> findByRequestIds(Long tenantId, Long sourceAppId, List<Long> requestIds);
}
