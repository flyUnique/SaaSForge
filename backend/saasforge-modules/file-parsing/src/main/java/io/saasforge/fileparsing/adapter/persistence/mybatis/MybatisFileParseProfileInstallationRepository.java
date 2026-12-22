package io.saasforge.fileparsing.adapter.persistence.mybatis;

import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import io.saasforge.fileparsing.core.profile.FileParseProfile;
import io.saasforge.fileparsing.core.profile.FileParseProfileVersion;
import io.saasforge.fileparsing.port.FileParseProfileInstallationRepository;
import io.saasforge.fileparsing.port.FileParseProfilePublication;
import io.saasforge.fileparsing.port.FileParseProfileRepository;
import io.saasforge.security.PrincipalType;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import org.springframework.transaction.support.TransactionSynchronizationManager;

public final class MybatisFileParseProfileInstallationRepository implements FileParseProfileInstallationRepository {
    private final FileParseProfileMapper profiles;
    private final FileParseProfileVersionMapper versions;
    private final FileParsingEntityConverter converter;
    private final FileParseProfileRepository nativeRepository;

    public MybatisFileParseProfileInstallationRepository(FileParseProfileMapper profiles, FileParseProfileVersionMapper versions,
            FileParsingEntityConverter converter, FileParseProfileRepository nativeRepository) {
        this.profiles = Objects.requireNonNull(profiles); this.versions = Objects.requireNonNull(versions);
        this.converter = Objects.requireNonNull(converter); this.nativeRepository = Objects.requireNonNull(nativeRepository);
    }
    @Override public Optional<FileParseProfileRepository.StoredProfile> lockProfile(Long appId, String code) {
        writeTransaction();
        return Optional.ofNullable(profiles.selectOne(Wrappers.query(new FileParseProfileEntity())
                .eq("app_id", positive(appId)).eq("profile_code", text(code)).last("for update")))
                .map(row -> new FileParseProfileRepository.StoredProfile(converter.toProfile(row), row.rowVersionNo));
    }
    @Override public List<History> pageHistory(Long appId, Long profileId, String code, int offset, int limit, boolean lock) {
        if (offset < 0 || limit < 1 || limit > 100) throw new IllegalArgumentException("Invalid profile history page");
        if (lock) writeTransaction();
        var root = nativeRepository.findStoredProfile(positive(appId), text(code)).orElseThrow(MybatisFileParseProfileInstallationRepository::changed);
        if (!root.profile().profileId().equals(positive(profileId))) throw changed();
        var rows = versions.selectList(Wrappers.query(new FileParseProfileVersionEntity())
                .eq("app_id", positive(appId)).eq("profile_id", positive(profileId)).orderByAsc("version_no", "id")
                .last("limit " + limit + " offset " + offset + (lock ? " for update" : "")));
        return rows.stream().map(row -> {
            row.profileCode = text(code);
            return new History(new FileParseProfileRepository.HistoryVersion(converter.toProfileVersion(row), row.rowVersionNo,
                    row.updatedByType, row.updatedById, row.updatedAt, converter.toPublishedProfileSnapshot(row)), row.publishedDisplayName, row.publishedAt,
                    row.publishedByType, row.publishedById, row.publishedByRef);
        }).toList();
    }
    @Override public Optional<Publication> findPublication(Long appId, String code, Long versionId) {
        var root = nativeRepository.findStoredProfile(positive(appId), text(code));
        if (root.isEmpty()) return Optional.empty();
        var row = versions.selectOne(Wrappers.query(new FileParseProfileVersionEntity()).eq("app_id", appId)
                .eq("profile_id", root.get().profile().profileId()).eq("id", positive(versionId)));
        if (row == null || row.publishedAt == null || row.publishedDisplayName == null || row.publishedByType == null
                || !List.of("PUBLISHED", "RETIRED").contains(row.status)) return Optional.empty();
        row.profileCode = code;
        return Optional.of(new Publication(new FileParseProfileRepository.StoredVersion(converter.toProfileVersion(row), row.rowVersionNo),
                row.publishedDisplayName, new FileParseProfilePublication(appId, PrincipalType.valueOf(row.publishedByType), row.publishedById, row.publishedByRef), row.publishedAt, converter.toPublishedProfileSnapshot(row)));
    }
    @Override public void insertPublication(FileParseProfile profile, FileParseProfileVersion version, FileParseProfilePublication authority, Instant now) {
        writeTransaction(); requireAuthority(profile.appId(), authority, now);
        if (!Objects.equals(profile.profileId(), version.profileId()) || !profile.appId().equals(version.appId())
                || !profile.profileCode().equals(version.profileCode()) || version.status() != FileParseProfileVersion.Status.PUBLISHED) throw changed();
        positive(profile.profileId()); positive(version.profileVersionId());
        var existing = lockProfile(profile.appId(), profile.profileCode());
        if (existing.isEmpty()) {
            var root = converter.toEntity(profile);
            root.createdAt = now; root.updatedAt = now;
            root.createdByType = authority.actorType().name(); root.updatedByType = authority.actorType().name();
            root.createdById = authority.actorId(); root.updatedById = authority.actorId();
            root.createdByRef = authority.executionReference(); root.updatedByRef = authority.executionReference();
            profiles.insert(root);
        } else if (!existing.get().profile().profileId().equals(profile.profileId())) throw changed();
        var row = converter.toEntity(version);
        row.createdAt = now; row.updatedAt = now; row.publishedAt = now;
        row.createdByType = authority.actorType().name(); row.updatedByType = authority.actorType().name(); row.publishedByType = authority.actorType().name();
        row.createdById = authority.actorId(); row.updatedById = authority.actorId(); row.publishedById = authority.actorId();
        row.createdByRef = authority.executionReference(); row.updatedByRef = authority.executionReference(); row.publishedByRef = authority.executionReference();
        row.publishedDisplayName = profile.displayName();
        versions.insert(row);
    }
    @Override public boolean replaceProfile(FileParseProfileRepository.StoredProfile expected, FileParseProfile desired, FileParseProfilePublication authority, Instant now) {
        writeTransaction(); requireAuthority(desired.appId(), authority, now);
        if (!expected.profile().profileId().equals(desired.profileId()) || !expected.profile().appId().equals(desired.appId())
                || !expected.profile().profileCode().equals(desired.profileCode())) throw changed();
        return profiles.update(null, new UpdateWrapper<FileParseProfileEntity>().eq("app_id", positive(desired.appId()))
                .eq("id", positive(desired.profileId())).eq("profile_code", text(desired.profileCode())).eq("row_version_no", expected.rowVersionNo())
                .set("display_name", text(desired.displayName())).set("business_handler_code", text(desired.businessHandlerCode()))
                .set("current_version_id", desired.currentVersionId()).set("status", desired.status().name())
                .set("updated_at", now).set("updated_by_type", authority.actorType().name()).set("updated_by_id", authority.actorId())
                .set("updated_by_ref", authority.executionReference()).setSql("row_version_no = row_version_no + 1")) == 1;
    }
    @Override public boolean retirePublication(Long appId, Long profileId, Long versionId, long expectedCounter, FileParseProfilePublication authority, Instant now) {
        writeTransaction(); requireAuthority(appId, authority, now);
        return versions.update(null, new UpdateWrapper<FileParseProfileVersionEntity>().eq("app_id", positive(appId)).eq("profile_id", positive(profileId))
                .eq("id", positive(versionId)).eq("status", "PUBLISHED").eq("row_version_no", expectedCounter)
                .set("status", "RETIRED").set("updated_at", now).set("updated_by_type", authority.actorType().name()).set("updated_by_id", authority.actorId())
                .set("updated_by_ref", authority.executionReference()).setSql("row_version_no = row_version_no + 1")) == 1;
    }
    private static void requireAuthority(Long appId, FileParseProfilePublication authority, Instant now) {
        Objects.requireNonNull(authority); Objects.requireNonNull(now);
        if (!positive(appId).equals(authority.appId())) throw changed();
    }
    private static void writeTransaction() {
        if (!TransactionSynchronizationManager.isActualTransactionActive() || TransactionSynchronizationManager.isCurrentTransactionReadOnly()) throw changed();
    }
    private static Long positive(Long id) { if (id == null || id <= 0) throw changed(); return id; }
    private static String text(String value) { if (value == null || value.isBlank() || !value.equals(value.trim())) throw changed(); return value; }
    private static IllegalStateException changed() { return new IllegalStateException("FILE_PARSE_PROFILE_INSTALLATION_CONFLICT"); }
}
