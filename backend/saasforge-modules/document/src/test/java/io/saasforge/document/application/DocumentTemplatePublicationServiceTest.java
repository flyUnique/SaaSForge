package io.saasforge.document.application;

import io.saasforge.metadata.installation.MetadataMaintenanceActor;
import io.saasforge.document.domain.DocumentTemplateContent;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.document.domain.DocumentTemplate;
import io.saasforge.document.domain.DocumentTemplateMapping;
import io.saasforge.document.domain.DocumentTemplateMappingDefinition;
import io.saasforge.document.domain.DocumentTemplateMappingStatus;
import io.saasforge.document.domain.DocumentTemplateSource;
import io.saasforge.document.domain.DocumentTemplateStatus;
import io.saasforge.document.domain.DocumentTemplateType;
import io.saasforge.document.domain.DocumentTemplateRevision;
import io.saasforge.document.domain.PreparedDocumentTemplatePublication;
import io.saasforge.document.port.DocumentTemplatePublicationFinalizer;
import io.saasforge.document.port.DocumentTemplateMappingRepository;
import io.saasforge.document.port.DocumentTemplateRepository;
import io.saasforge.document.port.DocumentTemplateRevisionRepository;
import io.saasforge.file.application.FileApplicationService;
import io.saasforge.file.application.FileContentResult;
import io.saasforge.security.AppContext;
import io.saasforge.security.AuthorizationPort;
import io.saasforge.security.PermissionDecision;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class DocumentTemplatePublicationServiceTest {
    private static final Instant NOW = Instant.parse("2026-10-02T11:00:00Z");
    private final DocumentTemplateRepository templates = mock(DocumentTemplateRepository.class);
    private final DocumentTemplateMappingRepository mappings = mock(DocumentTemplateMappingRepository.class);
    private final DocumentTemplateRevisionRepository revisions = mock(DocumentTemplateRevisionRepository.class);
    private final FileApplicationService files = mock(FileApplicationService.class);
    private final AuthorizationPort authorization = mock(AuthorizationPort.class);
    private final DocumentTemplateContentCodec codec = new DocumentTemplateContentCodec(new tools.jackson.databind.json.JsonMapper());
    private final DocumentTemplatePublicationFinalizer finalizer = mock(DocumentTemplatePublicationFinalizer.class);
    private final DocumentTemplatePublicationService service = new DocumentTemplatePublicationService(
            templates, mappings, revisions, files, authorization, codec, new AtomicLong(500)::incrementAndGet, Clock.fixed(NOW, ZoneOffset.UTC), List::of, finalizer);

    @Test void editsAppendOneAtomicDraftWithoutChangingPublishedPointer() {
        allow();
        var template = template(2L);
        when(templates.findById(2L, 11L)).thenReturn(Optional.of(template));
        when(mappings.findByAppIdAndTemplateId(2L, 11L)).thenReturn(List.of(mapping(2L)));
        when(revisions.lock(2L, 11L)).thenReturn(Optional.of(new DocumentTemplateRevisionRepository.Head(2L, 11L, 3, 1, null, 100L)));
        var revision = service.stage(context(2L), 11L);
        assertThat(revision.revisionNo()).isEqualTo(2);
        assertThat(revision.changedBy()).isEqualTo(42L);
        assertThat(revision.changedAt()).isEqualTo(NOW);
        var content = codec.decode(revision.snapshotJson());
        assertThat(content.template()).isEqualTo(io.saasforge.document.domain.DocumentTemplateSnapshot.from(template));
        assertThat(content.mappings()).containsExactly(io.saasforge.document.domain.DocumentTemplateMappingSnapshot.from(mapping(2L)));
        verify(revisions).append(revision, 3);
        verify(revisions, never()).publish(any(), any(), any(), org.mockito.ArgumentMatchers.anyLong(), any(), any());
    }

    @Test void publicationRejectsWrongAppStaleDigestAndNonDraftWithoutFileAccess() {
        allow();
        var revision = revision(2L);
        when(revisions.find(2L, 11L, 501L)).thenReturn(Optional.of(revision));
        when(revisions.head(2L, 11L)).thenReturn(Optional.of(new DocumentTemplateRevisionRepository.Head(2L, 11L, 3, 1, 501L, null)));
        assertThatThrownBy(() -> service.publish(context(3L), 11L, 501L, revision.digest())).isInstanceOf(RuntimeException.class);
        assertThatThrownBy(() -> service.publish(context(2L), 11L, 501L, "stale")).isInstanceOf(RuntimeException.class);
        when(revisions.head(2L, 11L)).thenReturn(Optional.of(new DocumentTemplateRevisionRepository.Head(2L, 11L, 3, 1, null, 501L)));
        assertThatThrownBy(() -> service.publish(context(2L), 11L, 501L, revision.digest())).isInstanceOf(RuntimeException.class);
        verify(files, never()).readAppSharedContentForAccessBounded(any(), org.mockito.ArgumentMatchers.anyInt());
    }

    @Test void publicationRequiresManageAndAuthorizedMatchingSourceBytes() {
        var revision = revision(2L);
        when(revisions.find(2L, 11L, 501L)).thenReturn(Optional.of(revision));
        when(revisions.head(2L, 11L)).thenReturn(Optional.of(new DocumentTemplateRevisionRepository.Head(2L, 11L, 3, 1, 501L, null)));
        assertThatThrownBy(() -> service.publish(context(2L), 11L, 501L, revision.digest())).isInstanceOf(RuntimeException.class);
        allow();
        when(files.readAppSharedContentForAccessBounded(any(), org.mockito.ArgumentMatchers.anyInt()))
                .thenReturn(new FileContentResult("file", "a.docx", DocumentTemplateManagementApplicationService.DOCX_CONTENT_TYPE, 3L, new byte[] {1, 2, 3}));
        assertThatThrownBy(() -> service.publish(context(2L), 11L, 501L, revision.digest())).isInstanceOf(RuntimeException.class);
        verify(revisions, never()).publish(any(), any(), any(), org.mockito.ArgumentMatchers.anyLong(), any(), any());
    }

    @Test void publishesOnlyAfterAuthorizedBytesMatchAndRendererAcceptsTheSnapshot() {
        allow();
        var bytes = "managed-file".getBytes(StandardCharsets.UTF_8);
        var original = template(2L);
        var template = new DocumentTemplate(original.id(), original.appId(), original.templateCode(), original.templateVersion(),
                original.templateName(), original.templateType(), original.source(), original.contentType(), codec.digest(bytes),
                original.status(), original.configPayload(), original.versionNo(), original.audit());
        String json = codec.encode(DocumentTemplateContent.from(template, List.of(mapping(2L))));
        var revision = new DocumentTemplateRevision(501L, 2L, 11L, 1, json, codec.digest(json), "SYS_USER", 42L, null, NOW);
        when(revisions.find(2L, 11L, 501L)).thenReturn(Optional.of(revision));
        when(revisions.head(2L, 11L)).thenReturn(Optional.of(new DocumentTemplateRevisionRepository.Head(2L, 11L, 3, 1, 501L, null)));
        when(files.readAppSharedContentForAccessBounded(any(), org.mockito.ArgumentMatchers.anyInt()))
                .thenReturn(new FileContentResult("file", "a.docx", original.contentType(), (long) bytes.length, bytes));
        var renderer = mock(io.saasforge.document.port.DocumentTemplateRenderer.class);
        when(renderer.templateType()).thenReturn(DocumentTemplateType.DOCX_TEXT);
        var publisher = new DocumentTemplatePublicationService(templates, mappings, revisions, files, authorization, codec,
                new AtomicLong(500)::incrementAndGet, Clock.fixed(NOW, ZoneOffset.UTC), () -> List.of(renderer), finalizer);
        var prepared = new PreparedDocumentTemplatePublication(2L, 11L, 501L, 3, revision.digest());
        when(finalizer.publish(context(2L), prepared)).thenReturn(revision);
        assertThat(publisher.publish(context(2L), 11L, 501L, revision.digest())).isEqualTo(revision);
        verify(renderer).render(eq(io.saasforge.document.domain.DocumentTemplateSnapshot.from(template)),
                org.mockito.AdditionalMatchers.aryEq(bytes), eq(Map.of()));
        verify(finalizer).publish(context(2L), prepared);
        verify(revisions, never()).lock(any(), any());
    }

    @Test void publishedIdentityCannotBeFreedByRenamingAnAuthoringDraft() {
        allow();
        var published = revision(2L);
        var head = new DocumentTemplateRevisionRepository.Head(2L, 11L, 3, 1, null, 501L);
        when(revisions.lock(2L, 11L)).thenReturn(Optional.of(head));
        when(revisions.head(2L, 11L)).thenReturn(Optional.of(head));
        when(revisions.find(2L, 11L, 501L)).thenReturn(Optional.of(published));
        when(templates.findById(2L, 11L)).thenReturn(Optional.of(template(2L)));
        var manager = new DocumentTemplateManagementApplicationService(templates, mappings, files,
                new AtomicLong(900)::incrementAndGet, Clock.fixed(NOW, ZoneOffset.UTC), service);
        for (var identity : List.of(List.of("RENAMED", "v1"), List.of("TEST", "v2"))) {
            var command = new DocumentTemplateManagementApplicationService.SaveDocumentTemplateCommand(
                    3L, identity.get(0), identity.get(1), "New display name", DocumentTemplateType.DOCX_TEXT,
                    DocumentTemplateStatus.ACTIVE, Map.of());
            assertThatThrownBy(() -> manager.update(context(2L), 11L, command))
                    .isInstanceOf(io.saasforge.error.ApplicationException.class)
                    .hasMessageContaining("published document identity is immutable");
        }
        verify(templates, never()).save(any());
        verify(revisions, never()).append(any(), org.mockito.ArgumentMatchers.anyLong());
    }

    @Test void retirementRequiresManagementPermissionButDoesNotRequireReadingTheRetiredFile() {
        var content = DocumentTemplateContent.from(template(2L).withStatus(DocumentTemplateStatus.RETIRED, new MetadataMaintenanceActor(io.saasforge.security.PrincipalType.SYS_USER, 71L, null), NOW), List.of(mapping(2L)));
        String json = codec.encode(content);
        var revision = new DocumentTemplateRevision(501L, 2L, 11L, 1, json, codec.digest(json), "SYS_USER", 42L, null, NOW);
        when(revisions.head(2L, 11L)).thenReturn(Optional.of(new DocumentTemplateRevisionRepository.Head(2L, 11L, 3, 1, 501L, null)));
        when(revisions.find(2L, 11L, 501L)).thenReturn(Optional.of(revision));
        assertThatThrownBy(() -> service.publish(context(2L), 11L, 501L, revision.digest())).hasMessageContaining("permission required");
        allow();
        var prepared = new PreparedDocumentTemplatePublication(2L, 11L, 501L, 3, revision.digest());
        when(finalizer.publish(context(2L), prepared)).thenReturn(revision);
        assertThat(service.publish(context(2L), 11L, 501L, revision.digest())).isEqualTo(revision);
        verify(finalizer).publish(context(2L), prepared);
        org.mockito.Mockito.verifyNoInteractions(files);
    }

    private void allow() { when(authorization.authorize(any(), any())).thenReturn(PermissionDecision.allowed()); }
    private DocumentTemplateRevision revision(Long app) {
        String json = codec.encode(DocumentTemplateContent.from(template(app), List.of(mapping(app))));
        return new DocumentTemplateRevision(501L, app, 11L, 1, json, codec.digest(json), "SYS_USER", 42L, null, NOW);
    }
    private static DocumentTemplate template(Long app) {
        return new DocumentTemplate(11L, app, "TEST", "v1", "Test", DocumentTemplateType.DOCX_TEXT,
                DocumentTemplateSource.fileAsset(9L, "file"), DocumentTemplateManagementApplicationService.DOCX_CONTENT_TYPE,
                "wrong-checksum", DocumentTemplateStatus.ACTIVE, Map.of(), 3L, io.saasforge.document.domain.DocumentTemplateAudit.created(new MetadataMaintenanceActor(io.saasforge.security.PrincipalType.SYS_USER, 71L, null), java.time.Instant.EPOCH));
    }
    private static DocumentTemplateMapping mapping(Long app) {
        return new DocumentTemplateMapping(12L, app, 11L, "default", "Default", DocumentTemplateMappingStatus.ACTIVE,
                new DocumentTemplateMappingDefinition(List.of()), 0L, io.saasforge.document.domain.DocumentTemplateAudit.created(new MetadataMaintenanceActor(io.saasforge.security.PrincipalType.SYS_USER, 71L, null), java.time.Instant.EPOCH));
    }
    private static SecurityContext context(Long app) {
        return new SecurityContext(new TenantContext(9L, "test", "ADMIN", "Test", 1), new AppContext(app, "app" + app, "App", 1),
                new SecurityActor(PrincipalType.SYS_USER, 42L, "Editor", "INTERNAL"), Set.of(), Set.of(), List.of(), "test");
    }
}
