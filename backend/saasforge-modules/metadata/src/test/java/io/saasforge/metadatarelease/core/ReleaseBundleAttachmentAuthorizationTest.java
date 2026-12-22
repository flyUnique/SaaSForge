package io.saasforge.metadatarelease.core;

import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import io.saasforge.metadatarelease.core.model.ArtifactKey;
import io.saasforge.metadatarelease.core.model.ArtifactRef;
import io.saasforge.metadatarelease.core.model.ExportRequest;
import io.saasforge.metadatarelease.core.model.MetadataTypeDescriptor;
import io.saasforge.metadatarelease.core.model.PortableArtifact;
import io.saasforge.metadatarelease.core.model.PortableAttachment;
import io.saasforge.metadatarelease.port.MetadataContributor;
import io.saasforge.metadatarelease.port.ReleaseAttachmentContentPort;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class ReleaseBundleAttachmentAuthorizationTest {
    private final byte[] bytes = new byte[]{1, 2, 3};
    private final PortableArtifactJson json = new PortableArtifactJson();
    private final ArtifactKey key = new ArtifactKey("DOCUMENT_TEMPLATE", "APP", "saasforge", null, "template");
    private final PortableAttachment attachment = new PortableAttachment("source", "DOCUMENT_SOURCE", "template.docx",
            "application/vnd.openxmlformats-officedocument.wordprocessingml.document", bytes.length, Sha256Digests.bytes(bytes));
    private final ArtifactRef reference = new ArtifactRef(key, "source", "1", json.artifactDigest(key, "source", "1", 1,
            "{}", List.of(), List.of(), List.of(), List.of(attachment)));
    private final PortableArtifact artifact = new PortableArtifact(reference, 1, "{}", List.of(), List.of(), List.of(), List.of(attachment));
    private final ReleaseAttachmentContentPort content = mock(ReleaseAttachmentContentPort.class);
    private final MetadataContributor contributor = mock(MetadataContributor.class);

    @Test
    void freezeRechecksCurrentExactNativeFileBindingAndContentWithoutPuttingContentInManifest() {
        var service = service();
        when(content.describeSource(any(), any(), anyString())).thenReturn(attachment);
        when(content.openSource(any(), any(), any(), anyInt())).thenReturn(new ByteArrayInputStream(bytes));
        var bundle = service.freeze(access(), List.of(new ExportRequest(key, 1L, "source")));
        assertThat(bundle.artifacts()).singleElement().satisfies(a -> assertThat(a.attachments()).containsExactly(attachment));
        assertThat(json.canonicalJson(bundle)).doesNotContain("base64", "storageKey", "fileId", "downloadUrl");
        when(content.describeSource(any(), any(), anyString())).thenThrow(new IllegalArgumentException("SOURCE_BINDING_REMOVED"));
        assertThatThrownBy(() -> service.openSourceAttachment(access(), artifact, attachment)).hasMessage("SOURCE_BINDING_REMOVED");
        assertThatThrownBy(() -> service.freeze(access(), List.of(new ExportRequest(key, 1L, "source"))))
                .hasMessage("SOURCE_BINDING_REMOVED");
    }

    @Test
    void sourcePushCannotReuseATenantBundleFromAnotherOperationTenant() {
        var sourceKey = new ArtifactKey("DOCUMENT_TEMPLATE", "TENANT", "saasforge", "other", "template");
        var sourceDigest = json.artifactDigest(sourceKey,"source","1",1,"{}",List.of(),List.of(),List.of(),List.of());
        var sourceRef = new ArtifactRef(sourceKey,"source","1",sourceDigest);
        var sourceArtifact = new PortableArtifact(sourceRef,1,"{}",List.of(),List.of(),List.of(),List.of());
        when(contributor.resourceType()).thenReturn("DOCUMENT_TEMPLATE");
        when(contributor.descriptor()).thenReturn(new MetadataTypeDescriptor("DOCUMENT_TEMPLATE","DOCUMENT_TEMPLATE",Set.of("TENANT"),1,
                "2",MetadataTypeDescriptor.PreparationMode.PORTABLE_MATERIAL,MetadataTypeDescriptor.RollbackMode.NATIVE_GUARDED));
        var service = new ReleaseBundleService(List.of(contributor),json,new ReleaseDependencyGraph(),ReleaseAttachmentLimits.defaults(),content);
        var roots = List.of(sourceRef);
        var origin = json.digestValue(roots);
        var artifacts = List.of(sourceArtifact);
        var digest = json.digestValue(java.util.Map.of("schemaVersion",2,"originBundleKey",origin,"roots",roots,"artifacts",artifacts));
        var bundle = new io.saasforge.metadatarelease.core.model.ReleaseBundle(2,origin,roots,artifacts,digest);
        service.verify(access(),bundle);
        assertThatThrownBy(() -> service.verifySource(access(),bundle)).hasMessage("RELEASE_TENANT_SCOPE_MISMATCH");
        verifyNoInteractions(content);
    }

    @Test
    void wrongDescriptorChangedContentAndBindingRevocationDuringReadBlockFreeze() {
        var service = service();
        when(content.describeSource(any(), any(), anyString())).thenReturn(attachment);
        when(content.openSource(any(), any(), any(), anyInt())).thenReturn(new ByteArrayInputStream(new byte[]{1, 2, 4}));
        assertThatThrownBy(() -> service.freeze(access(), List.of(new ExportRequest(key, 1L, "source"))))
                .hasMessage("RELEASE_ATTACHMENT_CHECKSUM_MISMATCH");
        when(content.openSource(any(), any(), any(), anyInt())).thenReturn(new ByteArrayInputStream(bytes));
        when(content.describeSource(any(), any(), anyString())).thenReturn(attachment).thenThrow(new IllegalArgumentException("SOURCE_BINDING_REMOVED"));
        assertThatThrownBy(() -> service.freeze(access(), List.of(new ExportRequest(key, 1L, "source"))))
                .hasMessage("SOURCE_BINDING_REMOVED");
    }

    @Test
    void absentFileCapabilityBlocksFileExportButDoesNotStopNonFileMetadataStartup() {
        var service = service();
        var unavailable = new ReleaseBundleService(List.of(contributor), json, new ReleaseDependencyGraph());
        assertThatThrownBy(() -> unavailable.freeze(access(), List.of(new ExportRequest(key, 1L, "source"))))
                .hasMessage("RELEASE_ATTACHMENT_CONTENT_UNAVAILABLE");
        verifyNoInteractions(content);
    }

    private ReleaseBundleService service() {
        when(contributor.resourceType()).thenReturn("DOCUMENT_TEMPLATE");
        when(contributor.descriptor()).thenReturn(new MetadataTypeDescriptor("DOCUMENT_TEMPLATE", "DOCUMENT_TEMPLATE", Set.of("APP"),
                1, "2", MetadataTypeDescriptor.PreparationMode.PORTABLE_MATERIAL, MetadataTypeDescriptor.RollbackMode.NATIVE_GUARDED));
        when(contributor.export(any(), any())).thenReturn(artifact);
        return new ReleaseBundleService(List.of(contributor), json, new ReleaseDependencyGraph(), ReleaseAttachmentLimits.defaults(), content);
    }
    private static io.saasforge.metadatarelease.core.model.ReleaseAccess access() {
        var security = new io.saasforge.security.SecurityContext(
                new io.saasforge.security.TenantContext(11L, "ops", "INTERNAL", "Ops", 1L),
                new io.saasforge.security.AppContext(21L, "saasforge", "SaaSForge", 1L),
                new io.saasforge.security.SecurityActor(io.saasforge.security.PrincipalType.SYS_USER, 31L, "operator", "INTERNAL"),
                Set.of(), Set.of(), List.of(), "trace");
        return new io.saasforge.metadatarelease.core.model.ReleaseAccess(21L, "saasforge", 11L,
                new io.saasforge.metadatarelease.core.model.ReleaseActor(io.saasforge.security.PrincipalType.SYS_USER, 31L, null), security);
    }
}
