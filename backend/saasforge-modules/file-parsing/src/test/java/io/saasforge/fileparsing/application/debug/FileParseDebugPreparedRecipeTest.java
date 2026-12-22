package io.saasforge.fileparsing.application.debug;

import io.saasforge.fileparsing.adapter.capability.FileParseImageNormalizer;
import io.saasforge.fileparsing.adapter.preprocess.LocalImagePreprocessOperation;
import io.saasforge.fileparsing.core.debug.FileParseDebugMedia;
import io.saasforge.fileparsing.core.debug.FileParseDebugTechnicalFile;
import io.saasforge.fileparsing.core.debug.FileParseDebugTechnicalPlan;
import io.saasforge.fileparsing.core.preprocess.FileParseAffineGeometry;
import io.saasforge.fileparsing.core.preprocess.FileParsePreprocessRecipe;
import io.saasforge.fileparsing.core.preprocess.FileParsePreprocessRegistry;
import io.saasforge.fileparsing.core.workspace.FileParseArtifact;
import io.saasforge.fileparsing.port.FileParseDebugOutputFilePort.Role;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.util.List;
import java.util.Map;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class FileParseDebugPreparedRecipeTest {
    @Test void ordinaryRecipeTransformsSelectedFlowBytesAndKeepsActualParentFrame() throws Exception {
        var files=mock(FileParseDebugTechnicalFiles.class);var owners=mock(FileParseDebugExecutionOwner.class);
        var source=mock(FileParseArtifact.class);var prepared=mock(FileParseDebugPreparedFlowInput.class);
        var base=mock(FileParseDebugTechnicalFile.class);var execution=mock(FileParseDebugExecution.class);
        var choice=mock(FileParseDebugTechnicalPlan.CallSelection.class);var call=mock(FileParseDebugTechnicalPlan.Call.class);
        var operation=new LocalImagePreprocessOperation(new FileParseImageNormalizer());
        when(call.inputRecipe()).thenReturn(new FileParsePreprocessRecipe("ordinary-resize","1",List.of(
                new FileParsePreprocessRecipe.Step(operation.identity(),Map.of("maxWidth",4,"maxHeight",4)))));
        when(prepared.file()).thenReturn(base);when(base.digest()).thenReturn("a".repeat(64));when(base.role()).thenReturn(Role.INPUT_PNG);when(base.pageIndex()).thenReturn(null);
        when(base.geometry()).thenReturn(FileParseAffineGeometry.scale(8,8,8,8));
        var frame=new FileParseDebugMedia.Frame(FileParseDebugMedia.FrameKind.NATIVE_FILE,700L,null);
        when(base.media()).thenReturn(new FileParseDebugMedia("image/png",8,8,frame));
        var output=new ByteArrayOutputStream();ImageIO.write(new BufferedImage(8,8,BufferedImage.TYPE_INT_RGB),"png",output);
        when(files.readPrepared(execution,choice,source,prepared,1048576)).thenReturn(output.toByteArray());
        var saved=mock(FileParseDebugTechnicalFile.class);
        when(files.savePreparedInput(eq(execution),eq(choice),eq(source),eq(prepared),eq(Role.INPUT_PNG),any(),any(),eq(1048576),eq(null),any())).thenAnswer(invocation->{
            var geometry=invocation.getArgument(5,FileParseAffineGeometry.class);var media=invocation.getArgument(9,FileParseDebugMedia.class);
            assertThat(geometry.sourceWidth()).isEqualTo(8);assertThat(geometry.outputWidth()).isEqualTo(4);
            assertThat(media.width()).isEqualTo(4);assertThat(media.frame()).isEqualTo(frame);
            assertThat(ImageIO.read(new java.io.ByteArrayInputStream(invocation.getArgument(6,byte[].class))).getWidth()).isEqualTo(4);
            return saved;
        });
        assertThat(new FileParseDebugInputPreparer(owners,files,new FileParsePreprocessRegistry(List.of(operation)))
                .imagePrepared(execution,choice,call,source,prepared,1048576,10000,null)).isSameAs(saved);
        verify(files).readPrepared(execution,choice,source,prepared,1048576);
    }
    @Test void nativeTextRecipeReadsSelectedPdfAndPublishesItsActualParent() throws Exception {
        var files=mock(FileParseDebugTechnicalFiles.class);var owners=mock(FileParseDebugExecutionOwner.class);
        var source=mock(FileParseArtifact.class);var selected=mock(FileParseDebugPreparedFlowInput.class);var parent=mock(FileParseDebugTechnicalFile.class);
        var execution=mock(FileParseDebugExecution.class);var choice=mock(FileParseDebugTechnicalPlan.CallSelection.class);var call=mock(FileParseDebugTechnicalPlan.Call.class);
        var operation=new io.saasforge.fileparsing.adapter.preprocess.PdfBoxNativeTextPreprocessOperation();
        when(call.inputRecipe()).thenReturn(new FileParsePreprocessRecipe("debug-pdf-text","1",List.of(new FileParsePreprocessRecipe.Step(operation.identity(),Map.of()))));
        when(selected.file()).thenReturn(parent);when(parent.role()).thenReturn(Role.INPUT_PDF);when(parent.pageIndex()).thenReturn(null);
        when(parent.digest()).thenReturn("b".repeat(64));when(parent.media()).thenReturn(new FileParseDebugMedia("application/pdf",null,null,null));
        byte[] bytes;
        try(var pdf=new org.apache.pdfbox.pdmodel.PDDocument();var output=new ByteArrayOutputStream()) {
            var page=new org.apache.pdfbox.pdmodel.PDPage();pdf.addPage(page);
            try(var content=new org.apache.pdfbox.pdmodel.PDPageContentStream(pdf,page)) {
                content.beginText();content.setFont(new org.apache.pdfbox.pdmodel.font.PDType1Font(org.apache.pdfbox.pdmodel.font.Standard14Fonts.FontName.HELVETICA),12);
                content.newLineAtOffset(50,700);content.showText("Selected Flow PDF");content.endText();
            }
            pdf.save(output);bytes=output.toByteArray();
        }
        when(files.readPrepared(execution,choice,source,selected,1048576)).thenReturn(bytes);
        var saved=mock(FileParseDebugTechnicalFile.class);
        when(files.savePreparedInput(eq(execution),eq(choice),eq(source),eq(selected),eq(Role.INPUT_TEXT),eq(null),any(),eq(1048576),eq(null),any()))
                .thenAnswer(invocation->{assertThat(new String(invocation.getArgument(6,byte[].class),java.nio.charset.StandardCharsets.UTF_8)).contains("Selected Flow PDF");return saved;});
        assertThat(new FileParseDebugInputPreparer(owners,files,new FileParsePreprocessRegistry(List.of(operation)))
                .textPrepared(execution,choice,call,source,selected,1048576)).isSameAs(saved);
    }

}
