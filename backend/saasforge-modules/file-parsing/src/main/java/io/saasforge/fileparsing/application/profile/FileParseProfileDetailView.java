package io.saasforge.fileparsing.application.profile;

import io.saasforge.fileparsing.core.profile.FileParseProfile;
import io.saasforge.fileparsing.core.profile.FileParseProfileVersion;
import io.saasforge.fileparsing.port.FileParseProfileRepository;

import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

public record FileParseProfileDetailView(
        Long profileId,
        String profileCode,
        String displayName,
        String businessHandlerCode,
        Long currentVersionId,
        FileParseProfile.Status status,
        long rowVersionNo,
        Optional<FileParseProfileVersionView> currentVersion,
        Optional<FileParseProfileVersionView> draftVersion,
        List<FileParseProfileVersionView> versions
) {

    public FileParseProfileDetailView {
        profileId = Objects.requireNonNull(profileId, "profileId must not be null");
        profileCode = requireText(profileCode, "profileCode");
        displayName = requireText(displayName, "displayName");
        businessHandlerCode = requireText(businessHandlerCode, "businessHandlerCode");
        status = Objects.requireNonNull(status, "status must not be null");
        if (rowVersionNo < 0) {
            throw new IllegalArgumentException("rowVersionNo must not be negative");
        }
        currentVersion = currentVersion == null ? Optional.empty() : currentVersion;
        draftVersion = draftVersion == null ? Optional.empty() : draftVersion;
        versions = versions == null ? List.of() : List.copyOf(versions);
    }

    static FileParseProfileDetailView from(
            FileParseProfileRepository.StoredProfile storedProfile,
            List<FileParseProfileRepository.StoredVersion> storedVersions
    ) {
        FileParseProfile profile = storedProfile.profile();
        List<FileParseProfileVersionView> versionViews = storedVersions.stream()
                .map(FileParseProfileVersionView::from)
                .sorted(Comparator.comparingInt(FileParseProfileVersionView::versionNo))
                .toList();
        Optional<FileParseProfileVersionView> current = versionViews.stream()
                .filter(version -> Objects.equals(version.profileVersionId(), profile.currentVersionId()))
                .findFirst();
        Optional<FileParseProfileVersionView> draft = versionViews.stream()
                .filter(version -> version.status() == FileParseProfileVersion.Status.DRAFT)
                .findFirst();
        return new FileParseProfileDetailView(
                profile.profileId(),
                profile.profileCode(),
                profile.displayName(),
                profile.businessHandlerCode(),
                profile.currentVersionId(),
                profile.status(),
                storedProfile.rowVersionNo(),
                current,
                draft,
                versionViews
        );
    }

    private static String requireText(String value, String fieldName) {
        if (value == null || value.isBlank() || !value.equals(value.trim())) {
            throw new IllegalArgumentException(fieldName + " must not be blank or untrimmed");
        }
        return value;
    }
}
