package io.saasforge.fileparsing.adapter.persistence.mybatis;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import io.saasforge.fileparsing.core.workspace.FileParseIssue;
import io.saasforge.fileparsing.port.FileParseIssueRepository;

import java.util.List;
import java.util.Objects;

public final class MybatisFileParseIssueRepository implements FileParseIssueRepository {

    private final FileParseIssueMapper mapper;
    private final FileParsingEntityConverter converter;

    public MybatisFileParseIssueRepository(FileParseIssueMapper mapper, FileParsingEntityConverter converter) {
        this.mapper = Objects.requireNonNull(mapper, "mapper must not be null");
        this.converter = Objects.requireNonNull(converter, "converter must not be null");
    }

    @Override
    public List<FileParseIssue> findLatestByRequestIds(Long tenantId, Long sourceAppId, List<Long> requestIds) {
        if (requestIds.isEmpty()) return List.of();
        return mapper.selectList(new QueryWrapper<FileParseIssueEntity>()
                        .select("DISTINCT ON (request_id) *")
                        .eq("tenant_id", FileParseWorkspaceRepositorySupport.requireId(tenantId, "tenantId"))
                        .eq("source_app_id", FileParseWorkspaceRepositorySupport.requireId(sourceAppId, "sourceAppId"))
                        .in("request_id", requestIds)
                        .orderByAsc("request_id").orderByDesc("raised_at", "issue_id"))
                .stream().map(converter::toIssue).toList();
    }

    @Override
    public void save(FileParseIssue issue) {
        mapper.insert(converter.toIssueEntity(issue));
    }

    @Override
    public List<FileParseIssue> findByRequestId(Long tenantId, Long sourceAppId, Long requestId) {
        return mapper.selectList(new QueryWrapper<FileParseIssueEntity>()
                        .eq("tenant_id", FileParseWorkspaceRepositorySupport.requireId(tenantId, "tenantId"))
                        .eq("source_app_id", FileParseWorkspaceRepositorySupport.requireId(sourceAppId, "sourceAppId"))
                        .eq("request_id", FileParseWorkspaceRepositorySupport.requireId(requestId, "requestId"))
                        .orderByAsc("raised_at", "issue_id"))
                .stream().map(converter::toIssue).toList();
    }
}
