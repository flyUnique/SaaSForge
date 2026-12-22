package io.saasforge.fileparsing.application.profile;

import io.saasforge.fileparsing.core.profile.FileParseProfile;
import io.saasforge.fileparsing.core.business.FileParseSummaryColumn;
import io.saasforge.fileparsing.port.FileParseProfileRepository;

import java.util.Objects;
import java.util.List;

public record FileParseProfileSummaryView(
        Long profileId,
        String profileCode,
        String displayName,
        String businessHandlerCode,
        Long currentVersionId,
        FileParseProfile.Status status,
        long rowVersionNo,
        List<FileParseSummaryColumn> summaryColumns
) {

    public FileParseProfileSummaryView(Long profileId, String profileCode, String displayName,
            String businessHandlerCode, Long currentVersionId, FileParseProfile.Status status, long rowVersionNo) {
        this(profileId, profileCode, displayName, businessHandlerCode, currentVersionId, status, rowVersionNo, List.of());
    }

    public FileParseProfileSummaryView {
        summaryColumns = List.copyOf(Objects.requireNonNull(summaryColumns, "summaryColumns must not be null"));
        profileId = Objects.requireNonNull(profileId, "profileId must not be null");
        profileCode = requireText(profileCode, "profileCode");
        displayName = requireText(displayName, "displayName");
        businessHandlerCode = requireText(businessHandlerCode, "businessHandlerCode");
        status = Objects.requireNonNull(status, "status must not be null");
        if (rowVersionNo < 0) {
            throw new IllegalArgumentException("rowVersionNo must not be negative");
        }
    }

    static FileParseProfileSummaryView from(FileParseProfileRepository.StoredProfile stored) {
        return from(stored, List.of());
    }

    static FileParseProfileSummaryView from(FileParseProfileRepository.StoredProfile stored,
            List<FileParseSummaryColumn> summaryColumns) {
        FileParseProfile profile = stored.profile();
        return new FileParseProfileSummaryView(
                profile.profileId(),
                profile.profileCode(),
                profile.displayName(),
                profile.businessHandlerCode(),
                profile.currentVersionId(),
                profile.status(),
                stored.rowVersionNo(),
                summaryColumns
        );
    }

    private static String requireText(String value, String fieldName) {
        if (value == null || value.isBlank() || !value.equals(value.trim())) {
            throw new IllegalArgumentException(fieldName + " must not be blank or untrimmed");
        }
        return value;
    }
}
