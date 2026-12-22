package io.saasforge.fileparsing.application.debug;

import io.saasforge.fileparsing.adapter.toolflow.debug.DebugFlowToolSources;
import io.saasforge.fileparsing.adapter.toolflow.extract.FileParseExtractionToolSchemas;
import io.saasforge.fileparsing.core.debug.FileParseDebugPlan;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords;
import io.saasforge.fileparsing.core.debug.FileParseDebugTechnicalFile;
import io.saasforge.fileparsing.core.debug.FileParseDebugTechnicalPlan;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowPortSchema;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowScope;
import io.saasforge.fileparsing.core.workspace.FileParseArtifact;
import io.saasforge.fileparsing.port.FileParseDebugOutputFilePort.Role;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class FileParseDebugFlowPagesTest {
    private static final String HASH="a".repeat(64);
    @Test void selectedDerivedPageAndNativeTextKeepRealDebugIdentitiesAndOriginalSourceAnchor() {
        for(Long app:List.of(21L,22L)) {
            var owner=new FileParseFlowOwner.DebugOwner(new FileParseFlowScope(7L,app),100L,101L,FileParseFlowOwner.Side.CANDIDATE,"root-a",
                    io.saasforge.fileparsing.core.stage.FileParseStageCode.EXTRACT,FileParseFlowOwner.Purpose.STAGE,null,HASH,null);
            var root=mock(FileParseDebugTechnicalPlan.Root.class);when(root.rootCode()).thenReturn("root-a");when(root.pageArtifactIds()).thenReturn(List.of(401L));
            var original=mock(FileParseArtifact.class);when(original.tenantId()).thenReturn(7L);when(original.sourceAppId()).thenReturn(app);
            when(original.artifactId()).thenReturn(401L);when(original.requestId()).thenReturn(400L);when(original.checksumSha256()).thenReturn(HASH);
            var image=file(app,901L,Role.INPUT_PNG);var text=file(app,902L,Role.INPUT_TEXT);
            var frames=new java.util.HashMap<Long,FileParseDebugFlowPages.NativeFrame>();
            frames.put(901L,frame(image,"pdfbox.render"));frames.put(902L,frame(text,"pdfbox.native-text"));
            var result=FileParseDebugFlowPages.build(owner,HASH,root,List.of(new DebugFlowToolSources.Source(original,text,null,null,null),
                    new DebugFlowToolSources.Source(original,image,2,8,null)),frames::get);
            assertThat(result.path("pages")).hasSize(1);var page=result.path("pages").get(0);
            assertThat(page.at("/source/debugTechnicalFileId").asString()).isEqualTo("901");
            assertThat(page.at("/sourceAnchor/artifactId").asString()).isEqualTo("401");
            assertThat(page.at("/nativeText/debugTechnicalFileId").asString()).isEqualTo("902");
            assertThat(page.path("pageIndex").intValue()).isEqualTo(2);assertThat(page.path("nativeTextLength").intValue()).isEqualTo(17);
            new FileParseFlowPortSchema(FileParseExtractionToolSchemas.page()).validateValue(page);
            when(image.parentTechnicalFileId()).thenReturn(900L);
            var rendered=file(app,900L,Role.INPUT_PNG);frames.put(900L,frame(rendered,"pdfbox.render"));
            frames.put(901L,frame(image,"local.image-normalize"));
            var normalized=FileParseDebugFlowPages.build(owner,HASH,root,List.of(new DebugFlowToolSources.Source(original,image,2,8,null),
                    new DebugFlowToolSources.Source(original,text,null,null,null)),frames::get).path("pages").get(0);
            assertThat(normalized.at("/nativeText/debugTechnicalFileId").asString()).isEqualTo("902");
            frames.put(901L,frame(image,"local.image-crop"));
            var cropped=FileParseDebugFlowPages.build(owner,HASH,root,List.of(new DebugFlowToolSources.Source(original,image,2,8,null),
                    new DebugFlowToolSources.Source(original,text,null,null,null)),frames::get).path("pages").get(0);
            assertThat(cropped.has("nativeText")).isFalse();assertThat(cropped.path("nativeTextLength").intValue()).isZero();
            when(image.side()).thenReturn(FileParseDebugPlan.Side.BASELINE);
            assertThatThrownBy(()->FileParseDebugFlowPages.build(owner,HASH,root,List.of(new DebugFlowToolSources.Source(original,image,2,8,null)),frames::get))
                    .hasMessage("DEBUG_FLOW_PREPROCESS_EXPORT_INVALID");
        }
    }
    private FileParseDebugFlowPages.NativeFrame frame(FileParseDebugTechnicalFile file,String operation) {
        return new FileParseDebugFlowPages.NativeFrame(file,new io.saasforge.fileparsing.core.debug.FileParseDebugFlowFileMetadata(401L,HASH,
                file.parentTechnicalFileId(),null,2,null,java.util.Map.of("operation",java.util.Map.of("code",operation),"nativeMetadata",java.util.Map.of("textLength",17)),file.media()));
    }
    private FileParseDebugTechnicalFile file(Long app,Long id,Role role) {
        var file=mock(FileParseDebugTechnicalFile.class);when(file.id()).thenReturn(id);when(file.scope()).thenReturn(new FileParseDebugRecords.Scope(7L,app));
        when(file.runId()).thenReturn(100L);when(file.runCaseId()).thenReturn(101L);when(file.side()).thenReturn(FileParseDebugPlan.Side.CANDIDATE);
        when(file.planDigest()).thenReturn(HASH);when(file.rootCode()).thenReturn("root-a");when(file.sourceRequestId()).thenReturn(400L);
        when(file.parentTechnicalFileId()).thenReturn(null);when(file.inputDigest()).thenReturn(HASH);
        when(file.sourceArtifactId()).thenReturn(401L);when(file.sourceDigest()).thenReturn(HASH);when(file.digest()).thenReturn(HASH);
        when(file.role()).thenReturn(role);when(file.pageIndex()).thenReturn(2);
        if(role.image())when(file.media()).thenReturn(new io.saasforge.fileparsing.core.debug.FileParseDebugMedia("image/png",2,8,
                new io.saasforge.fileparsing.core.debug.FileParseDebugMedia.Frame(io.saasforge.fileparsing.core.debug.FileParseDebugMedia.FrameKind.PDF_PAGE,null,2)));
        return file;
    }
}
