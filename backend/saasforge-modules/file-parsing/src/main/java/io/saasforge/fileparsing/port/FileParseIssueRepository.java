package io.saasforge.fileparsing.port;

import io.saasforge.fileparsing.core.workspace.FileParseIssue;

import java.util.List;

public interface FileParseIssueRepository {

    List<FileParseIssue> findLatestByRequestIds(Long tenantId, Long sourceAppId, List<Long> requestIds);

    void save(FileParseIssue issue);

    List<FileParseIssue> findByRequestId(Long tenantId, Long sourceAppId, Long requestId);
}
