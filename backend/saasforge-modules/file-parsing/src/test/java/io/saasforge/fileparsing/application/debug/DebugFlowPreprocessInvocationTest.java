package io.saasforge.fileparsing.application.debug;

import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.fileparsing.adapter.capability.FileParseImageNormalizer;
import io.saasforge.fileparsing.adapter.capability.FileParseZipInspector;
import io.saasforge.fileparsing.adapter.preprocess.LocalImagePreprocessOperation;
import io.saasforge.fileparsing.adapter.preprocess.ZipMemberPreprocessOperation;
import io.saasforge.fileparsing.adapter.toolflow.debug.DebugFlowFileWriter;
import io.saasforge.fileparsing.adapter.toolflow.debug.DebugFlowPreprocessInvocation;
import io.saasforge.fileparsing.adapter.toolflow.debug.DebugFlowSourceAccess;
import io.saasforge.fileparsing.adapter.toolflow.debug.DebugFlowToolReader;
import io.saasforge.fileparsing.adapter.toolflow.debug.DebugFlowToolSources;
import io.saasforge.fileparsing.adapter.toolflow.owner.DebugFlowOwnerAdapter;
import io.saasforge.fileparsing.adapter.toolflow.preprocess.ImageNormalizeTool;
import io.saasforge.fileparsing.adapter.toolflow.preprocess.ZipMemberTool;
import io.saasforge.fileparsing.application.scheduling.FileParseResourceCalls;
import io.saasforge.fileparsing.application.scheduling.FileParseResourcePermit;
import io.saasforge.fileparsing.application.scheduling.FileParseResourcePolicy;
import io.saasforge.fileparsing.application.scheduling.FileParseResourceWait;
import io.saasforge.fileparsing.core.debug.FileParseDebugMedia;
import io.saasforge.fileparsing.core.debug.FileParseDebugPlan;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords;
import io.saasforge.fileparsing.core.debug.FileParseDebugTechnicalFile;
import io.saasforge.fileparsing.core.preprocess.FileParsePreprocessRegistry;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.toolflow.proof.FileParseFlowPreprocessBudget;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolInput;
import io.saasforge.fileparsing.core.workspace.FileParseArtifact;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;
import io.saasforge.fileparsing.port.FileParseDebugOutputFilePort.Role;
import io.saasforge.fileparsing.port.FileParseResourceAdmission;
import io.saasforge.fileparsing.port.toolflow.FileParseAtomicPreprocessTool;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;
import static io.saasforge.fileparsing.application.debug.FileParseDebugCasePlanTest.HASH;
import static io.saasforge.fileparsing.application.debug.FileParseDebugCasePlanTest.NOW;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class DebugFlowPreprocessInvocationTest {
    final FileParseDebugFlowFixture fixture=new FileParseDebugFlowFixture();
    final DebugFlowOwnerAdapter owners=mock(DebugFlowOwnerAdapter.class);
    final DebugFlowSourceAccess access=mock(DebugFlowSourceAccess.class);
    final DebugFlowToolSources sources=mock(DebugFlowToolSources.class);
    final DebugFlowToolReader reader=mock(DebugFlowToolReader.class);
    final DebugFlowFileWriter writer=mock(DebugFlowFileWriter.class);
    final FileParseResourceAdmission resources=mock(FileParseResourceAdmission.class);
    final FileParseResourceCalls runner=mock(FileParseResourceCalls.class);
    final FileParseResourcePolicy cpu=mock(FileParseResourcePolicy.class);
    final FileParsePreprocessRegistry operations=new FileParsePreprocessRegistry(List.of(new LocalImagePreprocessOperation(new FileParseImageNormalizer()),new ZipMemberPreprocessOperation(new FileParseZipInspector()),
            new io.saasforge.fileparsing.adapter.preprocess.PdfInspectPreprocessOperation(new io.saasforge.fileparsing.adapter.capability.FileParsePdfInspector()),
            new io.saasforge.fileparsing.adapter.preprocess.PdfBoxNativeTextPreprocessOperation(),
            new io.saasforge.fileparsing.adapter.preprocess.PdfBoxPreprocessOperation(false,null),
            new io.saasforge.fileparsing.adapter.preprocess.LocalCropPreprocessOperation()));
    final FileParseFlowPreprocessBudget budget=new FileParseFlowPreprocessBudget(200*1024*1024,1000000);
    @Test void actualImageNormalizerProducesDebugFileWithVerifiedOriginalImageCoordinates() throws Exception {
        var context=context(false);var invocation=invocation(context);
        try(var prepared=invocation.prepare(context.child().flowRun(),context.preflight().current().node(),context.tool(),context.input(),context.job(),context.child().lease().authority().leaseUntil())) {
            assertThat(prepared.input().artifacts()).isEmpty();verifyNoInteractions(reader,writer);
            var result=prepared.execute(context.child().lease());
            assertThat(result.failure()).isNull();assertThat(result.value().path("artifact").path("debugTechnicalFileId").asText()).isEqualTo("901");
            assertThat(result.createdArtifactIds()).containsExactly(901L);
        }
        verify(resources).release(context.permit(),true);
    }
    @Test void actualZipMemberCopiesBytesAndKeepsItsIndependentFileFrame() throws Exception {
        var context=context(true);var invocation=invocation(context);
        try(var prepared=invocation.prepare(context.child().flowRun(),context.preflight().current().node(),context.tool(),context.input(),context.job(),context.child().lease().authority().leaseUntil())) {
            var result=prepared.execute(context.child().lease());assertThat(result.failure()).isNull();
            assertThat(result.value().path("artifact").path("debugTechnicalFileId").asText()).isEqualTo("901");
        }
    }
    @Test void resourceWaitHappensBeforeReadingOrProducingAnyFile() throws Exception {
        var context=context(false);when(resources.tryAcquire(any(),eq(cpu),any())).thenThrow(new FileParseResourceWait(NOW.plusSeconds(1)));
        assertThatThrownBy(() -> invocation(context).prepare(context.child().flowRun(),context.preflight().current().node(),context.tool(),context.input(),context.job(),context.child().lease().authority().leaseUntil()))
                .isInstanceOf(FileParseResourceWait.class);
        verifyNoInteractions(reader,writer);
    }
    @Test void actualPdfInspectionTextAndRenderKeepTheirRealObservedOutputsAndPageFrames() throws Exception {
        var output=new java.io.ByteArrayOutputStream();
        try(var pdf=new org.apache.pdfbox.pdmodel.PDDocument()) {
            var page=new org.apache.pdfbox.pdmodel.PDPage();pdf.addPage(page);
            try(var text=new org.apache.pdfbox.pdmodel.PDPageContentStream(pdf,page)) {
                text.beginText();text.setFont(new org.apache.pdfbox.pdmodel.font.PDType1Font(org.apache.pdfbox.pdmodel.font.Standard14Fonts.FontName.HELVETICA),12);
                text.newLineAtOffset(20,700);text.showText("Native sample");text.endText();
            }
            pdf.save(output);
        }
        for(String code:List.of("pdf.inspect","pdf.native-text","pdf.render")) {
            var context=context(false);byte[] body=output.toByteArray();
            var original=new FileParseArtifact(401L,7L,10L,400L,null,null,FileParseArtifactRole.INPUT,"actual-pdf","application/pdf",body.length,
                    Sha256Digests.bytes(body),null,null,null,null,true,false,Map.of(),"SYSTEM",null,"source-pdf",NOW);
            var source=new DebugFlowToolSources.Source(original,null,null,null,null);
            var values=new java.util.LinkedHashMap<String,Object>();values.put("source",source.reference());
            if(!code.equals("pdf.inspect"))values.put("page",Map.of("pageIndex",0));
            var parameters=code.equals("pdf.render")?Map.<String,Object>of("dpi",72,"maxPages",1):Map.<String,Object>of();
            var input=new FileParseToolInput(values,parameters,List.of());
            when(sources.resolve(context.preflight(),context.selected(),source.reference())).thenReturn(source);
            when(reader.read(context.child().lease(),context.preflight(),context.selected(),source.reference(),20*1024*1024))
                    .thenReturn(new DebugFlowToolReader.Content(source,body));
            when(writer.store(eq(context.child().lease()),eq(context.preflight()),eq(source),any(),eq("preprocess"),any(),eq(20*1024*1024),any(),eq(0),eq(null),any(),any()))
                    .thenAnswer(call -> {
                        var bytes=call.getArgument(5,byte[].class);var role=call.getArgument(3,Role.class);var geometry=call.getArgument(7,io.saasforge.fileparsing.core.preprocess.FileParseAffineGeometry.class);
                        var media=call.getArgument(11,FileParseDebugMedia.class);
                        assertThat(call.getArgument(10,Map.class).get("operation")).isInstanceOf(Map.class);
                        if(code.equals("pdf.inspect")) {assertThat(role).isEqualTo(Role.EVIDENCE);assertThat(FileParseDebugCasePlanTest.JSON.readTree(bytes).path("pageCount").intValue()).isEqualTo(1);}
                        else if(code.equals("pdf.native-text")) {assertThat(role).isEqualTo(Role.INPUT_TEXT);assertThat(new String(bytes,java.nio.charset.StandardCharsets.UTF_8)).contains("Native sample");}
                        else {assertThat(role).isEqualTo(Role.INPUT_PNG);assertThat(media.frame().kind()).isEqualTo(FileParseDebugMedia.FrameKind.PDF_PAGE);assertThat(media.frame().pageIndex()).isZero();assertThat(geometry).isNotNull();}
                        return new FileParseDebugTechnicalFile(901L,context.child().debugRun().scope(),100L,101L,FileParseDebugPlan.Side.CANDIDATE,
                                context.child().owner().sidePlanDigest(),"root-a","flow:1",HASH,HASH,400L,401L,source.digest(),source.digest(),role,null,1901L,"debug-pdf-output",
                                Sha256Digests.bytes(bytes),bytes.length,geometry,context.child().lease().executionRef(),NOW,0,null,1002L,media);
                    });
            var tool=(FileParseAtomicPreprocessTool)io.saasforge.fileparsing.adapter.toolflow.preprocess.FileParsePreprocessTools.defaults().stream()
                    .filter(value -> value.descriptor().code().equals(code)).findFirst().orElseThrow();
            var invocation=new DebugFlowPreprocessInvocation((run,node,selected,declared,actualJob) -> new DebugFlowPreprocessInvocation.Binding(0,0,parameters,budget),
                    owners,access,sources,reader,writer,operations,resources,cpu,runner);
            try(var prepared=invocation.prepare(context.child().flowRun(),context.preflight().current().node(),tool,input,context.job(),context.child().lease().authority().leaseUntil())) {
                var result=prepared.execute(context.child().lease());assertThat(result.failure()).as(code).isNull();
                if(code.equals("pdf.inspect")) {assertThat(result.value().path("pageCount").intValue()).isEqualTo(1);assertThat(result.value().path("pages")).hasSize(1);}
                else if(code.equals("pdf.native-text"))assertThat(result.value().path("textLength").intValue()).isEqualTo(13);
                assertThat(result.createdArtifactIds()).containsExactly(901L);
            }
        }
    }
    @Test void regionCropUsesTheActualDerivedDebugInputFrame() throws Exception { cropDerived(false); }
    @Test void configuredRectangleUsesTheActualDebugFrameWithoutInventingARegionId() throws Exception { cropDerived(true); }
    private void cropDerived(boolean configured) throws Exception {
        var context=context(false);var content=reader.read(context.child().lease(),context.preflight(),context.selected(),context.source().reference(),20*1024*1024);
        org.mockito.Mockito.clearInvocations(reader);
        var original=context.source().original();
        var media=new FileParseDebugMedia("image/png",2,3,new FileParseDebugMedia.Frame(FileParseDebugMedia.FrameKind.SELF_FILE,null,null));
        var parent=new FileParseDebugTechnicalFile(900L,context.child().debugRun().scope(),100L,101L,FileParseDebugPlan.Side.CANDIDATE,
                context.child().owner().sidePlanDigest(),"root-a","flow:prior",HASH,HASH,400L,401L,original.checksumSha256(),original.checksumSha256(),Role.INPUT_PNG,null,
                1900L,"actual-derived",Sha256Digests.bytes(content.bytes()),content.bytes().length,null,"async-job:prior/attempt:1",NOW,0,null,999L,media);
        var source=new DebugFlowToolSources.Source(original,parent,2,3,null);
        var geometry=configured?configuredGeometry(source):new io.saasforge.fileparsing.core.debug.FileParseDebugCropGeometry(source.reference(),501L,null,2,3,
                new io.saasforge.fileparsing.core.region.FileParseNormalizedRectangle(0,0,0.5,1));
        var operationParameters=Map.<String,Object>of("debugGeometry",FileParseDebugCasePlanTest.JSON.convertValue(geometry,new tools.jackson.core.type.TypeReference<Map<String,Object>>() {}));
        var values=new java.util.LinkedHashMap<String,Object>();values.put("source",source.reference());if(!configured)values.put("region",Map.of("regionId","501"));
        var input=new FileParseToolInput(values,Map.of(),List.of());
        when(sources.resolve(context.preflight(),context.selected(),source.reference())).thenReturn(source);
        when(reader.read(context.child().lease(),context.preflight(),context.selected(),source.reference(),20*1024*1024)).thenReturn(new DebugFlowToolReader.Content(source,content.bytes()));
        when(writer.store(eq(context.child().lease()),eq(context.preflight()),eq(source),eq(Role.INPUT_PNG),eq("preprocess"),any(),eq(20*1024*1024),any(),eq(0),eq(null),any(),any()))
                .thenAnswer(call -> {
                    var bytes=call.getArgument(5,byte[].class);var actual=call.getArgument(7,io.saasforge.fileparsing.core.preprocess.FileParseAffineGeometry.class);
                    var actualMedia=call.getArgument(11,FileParseDebugMedia.class);
                    assertThat(actual.outputWidth()).isEqualTo(1);assertThat(actual.outputHeight()).isEqualTo(3);
                    assertThat(actualMedia.frame().kind()).isEqualTo(FileParseDebugMedia.FrameKind.NATIVE_FILE);assertThat(actualMedia.frame().fileId()).isEqualTo(parent.fileId());
                    var attributes=call.getArgument(10,Map.class);var observed=(Map<?,?>)attributes.get("nativeMetadata");
                    assertThat(observed.containsKey("debugGeometry")).isTrue();assertThat(observed.containsKey("geometry")).isFalse();
                    if(configured) {var saved=(Map<?,?>)observed.get("debugGeometry");assertThat(saved.get("regionId")).isNull();assertThat(saved.get("regionCode")).isEqualTo("left");}
                    return new FileParseDebugTechnicalFile(901L,context.child().debugRun().scope(),100L,101L,FileParseDebugPlan.Side.CANDIDATE,
                            context.child().owner().sidePlanDigest(),"root-a","flow:1",HASH,HASH,400L,401L,original.checksumSha256(),source.digest(),Role.INPUT_PNG,parent.id(),1901L,
                            "actual-crop",Sha256Digests.bytes(bytes),bytes.length,actual,context.child().lease().executionRef(),NOW,0,null,1002L,actualMedia);
                });
        var invocation=new DebugFlowPreprocessInvocation((run,node,tool,declared,actualJob) -> new DebugFlowPreprocessInvocation.Binding(0,0,operationParameters,budget),owners,access,sources,reader,writer,operations,resources,cpu,runner);
        try(var prepared=invocation.prepare(context.child().flowRun(),context.preflight().current().node(),new io.saasforge.fileparsing.adapter.toolflow.preprocess.RegionCropTool(),input,context.job(),context.child().lease().authority().leaseUntil())) {
            var result=prepared.execute(context.child().lease());assertThat(result.failure()).isNull();assertThat(result.createdArtifactIds()).containsExactly(901L);
        }
    }
    private static io.saasforge.fileparsing.core.debug.FileParseDebugCropGeometry configuredGeometry(DebugFlowToolSources.Source source) {
        var values=new java.util.LinkedHashMap<String,Object>();values.put("input",source.reference());values.put("regionId",null);values.put("regionCode","left");
        values.put("sourceWidth",2);values.put("sourceHeight",3);values.put("normalizedBounds",Map.of("x",0,"y",0,"width",0.5,"height",1));
        return io.saasforge.common.json.JsonContractSupport.readContract(FileParseDebugCasePlanTest.JSON.valueToTree(values),io.saasforge.fileparsing.core.debug.FileParseDebugCropGeometry.class);
    }
    @Test void configuredCropRejectsAClaimedProductionRegionBeforeAdmissionOrFileReads() throws Exception {
        var context=context(false);var geometry=configuredGeometry(context.source());
        var parameters=Map.<String,Object>of("debugGeometry",FileParseDebugCasePlanTest.JSON.convertValue(geometry,new tools.jackson.core.type.TypeReference<Map<String,Object>>(){}));
        var input=new FileParseToolInput(Map.of("source",context.source().reference(),"region",Map.of("regionId","501")),Map.of(),List.of());
        var invocation=new DebugFlowPreprocessInvocation((run,node,tool,declared,actualJob)->new DebugFlowPreprocessInvocation.Binding(0,0,parameters,budget),owners,access,sources,reader,writer,operations,resources,cpu,runner);
        org.mockito.Mockito.clearInvocations(resources,reader,writer);
        assertThatThrownBy(()->invocation.prepare(context.child().flowRun(),context.preflight().current().node(),new io.saasforge.fileparsing.adapter.toolflow.preprocess.RegionCropTool(),input,context.job(),context.child().lease().authority().leaseUntil())).hasMessage("DEBUG_CROP_FRAME_INVALID");
        verifyNoInteractions(resources,reader,writer);
    }
    @Test void wrongCropFrameFailsBeforeCpuAdmissionAndFileReads() throws Exception {
        var context=context(false);
        var geometry=new io.saasforge.fileparsing.core.debug.FileParseDebugCropGeometry(Map.of("artifactId","401","checksumSha256","b".repeat(64)),501L,null,2,3,
                new io.saasforge.fileparsing.core.region.FileParseNormalizedRectangle(0,0,1,1));
        var parameters=Map.<String,Object>of("debugGeometry",FileParseDebugCasePlanTest.JSON.convertValue(geometry,new tools.jackson.core.type.TypeReference<Map<String,Object>>() {}));
        var input=new FileParseToolInput(Map.of("source",context.source().reference(),"region",Map.of("regionId","501")),Map.of(),List.of());
        var invocation=new DebugFlowPreprocessInvocation((run,node,tool,declared,actualJob) -> new DebugFlowPreprocessInvocation.Binding(0,0,parameters,budget),owners,access,sources,reader,writer,operations,resources,cpu,runner);
        org.mockito.Mockito.clearInvocations(resources,reader,writer);
        assertThatThrownBy(() -> invocation.prepare(context.child().flowRun(),context.preflight().current().node(),new io.saasforge.fileparsing.adapter.toolflow.preprocess.RegionCropTool(),input,context.job(),context.child().lease().authority().leaseUntil()))
                .hasMessage("DEBUG_CROP_FRAME_INVALID");
        verifyNoInteractions(resources,reader,writer);
    }
    @Test void bindingReceivesTheActualChildJobBeforeDeadlineOrPreclaimWork() throws Exception {
        var context=context(false);
        var invocation=new DebugFlowPreprocessInvocation((run,node,tool,input,actualJob)->{
            assertThat(actualJob).isSameAs(context.job());throw new IllegalStateException("ACTUAL_CHILD_BINDING_VISITED");
        },owners,access,sources,reader,writer,operations,resources,cpu,runner);
        org.mockito.Mockito.clearInvocations(resources,reader,writer);
        assertThatThrownBy(()->invocation.deadline(context.child().flowRun(),context.preflight().current().node(),context.tool(),context.input(),context.job(),NOW,NOW.plusSeconds(30))).hasMessage("ACTUAL_CHILD_BINDING_VISITED");
        assertThatThrownBy(()->invocation.prepare(context.child().flowRun(),context.preflight().current().node(),context.tool(),context.input(),context.job(),NOW.plusSeconds(30))).hasMessage("ACTUAL_CHILD_BINDING_VISITED");
        verifyNoInteractions(resources,reader,writer);
    }
    @Test void pdfDefaultDeadlineRemainsNativeSixtySecondsWithoutResourceOrFileAccess() throws Exception {
        var context=context(false);var metadata=mock(io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords.FlowRunSnapshot.class);
        when(metadata.owner()).thenReturn(context.child().owner());when(metadata.deadline()).thenReturn(NOW.plusSeconds(600));
        var render=new io.saasforge.fileparsing.adapter.toolflow.preprocess.PdfRenderTool();
        var invocation=invocation(context);
        org.mockito.Mockito.clearInvocations(resources,reader,writer);
        assertThat(invocation.deadline(metadata,context.preflight().current().node(),render,context.input(),context.job(),NOW,NOW.plusSeconds(300))).isEqualTo(NOW.plusSeconds(60));
        assertThat(invocation.deadline(metadata,context.preflight().current().node(),render,context.input(),context.job(),NOW,NOW.plusSeconds(10))).isEqualTo(NOW.plusSeconds(10));
        var explicit=new DebugFlowPreprocessInvocation((run,node,tool,input,actualJob) -> new DebugFlowPreprocessInvocation.Binding(0,0,Map.of("timeoutSeconds",2),budget),
                owners,access,sources,reader,writer,operations,resources,cpu,runner);
        assertThat(explicit.deadline(metadata,context.preflight().current().node(),render,context.input(),context.job(),NOW,NOW.plusSeconds(300))).isEqualTo(NOW.plusSeconds(2));
        verifyNoInteractions(resources,reader,writer);
    }
    private DebugFlowPreprocessInvocation invocation(Context context) {
        return new DebugFlowPreprocessInvocation((run,node,tool,input,actualJob) -> new DebugFlowPreprocessInvocation.Binding(0,0,
                context.archive()?Map.of("memberOrder",0):Map.of(),budget),owners,access,sources,reader,writer,operations,resources,cpu,runner);
    }
    private record Context(io.saasforge.fileparsing.core.toolflow.runtime.VerifiedDebugFlowOwner child,DebugFlowSourceAccess.Preflight preflight,
            DebugFlowOwnerAdapter.Selected selected,DebugFlowToolSources.Source source,FileParseToolInput input,
            io.saasforge.asynctask.core.AsyncJob job,FileParseAtomicPreprocessTool tool,FileParseResourcePermit permit,boolean archive) { }
    private Context context(boolean archive) throws Exception {
        var child=fixture.child("root-a",HASH,FileParseDebugRecords.Mode.PARSE_COMPARE,FileParseStageCode.PREPROCESS);var preclaim=fixture.preclaim(child);
        var job=mock(io.saasforge.asynctask.core.AsyncJob.class);when(job.jobId()).thenReturn(201L);when(job.attempts()).thenReturn(1);
        when(job.tenantId()).thenReturn(7L);when(job.sourceAppId()).thenReturn(10L);when(job.executionScope()).thenReturn(io.saasforge.security.ExecutionScope.APP);
        when(job.status()).thenReturn(io.saasforge.asynctask.core.AsyncJobStatus.RUNNING);
        when(owners.requireFlowChild(child.lease())).thenReturn(child);when(fixture.authority.requirePreclaim(child.lease().node(),job)).thenReturn(preclaim);
        var selected=fixture.owners.prepare(child.lease().node(),job).selected();when(owners.prepare(child.lease().node(),job)).thenReturn(new DebugFlowOwnerAdapter.PreclaimSelection(preclaim,selected));
        var image=new java.awt.image.BufferedImage(2,3,java.awt.image.BufferedImage.TYPE_INT_RGB);var imageBytes=new java.io.ByteArrayOutputStream();javax.imageio.ImageIO.write(image,"png",imageBytes);
        byte[] bytes=imageBytes.toByteArray();
        if(archive) {var output=new java.io.ByteArrayOutputStream();try(var zip=new java.util.zip.ZipOutputStream(output)) {zip.putNextEntry(new java.util.zip.ZipEntry("page.png"));zip.write(bytes);zip.closeEntry();}bytes=output.toByteArray();}
        var original=new FileParseArtifact(401L,7L,10L,400L,null,null,FileParseArtifactRole.INPUT,"retained-source",archive?"application/zip":"image/png",bytes.length,
                Sha256Digests.bytes(bytes),0,null,archive?null:2,archive?null:3,true,false,Map.of(),"SYSTEM",null,"retained-source",NOW);
        var source=new DebugFlowToolSources.Source(original,null,archive?null:2,archive?null:3,null);
        var preflight=new DebugFlowSourceAccess.Preflight(preclaim,selected.revision(),mock(io.saasforge.fileparsing.core.debug.FileParseVerifiedDebugSource.class),selected.targets(),null);
        when(access.preparePreclaim(child.lease().node(),job)).thenReturn(preflight);when(sources.resolve(preflight,selected,source.reference())).thenReturn(source);
        when(reader.read(child.lease(),preflight,selected,source.reference(),20*1024*1024)).thenReturn(new DebugFlowToolReader.Content(source,bytes));
        var values=new java.util.LinkedHashMap<String,Object>();values.put("source",source.reference());if(archive)values.put("memberOrder",0);
        var input=new FileParseToolInput(values,Map.of(),List.of());var permit=mock(FileParseResourcePermit.class);when(resources.tryAcquire(any(),eq(cpu),any())).thenReturn(permit);
        org.mockito.Mockito.doAnswer(call -> call.getArgument(1,Supplier.class).get()).when(runner).executeAdmitted(any(),any());
        when(writer.store(eq(child.lease()),eq(preflight),eq(source),any(),eq("preprocess"),any(),eq(20*1024*1024),any(),eq(0),eq(null),any(),any())).thenAnswer(call -> {
            var body=call.getArgument(5,byte[].class);var geometry=call.getArgument(7,io.saasforge.fileparsing.core.preprocess.FileParseAffineGeometry.class);
            var media=call.getArgument(11,FileParseDebugMedia.class);
            assertThat(media.width()).isEqualTo(2);assertThat(media.height()).isEqualTo(3);
            if(archive) {assertThat(geometry).isNull();assertThat(media.frame().kind()).isEqualTo(FileParseDebugMedia.FrameKind.SELF_FILE);assertThat(body).isEqualTo(imageBytes.toByteArray());}
            else {assertThat(geometry.sourceWidth()).isEqualTo(2);assertThat(geometry.sourceHeight()).isEqualTo(3);assertThat(media.frame().kind()).isEqualTo(FileParseDebugMedia.FrameKind.SOURCE_ARTIFACT);}
            return new FileParseDebugTechnicalFile(901L,child.debugRun().scope(),100L,101L,FileParseDebugPlan.Side.CANDIDATE,child.owner().sidePlanDigest(),"root-a","flow:1",HASH,HASH,
                    400L,401L,source.digest(),source.digest(),call.getArgument(3,Role.class),null,1901L,"debug-native",Sha256Digests.bytes(body),body.length,geometry,child.lease().executionRef(),NOW,0,null,1002L,media);
        });
        return new Context(child,preflight,selected,source,input,job,archive?new ZipMemberTool():new ImageNormalizeTool(),permit,archive);
    }
}
