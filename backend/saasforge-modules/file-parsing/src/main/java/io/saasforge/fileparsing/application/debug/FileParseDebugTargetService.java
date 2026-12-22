package io.saasforge.fileparsing.application.debug;

import io.saasforge.fileparsing.application.profile.FileParseProfileDefinitionValidator;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.debug.FileParseDebugTarget;
import io.saasforge.fileparsing.core.profile.FileParseProfile;
import io.saasforge.fileparsing.core.profile.FileParseProfileDefinition;
import io.saasforge.fileparsing.core.profile.FileParseProfileSnapshots;
import io.saasforge.fileparsing.core.profile.FileParseProfileVersion;
import io.saasforge.fileparsing.port.FileParseProfileRepository;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import tools.jackson.databind.json.JsonMapper;

import java.util.Objects;

/** Resolves native scoped rows and freezes validated content. HTTP authentication belongs to debug authorization. */
public final class FileParseDebugTargetService {
    private final FileParseProfileRepository profiles;
    private final FileParseProfileDefinitionValidator validator;
    private final JsonMapper mapper = new JsonMapper();

    public FileParseDebugTargetService(FileParseProfileRepository profiles, FileParseProfileDefinitionValidator validator) {
        this.profiles = Objects.requireNonNull(profiles);
        this.validator = Objects.requireNonNull(validator);
    }

    public FileParseDebugTarget published(SecurityContext context, Long versionId) {
        var target = publishedHistorical(context, versionId);
        requireExecutable(target.definition());
        return target;
    }

    /** Exact persisted publication and current Profile authority; never admits its implementation for execution. */
    public FileParseDebugTarget publishedHistorical(SecurityContext context, Long versionId) {
        var nativeVersion = nativeVersion(context, versionId);
        if (nativeVersion.status() != FileParseProfileVersion.Status.PUBLISHED) throw changed();
        var profile = currentProfile(context, nativeVersion.profileCode(), nativeVersion.profileId());
        var history = history(context, profile, versionId);
        if (history.publishedSnapshot() == null || !history.publishedSnapshot().isObject()
                || !nativeVersion.contentHash().equals(CanonicalJson.sha256Hex(history.publishedSnapshot()))) throw changed();
        var definition = definition(profile, nativeVersion, history.publishedSnapshot().path("displayName").asText());
        if (!FileParseProfileSnapshots.matchesPublishedContent(history.publishedSnapshot(), nativeVersion.contentHash(),
                definition.toSnapshotJson(mapper)) || !history.version().equals(nativeVersion)) throw changed();
        return new FileParseDebugTarget(FileParseDebugTarget.Kind.PUBLISHED, profile.profileId(), versionId,
                history.rowVersionNo(), null, nativeVersion.contentHash(), definition);
    }

    public FileParseDebugTarget draft(SecurityContext context, Long versionId, long expectedRowVersion, String expectedContentHash) {
        var nativeVersion = nativeVersion(context, versionId);
        if (nativeVersion.status() != FileParseProfileVersion.Status.DRAFT) throw changed();
        var profile = currentProfile(context, nativeVersion.profileCode(), nativeVersion.profileId());
        var history = history(context, profile, versionId);
        var definition = definition(profile, nativeVersion, profile.displayName());
        if (!history.version().equals(nativeVersion) || history.rowVersionNo() != expectedRowVersion
                || !"SYS_USER".equals(history.updatedByType()) || !context.actor().actorId().equals(history.updatedById())
                || !nativeVersion.contentHash().equals(expectedContentHash)
                || !nativeVersion.contentHash().equals(CanonicalJson.sha256Hex(definition.toSnapshotJson(mapper)))) throw changed();
        validator.validate(definition);
        return new FileParseDebugTarget(FileParseDebugTarget.Kind.DRAFT_SNAPSHOT, profile.profileId(), versionId,
                expectedRowVersion, context.actor().actorId(), nativeVersion.contentHash(), validator.freezeImplementations(definition));
    }

    /** Admission calls this before persisting a new snapshot; drafts must still match the editor CAS. */
    public void revalidatePrepared(SecurityContext context, FileParseDebugTarget prepared) {
        var current = prepared.kind() == FileParseDebugTarget.Kind.PUBLISHED ? published(context, prepared.versionId())
                : draft(context, prepared.versionId(), prepared.rowVersion(), prepared.originalContentHash());
        if (!current.digest().equals(prepared.digest())) throw changed();
    }

    /** Current implementation admission remains mandatory before preparation, execution and explicit resume. */
    public void revalidate(SecurityContext context, FileParseDebugTarget frozen) {
        revalidateHistorical(context, frozen);
        requireExecutable(frozen.definition());
    }

    /** Reads an immutable Run/Revision target without rebinding it to the currently deployed implementation. */
    public void revalidateHistorical(SecurityContext context, FileParseDebugTarget frozen) {
        requireActor(context);
        if (!context.appId().equals(frozen.appId())) throw changed();
        var profile = currentProfile(context, frozen.definition().profileCode(), frozen.profileId());
        if (!profile.businessHandlerCode().equals(frozen.businessHandlerCode())) throw changed();
        if (frozen.kind() == FileParseDebugTarget.Kind.PUBLISHED) {
            if (!publishedHistorical(context, frozen.versionId()).digest().equals(frozen.digest())) throw changed();
        } else if (!context.actor().actorId().equals(frozen.authorId())) throw changed();
    }

    private void requireExecutable(FileParseProfileDefinition definition) {
        validator.validate(definition);
        var verified = validator.freezeImplementations(definition);
        if (!CanonicalJson.sha256Hex(verified.toSnapshotJson(mapper))
                .equals(CanonicalJson.sha256Hex(definition.toSnapshotJson(mapper)))) throw changed();
    }

    private FileParseProfileVersion nativeVersion(SecurityContext context, Long versionId) {
        requireActor(context);
        if (versionId == null || versionId < 1) throw changed();
        var version = profiles.findVersionById(context.appId(), versionId).orElseThrow(FileParseDebugTargetService::changed);
        if (!context.appId().equals(version.appId()) || !versionId.equals(version.profileVersionId())) throw changed();
        return version;
    }

    private FileParseProfile currentProfile(SecurityContext context, String code, Long id) {
        var profile = profiles.findProfile(context.appId(), code).orElseThrow(FileParseDebugTargetService::changed);
        if (!context.appId().equals(profile.appId()) || !Objects.equals(id, profile.profileId()) || !code.equals(profile.profileCode())
                || profile.status() == FileParseProfile.Status.DISABLED || profile.status() == FileParseProfile.Status.WITHDRAWN) throw changed();
        return profile;
    }

    private FileParseProfileRepository.HistoryVersion history(SecurityContext context, FileParseProfile profile, Long versionId) {
        return profiles.findHistoryVersion(context.appId(), profile.profileId(), profile.profileCode(), versionId)
                .orElseThrow(FileParseDebugTargetService::changed);
    }

    private static FileParseProfileDefinition definition(FileParseProfile profile, FileParseProfileVersion version, String displayName) {
        if (!profile.businessHandlerCode().equals(version.businessHandlerCode())) throw changed();
        return new FileParseProfileDefinition(version.appId(), version.profileCode(), displayName, version.versionNo(),
                version.businessHandlerCode(), version.inputPolicy(), version.stageConfig(), version.outputSchema(),
                version.qualityPolicy(), version.reviewPolicy(), version.retentionPolicy());
    }

    private static void requireActor(SecurityContext context) {
        if (context.actor().actorType() != PrincipalType.SYS_USER || context.actor().actorId() == null) throw changed();
    }
    private static IllegalArgumentException changed() { return new IllegalArgumentException("FILE_PARSE_DEBUG_TARGET_CHANGED_OR_UNAVAILABLE"); }
}
