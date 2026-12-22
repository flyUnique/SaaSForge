package io.saasforge.document.application;

import io.saasforge.metadata.installation.MetadataMaintenanceActor;
import io.saasforge.document.domain.DocumentTemplateContent;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.document.domain.DocumentTemplate;
import io.saasforge.document.domain.DocumentTemplateSource;
import io.saasforge.document.domain.DocumentTemplateStatus;
import io.saasforge.document.domain.DocumentTemplateType;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DocumentTemplateSnapshotIsolationTest {
    private final DocumentTemplateContentCodec codec = new DocumentTemplateContentCodec(new tools.jackson.databind.json.JsonMapper());

    @Test void nestedNativeConfigurationCannotChangeAfterSnapshotConstruction() {
        var rows = new ArrayList<>(List.of("first"));
        var nested = new LinkedHashMap<String, Object>(); nested.put("rows", rows);
        var content = content(Map.of("layout", nested));
        String before = codec.encode(content);
        rows.add("changed"); nested.put("name", "changed");
        assertThat(codec.encode(content)).isEqualTo(before);
        @SuppressWarnings("unchecked") var frozen = (Map<String, Object>) content.template().configPayload().get("layout");
        assertThatThrownBy(() -> frozen.put("name", "changed")).isInstanceOf(UnsupportedOperationException.class);
    }

    @Test void nativeSnapshotReaderEnforcesItsOwnUtf8BudgetAndRejectsDuplicateFields() {
        String snapshot = codec.encode(content(Map.of()));
        String large = snapshot.replace("\"Name\"", "\"" + "界".repeat(90000) + "\"");
        assertThatThrownBy(() -> codec.decode(large)).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("256 KiB");
        String duplicate = snapshot.replace("\"templateName\":\"Name\"", "\"templateName\":\"Name\",\"templateName\":\"Changed\"");
        assertThatThrownBy(() -> codec.decode(duplicate)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test void cyclicNonJsonConfigurationIsRejectedBeforeItCanReachPublication() {
        var cyclic = new LinkedHashMap<String, Object>(); cyclic.put("self", cyclic);
        assertThatThrownBy(() -> content(cyclic)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> content(Map.of("value", new Object()))).isInstanceOf(IllegalArgumentException.class);
    }

    @Test void publicationBytesAndDigestExcludeDestinationMaintenanceFacts() {
        var view = content(Map.of()).template();
        var first = new DocumentTemplate(view.id(), view.appId(), view.templateCode(), view.templateVersion(), view.templateName(), view.templateType(),
                view.source(), view.contentType(), view.checksumSha256(), view.status(), view.configPayload(), view.versionNo(),
                io.saasforge.document.domain.DocumentTemplateAudit.created(new MetadataMaintenanceActor(
                        io.saasforge.security.PrincipalType.SYS_USER, 71L, null), java.time.Instant.EPOCH));
        var second = new DocumentTemplate(view.id(), view.appId(), view.templateCode(), view.templateVersion(), view.templateName(), view.templateType(),
                view.source(), view.contentType(), view.checksumSha256(), view.status(), view.configPayload(), view.versionNo(),
                io.saasforge.document.domain.DocumentTemplateAudit.created(new MetadataMaintenanceActor(
                        io.saasforge.security.PrincipalType.SYS_USER, 81L, null), java.time.Instant.EPOCH.plusSeconds(60)));
        var snapshot = codec.encode(DocumentTemplateContent.from(first, List.of()));
        assertThat(codec.encode(DocumentTemplateContent.from(second, List.of()))).isEqualTo(snapshot);
        assertThat(snapshot).doesNotContain("createdBy", "updatedBy", "createdAt", "updatedAt", "audit", "actorProvenance");
        assertThat(codec.decode(snapshot)).isEqualTo(DocumentTemplateContent.from(first, List.of()));
        assertThat(io.saasforge.document.domain.DocumentTemplateSnapshot.class.getRecordComponents())
                .extracting(java.lang.reflect.RecordComponent::getName).doesNotContain("audit", "createdBy", "updatedBy");
    }

    private static DocumentTemplateContent content(Map<String, Object> configuration) {
        return DocumentTemplateContent.from(new DocumentTemplate(11L, 2L, "doc", "v1", "Name", DocumentTemplateType.PDF_ACROFORM,
                DocumentTemplateSource.fileAsset(3L, "FILE_1"), "application/pdf", "a".repeat(64), DocumentTemplateStatus.ACTIVE, configuration, 0L, io.saasforge.document.domain.DocumentTemplateAudit.created(new MetadataMaintenanceActor(io.saasforge.security.PrincipalType.SYS_USER, 71L, null), java.time.Instant.EPOCH)), List.of());
    }
}
