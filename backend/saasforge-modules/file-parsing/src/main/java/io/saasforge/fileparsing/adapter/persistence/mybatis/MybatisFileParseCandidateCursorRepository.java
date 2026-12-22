package io.saasforge.fileparsing.adapter.persistence.mybatis;

import io.saasforge.fileparsing.core.request.FileParseRequestStatus;
import io.saasforge.fileparsing.core.workspace.FileParseCandidateItemState;
import io.saasforge.fileparsing.port.FileParseCandidateCursorEntry;
import io.saasforge.fileparsing.port.FileParseCandidateCursorRepository;
import io.saasforge.fileparsing.port.FileParseCandidateSummaryPredicate;

import java.time.Instant;
import java.util.List;
import java.util.Objects;

public final class MybatisFileParseCandidateCursorRepository implements FileParseCandidateCursorRepository {

    private static final int MAX_LIMIT = 101;

    private final FileParseCandidateItemMapper mapper;
    private final FileParsingEntityConverter converter;

    public MybatisFileParseCandidateCursorRepository(
            FileParseCandidateItemMapper mapper,
            FileParsingEntityConverter converter
    ) {
        this.mapper = Objects.requireNonNull(mapper, "mapper must not be null");
        this.converter = Objects.requireNonNull(converter, "converter must not be null");
    }

    @Override
    public List<FileParseCandidateCursorEntry> findReadyAfter(
            Long tenantId,
            Long sourceAppId,
            String profileCode,
            String bizType,
            String bizId,
            FileParseCandidateSummaryPredicate summaryPredicate,
            Instant afterCreatedAt,
            Long afterCandidateItemId,
            int limit
    ) {
        if ((afterCreatedAt == null) != (afterCandidateItemId == null)) {
            throw new IllegalArgumentException("candidate cursor position must contain createdAt and id together");
        }
        if (limit < 1 || limit > MAX_LIMIT) {
            throw new IllegalArgumentException("candidate cursor limit must be between 1 and " + MAX_LIMIT);
        }
        return mapper.selectReadyAfter(
                        requireId(tenantId, "tenantId"),
                        requireId(sourceAppId, "sourceAppId"),
                        requireText(profileCode, "profileCode"),
                        requireText(bizType, "bizType"),
                        requireText(bizId, "bizId"),
                        Objects.requireNonNull(summaryPredicate, "summaryPredicate must not be null"),
                        afterCreatedAt,
                        afterCandidateItemId,
                        limit
                ).stream()
                .map(this::toEntry)
                .toList();
    }

    private FileParseCandidateCursorEntry toEntry(FileParseCandidateCursorRow row) {
        return new FileParseCandidateCursorEntry(
                row.requestId,
                row.candidateItemId,
                row.profileCode,
                row.bizType,
                row.bizId,
                row.inputFileCode,
                FileParseRequestStatus.valueOf(row.requestStatus),
                converter.readJsonMap(row.requestSafeSummary),
                FileParseCandidateItemState.valueOf(row.candidateState),
                row.candidateDigest,
                row.qualityScore,
                row.issueCount,
                row.blockingIssueCount,
                converter.readJsonMap(row.candidateSafeSummary),
                row.versionNo,
                row.createdAt,
                row.updatedAt
        );
    }

    private static Long requireId(Long value, String fieldName) {
        return Objects.requireNonNull(value, fieldName + " must not be null");
    }

    private static String requireText(String value, String fieldName) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(fieldName + " must not be blank");
        }
        return value.trim();
    }

}
