package io.saasforge.fileparsing.port;

import java.util.List;
import java.util.Optional;

public interface FileParseResultRepository {

    void save(FileParseResultSnapshot result);

    Optional<FileParseResultSnapshot> findByRequestId(Long tenantId, Long sourceAppId, Long requestId);

    List<FileParseResultSnapshot> findByRequestIds(
            Long tenantId,
            Long sourceAppId,
            List<Long> requestIds
    );
}
