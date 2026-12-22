package io.saasforge.fileparsing.adapter.persistence.mybatis;

import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import io.saasforge.cache.adapter.metadata.NativeMetadataContentCache;
import io.saasforge.cache.core.CacheDataScope;
import io.saasforge.common.id.MybatisPlusIdGenerator;
import io.saasforge.fileparsing.core.profile.FileParseProfile;
import io.saasforge.fileparsing.core.profile.FileParseProfileVersion;
import io.saasforge.fileparsing.port.FileParseProfilePublication;
import io.saasforge.fileparsing.port.FileParseProfileRepository;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

public final class MybatisFileParseProfileRepository implements FileParseProfileRepository {
    @Override public List<HistoryVersion> pageHistory(Long appId, Long profileId, String profileCode, int offset, int limit) {
        if (offset < 0 || limit < 1 || limit > 100) throw new IllegalArgumentException("Invalid history page");
        return versionMapper.selectList(historyQuery(appId, profileId)
                .orderByDesc(FileParseProfileVersionEntity::getVersionNo, FileParseProfileVersionEntity::getId)
                .last("limit " + limit + " offset " + offset)).stream().map(row -> historyVersion(row, profileCode)).toList();
    }
    @Override public long countHistory(Long appId, Long profileId) {
        return versionMapper.selectCount(historyQuery(appId, profileId));
    }
    @Override public Optional<HistoryVersion> findHistoryVersion(Long appId, Long profileId, String profileCode, Long versionId) {
        return Optional.ofNullable(versionMapper.selectOne(historyQuery(appId, profileId)
                .eq(FileParseProfileVersionEntity::getId, requireId(versionId, "versionId")))).map(row -> historyVersion(row, profileCode));
    }
    private com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<FileParseProfileVersionEntity> historyQuery(Long appId, Long profileId) {
        return Wrappers.lambdaQuery(FileParseProfileVersionEntity.class)
                .eq(FileParseProfileVersionEntity::getAppId, requireId(appId, "appId"))
                .eq(FileParseProfileVersionEntity::getProfileId, requireId(profileId, "profileId"));
    }
    private HistoryVersion historyVersion(FileParseProfileVersionEntity row, String profileCode) {
        row.profileCode = requireText(profileCode, "profileCode");
        return new HistoryVersion(converter.toProfileVersion(row), row.rowVersionNo, row.updatedByType, row.updatedById,
                row.updatedAt, converter.toPublishedProfileSnapshot(row));
    }


    private static final String JSONB_HANDLER =
            "typeHandler=io.saasforge.common.persistence.mybatis.JsonbStringTypeHandler";

    private final FileParseProfileMapper profileMapper;
    private final FileParseProfileVersionMapper versionMapper;
    private final FileParsingEntityConverter converter;
    private final NativeMetadataContentCache contentCache;

    public MybatisFileParseProfileRepository(
            FileParseProfileMapper profileMapper,
            FileParseProfileVersionMapper versionMapper,
            FileParsingEntityConverter converter
    ) {
        this(profileMapper, versionMapper, converter, null);
    }

    public MybatisFileParseProfileRepository(FileParseProfileMapper profileMapper, FileParseProfileVersionMapper versionMapper,
            FileParsingEntityConverter converter, NativeMetadataContentCache contentCache) {
        this.profileMapper = Objects.requireNonNull(profileMapper, "profileMapper must not be null");
        this.versionMapper = Objects.requireNonNull(versionMapper, "versionMapper must not be null");
        this.converter = Objects.requireNonNull(converter, "converter must not be null");
        this.contentCache = contentCache;
    }

    private FileParseProfileEntity selectProfile(com.baomidou.mybatisplus.core.conditions.Wrapper<FileParseProfileEntity> selector) {
        return profileMapper.selectRuntimeRow(selector);
    }

    private FileParseProfileVersionEntity readVersion(Long appId, java.util.function.Supplier<QueryWrapper<FileParseProfileVersionEntity>> selector) {
        return contentCache == null ? versionMapper.selectRuntimeRow(selector.get())
                : contentCache.read(FileParseProfileContent.DEFINITION, CacheDataScope.app(appId),
                        () -> versionMapper.selectRuntimeRow(selector.get()),
                        () -> versionMapper.selectRuntimeRow(selector.get().select(FileParseProfileVersionEntity.class,
                                field -> !FileParseProfileContent.DEFINITION.columns().contains(field.getColumn()))),
                        versionMapper::selectExactContent);
    }

    @Override
    public Optional<FileParseProfile> findProfile(Long appId, String profileCode) {
        return Optional.ofNullable(selectProfile(
                Wrappers.lambdaQuery(FileParseProfileEntity.class)
                        .eq(FileParseProfileEntity::getAppId, requireId(appId, "appId"))
                        .eq(FileParseProfileEntity::getProfileCode, requireText(profileCode, "profileCode"))
        )).map(converter::toProfile);
    }

    @Override
    public Optional<FileParseProfileVersion> findCurrentPublishedVersion(Long appId, String profileCode) {
        Long requiredAppId = requireId(appId, "appId");
        String requiredProfileCode = requireText(profileCode, "profileCode");
        FileParseProfileEntity profile = selectProfile(
                Wrappers.query(new FileParseProfileEntity())
                        .eq("app_id", requiredAppId)
                        .eq("profile_code", requiredProfileCode)
                        .eq("status", FileParseProfile.Status.ACTIVE.name())
        );
        if (profile == null || profile.currentVersionId == null) {
            return Optional.empty();
        }
        FileParseProfileVersionEntity version = readVersion(requiredAppId, () ->
                Wrappers.query(new FileParseProfileVersionEntity())
                        .eq("app_id", requiredAppId)
                        .eq("profile_id", profile.getId())
                        .eq("id", profile.currentVersionId)
                        .eq("status", FileParseProfileVersion.Status.PUBLISHED.name())
        );
        if (version != null) {
            version.profileCode = requiredProfileCode;
        }
        return Optional.ofNullable(version).map(converter::toProfileVersion);
    }

    @Override
    public Optional<FileParseProfileVersion> findVersion(Long appId, String profileCode, int versionNo) {
        FileParseProfileEntity profile = selectProfile(
                Wrappers.lambdaQuery(FileParseProfileEntity.class)
                        .eq(FileParseProfileEntity::getAppId, requireId(appId, "appId"))
                        .eq(FileParseProfileEntity::getProfileCode, requireText(profileCode, "profileCode"))
        );
        if (profile == null) {
            return Optional.empty();
        }
        FileParseProfileVersionEntity version = readVersion(appId, () ->
                Wrappers.<FileParseProfileVersionEntity>query().eq("app_id", appId)
                        .eq("profile_id", profile.getId()).eq("version_no", versionNo)
        );
        if (version != null) {
            version.profileCode = profileCode;
        }
        return Optional.ofNullable(version).map(converter::toProfileVersion);
    }

    @Override
    public Optional<FileParseProfileVersion> findVersionById(Long appId, Long profileVersionId) {
        Long requiredAppId = requireId(appId, "appId");
        Long requiredProfileVersionId = requireId(profileVersionId, "profileVersionId");
        FileParseProfileVersionEntity version = readVersion(requiredAppId, () ->
                Wrappers.query(new FileParseProfileVersionEntity())
                        .eq("app_id", requiredAppId)
                        .eq("id", requiredProfileVersionId)
        );
        if (version == null) {
            return Optional.empty();
        }
        FileParseProfileEntity profile = selectProfile(
                Wrappers.query(new FileParseProfileEntity())
                        .eq("app_id", requiredAppId)
                        .eq("id", version.getProfileId())
        );
        if (profile == null) {
            return Optional.empty();
        }
        version.profileCode = profile.profileCode;
        return Optional.of(converter.toProfileVersion(version));
    }

    @Override
    public FileParseProfileVersion savePublishedSnapshot(
            FileParseProfile profile,
            FileParseProfileVersion version,
            FileParseProfilePublication publication,
            Instant now
    ) {
        Objects.requireNonNull(profile, "profile must not be null");
        Objects.requireNonNull(version, "version must not be null");
        Objects.requireNonNull(publication, "publication must not be null");
        requireInstant(now);
        if (!profile.appId().equals(publication.appId()) || !version.appId().equals(publication.appId())) {
            throw new IllegalArgumentException("publication App must match profile and version App");
        }
        FileParseProfile storedProfile = profile.profileId() == null
                ? profile.withProfileId(MybatisPlusIdGenerator.nextId())
                : profile;
        FileParseProfileVersion storedVersion = version.profileVersionId() == null
                ? version.withProfileId(storedProfile.profileId()).withProfileVersionId(MybatisPlusIdGenerator.nextId())
                : version.withProfileId(storedProfile.profileId());
        FileParseProfile currentProfile = storedProfile.withCurrentVersion(storedVersion.profileVersionId());
        if (profile.profileId() == null) {
            FileParseProfileEntity row = converter.toEntity(currentProfile);
            row.createdAt = now;
            row.createdByType = publication.actorType().name();
            row.createdById = publication.actorId();
            row.createdByRef = publication.executionReference();
            row.updatedAt = now;
            row.updatedByType = publication.actorType().name();
            row.updatedById = publication.actorId();
            row.updatedByRef = publication.executionReference();
            profileMapper.insert(row);
        } else {
            var locked = selectProfile(Wrappers.query(new FileParseProfileEntity())
                    .eq("id", currentProfile.profileId()).eq("app_id", currentProfile.appId())
                    .eq("profile_code", currentProfile.profileCode()).last("for update"));
            if (locked == null || !Objects.equals(locked.currentVersionId, storedProfile.currentVersionId())
                    || !locked.businessHandlerCode.equals(storedProfile.businessHandlerCode())) {
                throw new IllegalStateException("FILE_PARSE_PROFILE_PUBLICATION_CONFLICT");
            }
            int changed = profileMapper.update(null, new UpdateWrapper<FileParseProfileEntity>()
                    .set("display_name", currentProfile.displayName())
                    .set("current_version_id", storedVersion.profileVersionId())
                    .set("status", currentProfile.status().name())
                    .set("updated_at", now)
                    .set("updated_by_type", publication.actorType().name())
                    .set("updated_by_id", publication.actorId())
                    .set("updated_by_ref", publication.executionReference())
                    .setSql("row_version_no = row_version_no + 1")
                    .eq("id", currentProfile.profileId())
                    .eq("app_id", currentProfile.appId())
                    .eq("profile_code", currentProfile.profileCode())
                    .eq("row_version_no", locked.rowVersionNo));
            if (changed != 1) throw new IllegalStateException("FILE_PARSE_PROFILE_PUBLICATION_CONFLICT");
        }
        FileParseProfileVersionEntity row = converter.toEntity(storedVersion);
        row.createdAt = now;
        row.createdByType = publication.actorType().name();
        row.createdById = publication.actorId();
        row.createdByRef = publication.executionReference();
        row.updatedAt = now;
        row.updatedByType = publication.actorType().name();
        row.updatedById = publication.actorId();
        row.updatedByRef = publication.executionReference();
        row.publishedAt = now;
        row.publishedDisplayName = storedProfile.displayName();
        row.publishedByType = publication.actorType().name();
        row.publishedById = publication.actorId();
        row.publishedByRef = publication.executionReference();
        versionMapper.insert(row);
        return storedVersion;
    }

    @Override
    public List<StoredProfile> listStoredProfiles(Long appId) {
        return profileMapper.selectList(Wrappers.lambdaQuery(FileParseProfileEntity.class)
                        .eq(FileParseProfileEntity::getAppId, requireId(appId, "appId"))
                        .orderByAsc(FileParseProfileEntity::getProfileCode))
                .stream()
                .map(this::storedProfile)
                .toList();
    }

    @Override
    public Optional<StoredProfile> findStoredProfile(Long appId, String profileCode) {
        return Optional.ofNullable(selectProfile(
                Wrappers.lambdaQuery(FileParseProfileEntity.class)
                        .eq(FileParseProfileEntity::getAppId, requireId(appId, "appId"))
                        .eq(FileParseProfileEntity::getProfileCode, requireText(profileCode, "profileCode"))
        )).map(this::storedProfile);
    }

    @Override
    public List<StoredVersion> listStoredVersions(Long appId, Long profileId, String profileCode) {
        Long requiredAppId = requireId(appId, "appId");
        Long requiredProfileId = requireId(profileId, "profileId");
        String requiredProfileCode = requireText(profileCode, "profileCode");
        return versionMapper.selectList(Wrappers.lambdaQuery(FileParseProfileVersionEntity.class)
                        .eq(FileParseProfileVersionEntity::getAppId, requiredAppId)
                        .eq(FileParseProfileVersionEntity::getProfileId, requiredProfileId)
                        .orderByAsc(FileParseProfileVersionEntity::getVersionNo))
                .stream()
                .peek(version -> version.profileCode = requiredProfileCode)
                .map(this::storedVersion)
                .toList();
    }

    @Override
    public Optional<StoredVersion> findDraftVersion(Long appId, Long profileId, String profileCode) {
        Long requiredAppId = requireId(appId, "appId");
        Long requiredProfileId = requireId(profileId, "profileId");
        String requiredProfileCode = requireText(profileCode, "profileCode");
        FileParseProfileVersionEntity version = versionMapper.selectOne(
                Wrappers.lambdaQuery(FileParseProfileVersionEntity.class)
                        .eq(FileParseProfileVersionEntity::getAppId, requiredAppId)
                        .eq(FileParseProfileVersionEntity::getProfileId, requiredProfileId)
                        .eq(FileParseProfileVersionEntity::getStatus, FileParseProfileVersion.Status.DRAFT.name())
        );
        if (version != null) {
            version.profileCode = requiredProfileCode;
        }
        return Optional.ofNullable(version).map(this::storedVersion);
    }

    @Override
    public StoredVersion insertDraftProfile(
            FileParseProfile profile,
            FileParseProfileVersion version,
            Long actorUserId,
            Instant now
    ) {
        FileParseProfile storedProfile = profile.profileId() == null
                ? profile.withProfileId(MybatisPlusIdGenerator.nextId())
                : profile;
        FileParseProfileVersion storedVersion = version.profileVersionId() == null
                ? version.withProfileId(storedProfile.profileId()).withProfileVersionId(MybatisPlusIdGenerator.nextId())
                : version.withProfileId(storedProfile.profileId());
        profileMapper.insert(draftProfileEntity(storedProfile, actorUserId, now));
        versionMapper.insert(draftVersionEntity(storedVersion, actorUserId, now));
        return new StoredVersion(storedVersion, 0L);
    }

    @Override
    public StoredVersion insertDraftVersion(
            FileParseProfileVersion version,
            Long actorUserId,
            Instant now
    ) {
        FileParseProfileVersion storedVersion = version.profileVersionId() == null
                ? version.withProfileVersionId(MybatisPlusIdGenerator.nextId())
                : version;
        versionMapper.insert(draftVersionEntity(storedVersion, actorUserId, now));
        return new StoredVersion(storedVersion, 0L);
    }

    @Override
    public boolean updateDraftVersion(
            FileParseProfileVersion version,
            long expectedRowVersionNo,
            Long actorUserId,
            Instant now
    ) {
        requireNonNegative(expectedRowVersionNo, "expectedRowVersionNo");
        FileParseProfileVersionEntity entity = converter.toEntity(version);
        return versionMapper.update(null, new UpdateWrapper<FileParseProfileVersionEntity>()
                .set("business_handler_code", requireText(version.businessHandlerCode(), "businessHandlerCode"))
                .set("input_policy", entity.inputPolicy, JSONB_HANDLER)
                .set("stage_config", entity.stageConfig, JSONB_HANDLER)
                .set("output_schema", entity.outputSchema, JSONB_HANDLER)
                .set("quality_policy", entity.qualityPolicy, JSONB_HANDLER)
                .set("review_policy", entity.reviewPolicy, JSONB_HANDLER)
                .set("retention_policy", entity.retentionPolicy, JSONB_HANDLER)
                .set("content_hash", version.contentHash())
                .set("updated_at", requireInstant(now))
                .set("updated_by_type", actorType(actorUserId))
                .set("updated_by_id", actorUserId)
                .set("updated_by_ref", null)
                .setSql("row_version_no = row_version_no + 1")
                .eq("id", requireId(version.profileVersionId(), "profileVersionId"))
                .eq("app_id", requireId(version.appId(), "appId"))
                .eq("profile_id", requireId(version.profileId(), "profileId"))
                .eq("status", FileParseProfileVersion.Status.DRAFT.name())
                .eq("row_version_no", expectedRowVersionNo)) == 1;
    }

    @Override
    public boolean publishDraftVersion(
            FileParseProfile profile,
            FileParseProfileVersion version,
            long expectedVersionRowVersionNo,
            Long actorUserId,
            Instant now
    ) {
        requireNonNegative(expectedVersionRowVersionNo, "expectedVersionRowVersionNo");
        Instant timestamp = requireInstant(now);
        var lockedProfile = selectProfile(Wrappers.query(new FileParseProfileEntity())
                .eq("app_id", requireId(profile.appId(), "appId"))
                .eq("id", requireId(profile.profileId(), "profileId"))
                .eq("profile_code", requireText(profile.profileCode(), "profileCode")).last("for update"));
        if (lockedProfile == null || !profile.equals(converter.toProfile(lockedProfile))) return false;
        FileParseProfileVersionEntity entity = converter.toEntity(version);
        int updatedVersion = versionMapper.update(null, new UpdateWrapper<FileParseProfileVersionEntity>()
                .set("status", FileParseProfileVersion.Status.PUBLISHED.name())
                .set("business_handler_code", requireText(version.businessHandlerCode(), "businessHandlerCode"))
                .set("input_policy", entity.inputPolicy, JSONB_HANDLER)
                .set("stage_config", entity.stageConfig, JSONB_HANDLER)
                .set("output_schema", entity.outputSchema, JSONB_HANDLER)
                .set("quality_policy", entity.qualityPolicy, JSONB_HANDLER)
                .set("review_policy", entity.reviewPolicy, JSONB_HANDLER)
                .set("retention_policy", entity.retentionPolicy, JSONB_HANDLER)
                .set("content_hash", version.contentHash())
                .set("updated_at", timestamp)
                .set("updated_by_type", actorType(actorUserId))
                .set("updated_by_id", actorUserId)
                .set("updated_by_ref", null)
                .set("published_at", timestamp)
                .set("published_display_name", profile.displayName())
                .set("published_by_type", actorType(actorUserId))
                .set("published_by_id", actorUserId)
                .set("published_by_ref", null)
                .setSql("row_version_no = row_version_no + 1")
                .eq("id", requireId(version.profileVersionId(), "profileVersionId"))
                .eq("app_id", requireId(version.appId(), "appId"))
                .eq("profile_id", requireId(version.profileId(), "profileId"))
                .eq("status", FileParseProfileVersion.Status.DRAFT.name())
                .eq("row_version_no", expectedVersionRowVersionNo));
        if (updatedVersion != 1) {
            return false;
        }
        int updatedProfile = profileMapper.update(null, new UpdateWrapper<FileParseProfileEntity>()
                .set("current_version_id", version.profileVersionId())
                .set("status", FileParseProfile.Status.ACTIVE.name())
                .set("updated_at", timestamp)
                .set("updated_by_type", actorType(actorUserId))
                .set("updated_by_id", actorUserId)
                .set("updated_by_ref", null)
                .setSql("row_version_no = row_version_no + 1")
                .eq("id", requireId(profile.profileId(), "profileId"))
                .eq("app_id", requireId(profile.appId(), "appId"))
                .eq("profile_code", requireText(profile.profileCode(), "profileCode"))
                .eq("row_version_no", lockedProfile.rowVersionNo));
        return updatedProfile == 1;
    }

    @Override
    public boolean updateProfileStatus(
            Long appId,
            String profileCode,
            FileParseProfile.Status status,
            long expectedProfileRowVersionNo,
            Long actorUserId,
            Instant now
    ) {
        requireNonNegative(expectedProfileRowVersionNo, "expectedProfileRowVersionNo");
        return profileMapper.update(null, new UpdateWrapper<FileParseProfileEntity>()
                .set("status", Objects.requireNonNull(status, "status must not be null").name())
                .set("updated_at", requireInstant(now))
                .set("updated_by_type", actorType(actorUserId))
                .set("updated_by_id", actorUserId)
                .set("updated_by_ref", null)
                .setSql("row_version_no = row_version_no + 1")
                .eq("app_id", requireId(appId, "appId"))
                .eq("profile_code", requireText(profileCode, "profileCode"))
                .eq("row_version_no", expectedProfileRowVersionNo)) == 1;
    }

    private StoredProfile storedProfile(FileParseProfileEntity entity) {
        return new StoredProfile(converter.toProfile(entity), Objects.requireNonNull(entity.rowVersionNo, "rowVersionNo must not be null"));
    }

    private StoredVersion storedVersion(FileParseProfileVersionEntity entity) {
        return new StoredVersion(
                converter.toProfileVersion(entity),
                Objects.requireNonNull(entity.rowVersionNo, "rowVersionNo must not be null")
        );
    }

    private FileParseProfileEntity draftProfileEntity(
            FileParseProfile profile,
            Long actorUserId,
            Instant now
    ) {
        FileParseProfileEntity entity = converter.toEntity(profile);
        entity.createdAt = requireInstant(now);
        entity.createdByType = actorType(actorUserId);
        entity.createdById = actorUserId;
        entity.updatedAt = requireInstant(now);
        entity.updatedByType = actorType(actorUserId);
        entity.updatedById = actorUserId;
        entity.rowVersionNo = 0L;
        return entity;
    }

    private FileParseProfileVersionEntity draftVersionEntity(
            FileParseProfileVersion version,
            Long actorUserId,
            Instant now
    ) {
        FileParseProfileVersionEntity entity = converter.toEntity(version);
        entity.createdAt = requireInstant(now);
        entity.createdByType = actorType(actorUserId);
        entity.createdById = actorUserId;
        entity.updatedAt = requireInstant(now);
        entity.updatedByType = actorType(actorUserId);
        entity.updatedById = actorUserId;
        entity.publishedAt = null;
        entity.publishedByType = null;
        entity.publishedById = null;
        entity.rowVersionNo = 0L;
        return entity;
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

    private static void requireNonNegative(long value, String fieldName) {
        if (value < 0) {
            throw new IllegalArgumentException(fieldName + " must not be negative");
        }
    }

    private static Instant requireInstant(Instant value) {
        return Objects.requireNonNull(value, "now must not be null");
    }

    private static String actorType(Long actorUserId) {
        requireId(actorUserId, "actorUserId");
        return "SYS_USER";
    }
}
