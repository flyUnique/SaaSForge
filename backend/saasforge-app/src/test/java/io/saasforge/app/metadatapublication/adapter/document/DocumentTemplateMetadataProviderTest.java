package io.saasforge.app.metadatapublication.adapter.document;

import io.saasforge.metadata.installation.MetadataMaintenanceActor;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.document.domain.DocumentTemplateContent;
import io.saasforge.document.application.DocumentTemplateContentCodec;
import io.saasforge.document.application.DocumentTemplatePublicationService;
import io.saasforge.document.domain.DocumentTemplate;
import io.saasforge.document.domain.DocumentTemplateRevision;
import io.saasforge.document.domain.DocumentTemplateSource;
import io.saasforge.document.domain.DocumentTemplateStatus;
import io.saasforge.document.domain.DocumentTemplateType;
import io.saasforge.document.port.DocumentTemplateRevisionRepository;
import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;
import io.saasforge.metadatachange.core.MetadataIdentity;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.metadatachange.core.MetadataSnapshotCodec;
import io.saasforge.metadatarelease.core.publication.MetadataPublicationModels.Action;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class DocumentTemplateMetadataProviderTest {
    private final DocumentTemplateRevisionRepository revisions = mock(DocumentTemplateRevisionRepository.class);
    private final DocumentTemplatePublicationService publications = mock(DocumentTemplatePublicationService.class);
    private final DocumentTemplateContentCodec codec = new DocumentTemplateContentCodec(new tools.jackson.databind.json.JsonMapper());
    private final DocumentTemplateMetadataProvider provider = new DocumentTemplateMetadataProvider(revisions, publications, codec, new MetadataSnapshotCodec());

    @Test void eachAppPublishesTheSelectedNativeDraftAndNeverTheAuthoringTemplateId() {
        for (long app : List.of(2L, 3L)) {
            var context = context(app);
            var row = draft(app);
            var selected = provider.get(context, identity(app), row.id());
            assertThat(selected.lifecycle()).isEqualTo("DRAFT");
            assertThat(selected.snapshot().canonicalJson()).contains("\"id\":\"11\"");
            when(publications.publish(context, 11L, 501L, row.digest())).thenReturn(row);
            assertThat(provider.execute(context, selected, Action.PUBLISH, "Reviewed")).isEqualTo(501L);
            verify(publications).publish(context, 11L, 501L, row.digest());
        }
    }

    @Test void readersSeeUnavailableActionWithoutFailingTheirHistoryView() {
        var row = draft(2L);
        var context = context(2L);
        var selected = provider.get(context, identity(2L), row.id());
        doThrow(new ApplicationException(ErrorType.FORBIDDEN, "DENIED", "Manage permission required"))
                .when(publications).requireManage(context);
        assertThat(provider.actions(context, selected)).singleElement().satisfies(action -> {
            assertThat(action.available()).isFalse();
            assertThat(action.reason()).contains("权限");
        });
    }

    @Test void foreignAppAndUnsupportedScopeAreRejectedBeforeAnyNativeAccess() {
        assertThatThrownBy(() -> provider.get(context(2L), identity(3L), 501L)).isInstanceOf(RuntimeException.class);
        assertThatThrownBy(() -> provider.get(context(2L), new MetadataIdentity(MetadataScope.TENANT, 2L, 9L, "DOCUMENT_TEMPLATE", "11"), 501L))
                .isInstanceOf(RuntimeException.class);
        verifyNoInteractions(publications, revisions);
    }

    @Test void staleParentRevisionAndAlreadyPublishedSelectionCannotInvokePublication() {
        var row = draft(2L);
        var context = context(2L);
        var selected = provider.get(context, identity(2L), row.id());
        when(publications.head(2L, 11L)).thenReturn(new DocumentTemplateRevisionRepository.Head(2L, 11L, 12, 1, 501L, null));
        assertThatThrownBy(() -> provider.execute(context, selected, Action.PUBLISH, null)).isInstanceOf(ApplicationException.class);
        when(publications.head(2L, 11L)).thenReturn(new DocumentTemplateRevisionRepository.Head(2L, 11L, 11, 1, null, 501L));
        assertThatThrownBy(() -> provider.execute(context, selected, Action.PUBLISH, null)).isInstanceOf(ApplicationException.class);
        verify(publications, never()).publish(any(), any(), any(), any());
    }

    private DocumentTemplateRevision draft(Long app) {
        var template = new DocumentTemplate(11L, app, "SAME", "v1", "Template", DocumentTemplateType.DOCX_TEXT,
                DocumentTemplateSource.fileAsset(9L, "file"), "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                "a".repeat(64), DocumentTemplateStatus.ACTIVE, Map.of(), 11L, io.saasforge.document.domain.DocumentTemplateAudit.created(new MetadataMaintenanceActor(io.saasforge.security.PrincipalType.SYS_USER, 71L, null), java.time.Instant.EPOCH));
        String json = codec.encode(DocumentTemplateContent.from(template, List.of()));
        var revision = new DocumentTemplateRevision(501L, app, 11L, 1, json, codec.digest(json), "SYS_USER", 42L, null, Instant.EPOCH);
        when(publications.head(app, 11L)).thenReturn(new DocumentTemplateRevisionRepository.Head(app, 11L, 11, 1, 501L, null));
        when(revisions.find(app, 11L, 501L)).thenReturn(Optional.of(revision));
        return revision;
    }

    private static MetadataIdentity identity(Long app) { return new MetadataIdentity(MetadataScope.APP, app, "DOCUMENT_TEMPLATE", "11"); }
    private static SecurityContext context(Long app) {
        return new SecurityContext(new TenantContext(9L, "tenant", "ADMIN", "Tenant", 0), new AppContext(app, "app" + app, "App", 0),
                new SecurityActor(PrincipalType.SYS_USER, 42L, "Editor", "INTERNAL"), Set.of(), Set.of(), List.of(), "test");
    }
}
