package io.saasforge.app.metadatachange.adapter.fileparse;

import io.saasforge.app.metadatachange.adapter.NativeMetadataProviderSupport;

import io.saasforge.fileparsing.port.FileParseProfileRepository;
import io.saasforge.fileparsing.core.profile.FileParseProfile;
import io.saasforge.fileparsing.core.profile.FileParseProfileVersion;
import io.saasforge.metadatachange.core.MetadataIdentity;
import io.saasforge.metadatachange.core.MetadataRevision;
import io.saasforge.metadatachange.core.MetadataRevisionPage;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.metadatachange.core.MetadataSnapshotCodec;
import io.saasforge.metadatachange.core.NativeMetadataVersionSupport;
import io.saasforge.metadatachange.port.MetadataVersionProvider;
import io.saasforge.security.SecurityContext;
import java.util.LinkedHashMap;
import java.util.Objects;
import java.util.Set;
import static io.saasforge.app.metadatachange.adapter.NativeMetadataProviderSupport.notFound;
import static io.saasforge.app.metadatachange.adapter.NativeMetadataProviderSupport.resourceId;

public final class FileParseProfileMetadataVersionProvider implements MetadataVersionProvider {
    private final FileParseProfileRepository profiles;
    private final NativeMetadataVersionSupport support;
    private final MetadataSnapshotCodec codec;
    public FileParseProfileMetadataVersionProvider(FileParseProfileRepository profiles, MetadataSnapshotCodec codec) {
        this.profiles = profiles;
        this.codec = codec.withMaximumBytes(maximumSnapshotBytes());
        support = new NativeMetadataVersionSupport(resourceType(), Set.of(MetadataScope.APP), this.codec);
    }

    @Override public io.saasforge.metadatachange.core.MetadataRuntimeSupport runtimeSupport() {
        return new io.saasforge.metadatachange.core.MetadataRuntimeSupport(
                io.saasforge.metadatachange.core.MetadataRuntimeSupport.Selector.NATIVE_ALIAS, java.util.Set.of(MetadataScope.APP), "PROFILE_CURRENT_PUBLISHED_VERSION", false, false, "PROFILE_PUBLICATION_IS_NATIVE_AUTHORITY", null);
    }
    @Override public String resourceType() { return "FILE_PARSE_PROFILE"; }
    @Override public int maximumSnapshotBytes() { return MetadataSnapshotCodec.MAXIMUM_PROJECTION_BYTES; }
    @Override public void requireRead(SecurityContext context, MetadataIdentity identity) {
        support.requireReadContext(context, identity);
        NativeMetadataProviderSupport.requirePermission(context, "file-parsing:profile:read");
    }
    @Override public MetadataRevision get(SecurityContext context, MetadataIdentity identity, Long revisionId) {
        requireRead(context, identity);
        NativeMetadataVersionSupport.requireRevisionId(revisionId);
        var parent = parent(identity);
        var version = profiles.findHistoryVersion(identity.appId(), parent.profileId(), identity.resourceKey(), revisionId).orElseThrow(NativeMetadataProviderSupport::notFound);
        var result = revision(identity, parent, version);
        if (!revisionId.equals(result.id())) throw notFound();
        return result;
    }
    @Override public MetadataRevisionPage list(SecurityContext context, MetadataIdentity identity, int pageNo, int pageSize) {
        requireRead(context, identity);
        int offset = NativeMetadataVersionSupport.requirePage(pageNo, pageSize);
        var parent = parent(identity);
        var rows = profiles.pageHistory(identity.appId(), parent.profileId(), identity.resourceKey(), offset, pageSize);
        return new MetadataRevisionPage(rows.stream().map(row -> revision(identity, parent, row)).toList(), profiles.countHistory(identity.appId(), parent.profileId()));
    }
    private FileParseProfile parent(MetadataIdentity identity) {
        var parent = profiles.findProfile(identity.appId(), identity.resourceKey()).orElseThrow(NativeMetadataProviderSupport::notFound);
        if (!identity.appId().equals(parent.appId()) || !identity.resourceKey().equals(parent.profileCode())) throw notFound();
        return parent;
    }
    private MetadataRevision revision(MetadataIdentity identity, FileParseProfile parent, FileParseProfileRepository.HistoryVersion row) {
        var version = row.version();
        if (!identity.appId().equals(version.appId()) || !parent.profileId().equals(version.profileId())
                || !identity.resourceKey().equals(version.profileCode())) throw notFound();
        var fields = new LinkedHashMap<String, Object>();
        fields.put("businessHandlerCode", version.businessHandlerCode());
        fields.put("inputPolicy", version.inputPolicy());
        fields.put("stageConfig", version.stageConfig());
        fields.put("outputSchema", version.outputSchema());
        fields.put("qualityPolicy", version.qualityPolicy());
        fields.put("reviewPolicy", version.reviewPolicy());
        var publishedSnapshot = row.publishedSnapshot();
        fields.put("retentionPolicy", publishedSnapshot == null
                ? version.retentionPolicy() : publishedSnapshot.get("retentionPolicy"));
        return support.revision(identity, version.profileVersionId(), version.versionNo(), "SYS_USER".equals(row.updatedByType()) ? row.updatedById() : null,
                row.updatedAt(), version.status().name(), parent.status() == FileParseProfile.Status.ACTIVE
                        && version.profileVersionId().equals(parent.currentVersionId()) && version.status() == FileParseProfileVersion.Status.PUBLISHED,
                version.profileVersionId() + ":" + row.rowVersionNo() + ":" + version.contentHash(), 1, fields);
    }
}
