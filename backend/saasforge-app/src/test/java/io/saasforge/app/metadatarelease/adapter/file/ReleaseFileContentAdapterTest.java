package io.saasforge.app.metadatarelease.adapter.file;

import io.saasforge.file.application.ExpectedFileBinding;
import io.saasforge.file.application.FileAccessMetadata;
import io.saasforge.file.application.FileApplicationService;
import io.saasforge.metadatarelease.core.model.ArtifactKey;
import io.saasforge.metadatarelease.core.model.ArtifactRef;
import io.saasforge.metadatarelease.core.model.PortableAttachment;
import io.saasforge.metadatarelease.core.model.ReleaseAccess;
import io.saasforge.metadatarelease.core.model.ReleaseActor;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ReleaseFileContentAdapterTest {
    private final FileApplicationService files = mock(FileApplicationService.class);
    private final ReleaseAccess access = access();
    private final ArtifactRef source = new ArtifactRef(new ArtifactKey("DOCUMENT_TEMPLATE", "APP", "saasforge", null, "example"),
            "source", "1", "a".repeat(64));
    private final PortableAttachment descriptor = new PortableAttachment("source-doc", "SOURCE_DOCUMENT", "test.pdf", "application/pdf", 4, "b".repeat(64));
    private final ReleaseFileSourceProvider provider = new ReleaseFileSourceProvider() {
        public String resourceType() { return "DOCUMENT_TEMPLATE"; }
        public SourceFile resolveSource(ReleaseAccess original, ArtifactRef exact, String key) {
            assertThat(original).isSameAs(access); assertThat(exact).isEqualTo(source);
            if (!key.equals(descriptor.logicalKey())) throw new IllegalArgumentException("missing source role");
            return new SourceFile(11L, "SOURCE_FILE", new ExpectedFileBinding("document", "22", "SOURCE"), descriptor, 16 * 1024 * 1024);
        }
    };

    @Test
    void onlyNativeSelectionAndExactFileAuthorizationCanOpenSourceWithoutReplacingCaller() throws Exception {
        when(files.describeOwnedContentAccess(any())).thenReturn(metadata(descriptor.checksumSha256()));
        when(files.openOwnedContentForAccessBounded(any(), eq(16 * 1024 * 1024))).thenReturn(new ByteArrayInputStream(new byte[] {1, 2, 3, 4}));
        var adapter = new ReleaseFileContentAdapter(files, List.of(provider));
        assertThat(adapter.describeSource(access, source, "source-doc")).isEqualTo(descriptor);
        try (var input = adapter.openSource(access, source, descriptor, 128 * 1024 * 1024)) {
            assertThat(input.readAllBytes()).containsExactly(1, 2, 3, 4);
        }
        verify(files).openOwnedContentForAccessBounded(org.mockito.ArgumentMatchers.argThat(command -> command.context() == access.securityContext()
                && command.ownerTenantId().equals(11L) && command.expectedBinding().bizRole().equals("SOURCE")), eq(16 * 1024 * 1024));
    }

    @Test
    void changedNativeChecksumUnknownTypeDuplicateProviderAndWrongAppCannotExport() {
        var adapter = new ReleaseFileContentAdapter(files, List.of(provider));
        when(files.describeOwnedContentAccess(any())).thenReturn(metadata("c".repeat(64)));
        assertThatThrownBy(() -> adapter.describeSource(access, source, "source-doc")).hasMessage("RELEASE_SOURCE_FILE_CHANGED");
        assertThatThrownBy(() -> new ReleaseFileContentAdapter(files, List.of(provider, provider))).hasMessageContaining("DUPLICATE");
        var unsupported = new ArtifactRef(new ArtifactKey("MESSAGE_TEMPLATE", "APP", "saasforge", null, "example"), "source", "1", source.portableDigest());
        assertThatThrownBy(() -> adapter.describeSource(access, unsupported, "source-doc")).hasMessage("RELEASE_SOURCE_FILE_PROVIDER_UNAVAILABLE");
        var otherApp = new ArtifactRef(new ArtifactKey("DOCUMENT_TEMPLATE", "APP", "other-app", null, "example"), "source", "1", source.portableDigest());
        assertThatThrownBy(() -> adapter.describeSource(access, otherApp, "source-doc")).hasMessage("RELEASE_SOURCE_FILE_SCOPE_MISMATCH");
    }

    @Test
    void delegatesForeignMetadataOwnershipToExactNativeProviderAndFilePolicyWithoutReplacingEntryContext() {
        var foreign = new ArtifactRef(new ArtifactKey("DOCUMENT_TEMPLATE", "TENANT", "saasforge", "source-owner", "example"), "source", "1", source.portableDigest());
        var nativeProvider = new ReleaseFileSourceProvider() {
            public String resourceType() { return "DOCUMENT_TEMPLATE"; }
            public SourceFile resolveSource(ReleaseAccess original, ArtifactRef exact, String logicalKey) {
                assertThat(original).isSameAs(access); assertThat(exact).isEqualTo(foreign);
                return new SourceFile(11L, "SOURCE_FILE", new ExpectedFileBinding("document", "22", "SOURCE"), descriptor, 16 * 1024 * 1024);
            }
        };
        when(files.describeOwnedContentAccess(any())).thenReturn(metadata(descriptor.checksumSha256()));
        assertThat(new ReleaseFileContentAdapter(files, List.of(nativeProvider)).describeSource(access, foreign, "source-doc")).isEqualTo(descriptor);
        verify(files).describeOwnedContentAccess(org.mockito.ArgumentMatchers.argThat(command -> command.context() == access.securityContext()
                && command.ownerTenantId().equals(11L) && command.expectedBinding().bizId().equals("22")));
    }

    private FileAccessMetadata metadata(String checksum) {
        return new FileAccessMetadata("SOURCE_FILE", 44L, descriptor.filename(), descriptor.contentType(), 4L, checksum);
    }
    private static ReleaseAccess access() {
        var context = new SecurityContext(new TenantContext(2L, "current", "ORGANIZATION", "Current", 0),
                new AppContext(3L, "saasforge", "SaaSForge", 0), new SecurityActor(PrincipalType.SYS_USER, 7L, "User", "ADMIN"),
                Set.of(), Set.of(), List.of(), "source-file");
        return new ReleaseAccess(3L, "saasforge", 2L, new ReleaseActor(PrincipalType.SYS_USER, 7L, null), context);
    }
}
