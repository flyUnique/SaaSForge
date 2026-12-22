package io.saasforge.fileparsing.port;

import tools.jackson.databind.JsonNode;
import io.saasforge.fileparsing.core.profile.FileParseProfile;
import io.saasforge.fileparsing.core.profile.FileParseProfileVersion;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface FileParseProfileRepository {
    /** Native row audit facts, not reconstructed from the profile head or publication log. */
    record HistoryVersion(FileParseProfileVersion version, long rowVersionNo, String updatedByType, Long updatedById,
            Instant updatedAt, JsonNode publishedSnapshot) {
        public HistoryVersion {
            publishedSnapshot = publishedSnapshot == null ? null : publishedSnapshot.deepCopy();
        }
        @Override public JsonNode publishedSnapshot() {
            return publishedSnapshot == null ? null : publishedSnapshot.deepCopy();
        }
    }
    List<HistoryVersion> pageHistory(Long appId, Long profileId, String profileCode, int offset, int limit);
    long countHistory(Long appId, Long profileId);
    Optional<HistoryVersion> findHistoryVersion(Long appId, Long profileId, String profileCode, Long versionId);


    record StoredProfile(FileParseProfile profile, long rowVersionNo) {

        public StoredProfile {
            if (profile == null) {
                throw new IllegalArgumentException("profile must not be null");
            }
            if (rowVersionNo < 0) {
                throw new IllegalArgumentException("rowVersionNo must not be negative");
            }
        }
    }

    record StoredVersion(FileParseProfileVersion version, long rowVersionNo) {

        public StoredVersion {
            if (version == null) {
                throw new IllegalArgumentException("version must not be null");
            }
            if (rowVersionNo < 0) {
                throw new IllegalArgumentException("rowVersionNo must not be negative");
            }
        }
    }

    Optional<FileParseProfile> findProfile(Long appId, String profileCode);

    Optional<FileParseProfileVersion> findCurrentPublishedVersion(Long appId, String profileCode);

    Optional<FileParseProfileVersion> findVersion(Long appId, String profileCode, int versionNo);

    Optional<FileParseProfileVersion> findVersionById(Long appId, Long profileVersionId);

    FileParseProfileVersion savePublishedSnapshot(
            FileParseProfile profile,
            FileParseProfileVersion version,
            FileParseProfilePublication publication,
            Instant now
    );

    List<StoredProfile> listStoredProfiles(Long appId);

    Optional<StoredProfile> findStoredProfile(Long appId, String profileCode);

    List<StoredVersion> listStoredVersions(Long appId, Long profileId, String profileCode);

    Optional<StoredVersion> findDraftVersion(Long appId, Long profileId, String profileCode);

    StoredVersion insertDraftProfile(
            FileParseProfile profile,
            FileParseProfileVersion version,
            Long actorUserId,
            Instant now
    );

    StoredVersion insertDraftVersion(
            FileParseProfileVersion version,
            Long actorUserId,
            Instant now
    );

    boolean updateDraftVersion(
            FileParseProfileVersion version,
            long expectedRowVersionNo,
            Long actorUserId,
            Instant now
    );

    boolean publishDraftVersion(
            FileParseProfile profile,
            FileParseProfileVersion version,
            long expectedVersionRowVersionNo,
            Long actorUserId,
            Instant now
    );

    boolean updateProfileStatus(
            Long appId,
            String profileCode,
            FileParseProfile.Status status,
            long expectedProfileRowVersionNo,
            Long actorUserId,
            Instant now
    );
}
