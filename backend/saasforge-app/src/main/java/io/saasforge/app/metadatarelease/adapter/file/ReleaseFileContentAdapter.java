package io.saasforge.app.metadatarelease.adapter.file;

import io.saasforge.file.application.FileAccessAction;
import io.saasforge.file.application.FileApplicationService;
import io.saasforge.file.application.ReadOwnedFileContentCommand;
import io.saasforge.metadatarelease.core.model.ArtifactRef;
import io.saasforge.metadatarelease.core.model.PortableAttachment;
import io.saasforge.metadatarelease.core.model.ReleaseAccess;
import io.saasforge.metadatarelease.port.ReleaseAttachmentContentPort;
import io.saasforge.security.PrincipalType;

import java.io.InputStream;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

public final class ReleaseFileContentAdapter implements ReleaseAttachmentContentPort {
    private final FileApplicationService files;
    private final Map<String, ReleaseFileSourceProvider> sources;

    public ReleaseFileContentAdapter(FileApplicationService files, Collection<ReleaseFileSourceProvider> providers) {
        this.files = Objects.requireNonNull(files, "files");
        var indexed = new LinkedHashMap<String, ReleaseFileSourceProvider>();
        providers.forEach(provider -> {
            if (provider.resourceType() == null || !provider.resourceType().matches("[A-Z][A-Z0-9_]{0,127}"))
                throw new IllegalArgumentException("INVALID_RELEASE_FILE_PROVIDER");
            if (indexed.putIfAbsent(provider.resourceType(), provider) != null)
                throw new IllegalArgumentException("DUPLICATE_RELEASE_FILE_PROVIDER");
        });
        this.sources = Map.copyOf(indexed);
    }

    @Override
    public PortableAttachment describeSource(ReleaseAccess access, ArtifactRef source, String logicalKey) {
        return authorized(access, source, logicalKey).descriptor();
    }

    @Override
    public InputStream openSource(ReleaseAccess access, ArtifactRef source, PortableAttachment expected, int maxBytes) {
        var selected = authorized(access, source, expected.logicalKey());
        if (!selected.descriptor().equals(expected)) throw new IllegalStateException("RELEASE_SOURCE_FILE_CHANGED");
        if (maxBytes < 1 || maxBytes > 128 * 1024 * 1024 || expected.sizeBytes() > maxBytes)
            throw new IllegalArgumentException("RELEASE_SOURCE_FILE_LIMIT_EXCEEDED");
        return files.openOwnedContentForAccessBounded(command(access, selected), Math.min(maxBytes, selected.nativeMaxBytes()));
    }

    private ReleaseFileSourceProvider.SourceFile authorized(ReleaseAccess access, ArtifactRef source, String logicalKey) {
        Objects.requireNonNull(access, "access");
        Objects.requireNonNull(source, "source");
        if (access.actor().type() != PrincipalType.SYS_USER) throw new IllegalArgumentException("RELEASE_SOURCE_FILE_ACCESS_DENIED");
        var key = source.key();
        if (key.appCode() != null && !key.appCode().equals(access.appCode()))
            throw new IllegalArgumentException("RELEASE_SOURCE_FILE_SCOPE_MISMATCH");
        var provider = sources.get(key.resourceType());
        if (provider == null) throw new IllegalStateException("RELEASE_SOURCE_FILE_PROVIDER_UNAVAILABLE");
        var selected = Objects.requireNonNull(provider.resolveSource(access, source, logicalKey), "source file");
        if (!logicalKey.equals(selected.descriptor().logicalKey())) throw new IllegalStateException("RELEASE_SOURCE_FILE_CHANGED");
        var actual = files.describeOwnedContentAccess(command(access, selected));
        var expected = selected.descriptor();
        if (actual == null || actual.fileId() == null || actual.fileId() <= 0
                || !selected.fileCode().equals(actual.fileCode()) || !expected.filename().equals(actual.filename())
                || !expected.contentType().equals(actual.contentType()) || actual.sizeBytes() == null
                || expected.sizeBytes() != actual.sizeBytes() || !expected.checksumSha256().equals(actual.checksumSha256()))
            throw new IllegalStateException("RELEASE_SOURCE_FILE_CHANGED");
        return selected;
    }

    private static ReadOwnedFileContentCommand command(ReleaseAccess access, ReleaseFileSourceProvider.SourceFile source) {
        return new ReadOwnedFileContentCommand(access.securityContext(), source.ownerTenantId(), source.fileCode(),
                FileAccessAction.DOWNLOAD, source.binding(), Set.of(source.descriptor().contentType()));
    }
}
