package io.saasforge.document.adapter.file;

import io.saasforge.metadata.installation.MetadataMaintenanceActor;
import io.saasforge.document.DocumentProperties;
import io.saasforge.document.domain.DocumentTemplate;
import io.saasforge.document.domain.DocumentTemplateSource;
import io.saasforge.document.domain.DocumentTemplateStatus;
import io.saasforge.document.domain.DocumentTemplateType;
import io.saasforge.document.domain.DocumentTemplateSnapshot;
import io.saasforge.document.port.PublishedDocumentVariableSource;
import io.saasforge.file.application.FileApplicationService;
import io.saasforge.file.application.InternalFileContent;
import io.saasforge.file.application.ReadInternalFileContentCommand;
import io.saasforge.security.AppContext;
import io.saasforge.security.AppContextResolver;
import io.saasforge.security.SecurityContext;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class FileAssetDocumentTemplateSourceTest {

    @TempDir
    private Path tempDir;

    @Test
    void loadsFileAssetTemplateThroughFileApplicationService() {
        FileApplicationService fileService = mock(FileApplicationService.class);
        when(fileService.readInternalContent(any(), any())).thenReturn(new InternalFileContent(
                "F_template",
                "agreement.docx",
                "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                8L,
                "sha",
                "docxdata".getBytes(StandardCharsets.UTF_8)
        ));
        FileAssetDocumentTemplateSource source = source(properties(false), fileService);

        byte[] bytes = source.load(template(DocumentTemplateSource.fileAsset(1L, "F_template")));

        assertThat(bytes).isEqualTo("docxdata".getBytes(StandardCharsets.UTF_8));
        verify(fileService).readInternalContent(eq(new ReadInternalFileContentCommand(
                1L,
                "F_template",
                "document_template_source",
                Set.of("application/vnd.openxmlformats-officedocument.wordprocessingml.document")
        )), any());
    }

    @Test
    void publishedVariablesKeepUnmanagedFileReadingWithoutTheNewExactBinding() {
        FileApplicationService files = mock(FileApplicationService.class);
        var viewer = mock(SecurityContext.class);
        when(viewer.appId()).thenReturn(1L);
        var template = DocumentTemplateSnapshot.from(template(DocumentTemplateSource.fileAsset(9L, "F_legacy")));
        when(files.readInternalContent(any(), any())).thenReturn(new InternalFileContent("F_legacy", "agreement.docx",
                template.contentType(), 8L, "sha", "docxdata".getBytes(StandardCharsets.UTF_8)));

        assertThat(source(properties(false), files).loadPublishedVariables(new PublishedDocumentVariableSource(viewer, 9101L, template)))
                .isEqualTo("docxdata".getBytes(StandardCharsets.UTF_8));

        verify(files).readInternalContent(eq(new ReadInternalFileContentCommand(9L, "F_legacy",
                PublishedDocumentVariableSource.PURPOSE, Set.of(template.contentType()))), any());
    }

    @Test
    void rejectsLocalPathWhenLocalSourcesAreDisabled() throws Exception {
        Path docx = tempDir.resolve("agreement.docx");
        Files.writeString(docx, "docxdata", StandardCharsets.UTF_8);
        FileAssetDocumentTemplateSource source = source(properties(false), mock(FileApplicationService.class));

        assertThatThrownBy(() -> source.load(template(DocumentTemplateSource.localPath(docx.toString()))))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("LOCAL_PATH document template sources are disabled");
    }

    @Test
    void loadsLocalPathWhenLocalSourcesAreEnabled() throws Exception {
        Path docx = tempDir.resolve("agreement.docx");
        Files.writeString(docx, "docxdata", StandardCharsets.UTF_8);
        FileAssetDocumentTemplateSource source = source(properties(true), mock(FileApplicationService.class));

        assertThat(source.load(template(DocumentTemplateSource.localPath(docx.toString()))))
                .isEqualTo("docxdata".getBytes(StandardCharsets.UTF_8));
    }

    @Test
    void resolvesRelativeLocalPathAgainstConfiguredTemplateRoot() throws Exception {
        Path docx = tempDir.resolve("docs/business/partner/agreement.docx");
        Files.createDirectories(docx.getParent());
        Files.writeString(docx, "docxdata", StandardCharsets.UTF_8);
        DocumentProperties properties = properties(true);
        properties.setLocalTemplateRoot(tempDir.toString());
        FileAssetDocumentTemplateSource source = source(properties, mock(FileApplicationService.class));

        assertThat(source.load(template(DocumentTemplateSource.localPath("docs/business/partner/agreement.docx"))))
                .isEqualTo("docxdata".getBytes(StandardCharsets.UTF_8));
    }

    private static FileAssetDocumentTemplateSource source(
            DocumentProperties properties,
            FileApplicationService files
    ) {
        AppContextResolver resolver = appId -> new AppContext(appId, "app-" + appId, "App " + appId, 0L);
        return new FileAssetDocumentTemplateSource(properties, files, resolver);
    }

    private static DocumentProperties properties(boolean allowLocal) {
        DocumentProperties properties = new DocumentProperties();
        properties.setAllowLocalTemplateSource(allowLocal);
        return properties;
    }

    private static DocumentTemplate template(DocumentTemplateSource source) {
        return new DocumentTemplate(
                8101L,
                1L,
                "AGREEMENT",
                "v1",
                "Agreement v1",
                DocumentTemplateType.DOCX_TEXT,
                source,
                "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                null,
                DocumentTemplateStatus.ACTIVE,
                Map.of()
        , 0L, io.saasforge.document.domain.DocumentTemplateAudit.created(new MetadataMaintenanceActor(io.saasforge.security.PrincipalType.SYS_USER, 71L, null), java.time.Instant.EPOCH));
    }
}
