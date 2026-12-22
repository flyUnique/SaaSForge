package io.saasforge.fileparsing.port;

import tools.jackson.databind.JsonNode;
import io.saasforge.fileparsing.core.profile.FileParseProfile;
import io.saasforge.fileparsing.core.profile.FileParseProfileVersion;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

/** Exact App ownership and real native publication facts; all mutations require a write transaction. */
public interface FileParseProfileInstallationRepository {
    record History(FileParseProfileRepository.HistoryVersion stored, String publishedDisplayName,
            Instant publishedAt, String publishedByType, Long publishedById, String publishedByReference) { }
    record Publication(FileParseProfileRepository.StoredVersion stored, String displayName,
            FileParseProfilePublication authority, Instant publishedAt, JsonNode publishedSnapshot) {
        public Publication {
            java.util.Objects.requireNonNull(publishedSnapshot, "publishedSnapshot must not be null");
            publishedSnapshot = publishedSnapshot.deepCopy();
        }
        @Override public JsonNode publishedSnapshot() { return publishedSnapshot.deepCopy(); }
    }
    Optional<FileParseProfileRepository.StoredProfile> lockProfile(Long appId, String code);
    List<History> pageHistory(Long appId, Long profileId, String code, int offset, int limit, boolean lock);
    Optional<Publication> findPublication(Long appId, String code, Long versionId);
    void insertPublication(FileParseProfile profile, FileParseProfileVersion version, FileParseProfilePublication authority, Instant now);
    boolean replaceProfile(FileParseProfileRepository.StoredProfile expected, FileParseProfile desired,
            FileParseProfilePublication authority, Instant now);
    boolean retirePublication(Long appId, Long profileId, Long versionId, long expectedCounter, FileParseProfilePublication authority, Instant now);
}
