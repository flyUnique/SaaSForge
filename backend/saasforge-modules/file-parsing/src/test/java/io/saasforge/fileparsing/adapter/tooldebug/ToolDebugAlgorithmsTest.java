package io.saasforge.fileparsing.adapter.tooldebug;

import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.fileparsing.adapter.capability.FileParseImageNormalizer;
import io.saasforge.fileparsing.adapter.capability.FileParsePdfInspector;
import io.saasforge.fileparsing.adapter.capability.FileParseZipInspector;
import io.saasforge.fileparsing.adapter.preprocess.LocalCropPreprocessOperation;
import io.saasforge.fileparsing.adapter.preprocess.LocalImagePreprocessOperation;
import io.saasforge.fileparsing.adapter.preprocess.PdfBoxNativeTextPreprocessOperation;
import io.saasforge.fileparsing.adapter.preprocess.PdfBoxPreprocessOperation;
import io.saasforge.fileparsing.adapter.preprocess.PdfInspectPreprocessOperation;
import io.saasforge.fileparsing.adapter.preprocess.ZipMemberPreprocessOperation;
import io.saasforge.fileparsing.adapter.toolflow.extract.FileParseExtractionTools;
import io.saasforge.fileparsing.adapter.toolflow.preprocess.FileParsePreprocessTools;
import io.saasforge.fileparsing.adapter.toolflow.transform.ProjectionTransformTool;
import io.saasforge.fileparsing.adapter.toolflow.transform.NormalizeCandidateTool;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.preprocess.FileParsePreprocessRegistry;
import io.saasforge.fileparsing.core.tooldebug.ToolDebugRecords;
import io.saasforge.fileparsing.core.tooldebug.ToolDebugScope;
import io.saasforge.fileparsing.core.transform.FileParseProjectionInput;
import io.saasforge.fileparsing.core.transform.FileParseProjectionTransformRegistry;
import io.saasforge.fileparsing.port.FileParseWorkloadGuard;
import io.saasforge.fileparsing.port.tooldebug.ToolDebugContext;
import io.saasforge.fileparsing.port.toolflow.FileParseTool;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import javax.imageio.ImageIO;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ToolDebugAlgorithmsTest {
    private static final tools.jackson.databind.ObjectMapper JSON=JsonContractSupport.strictMapper();
    private static final Instant NOW=Instant.parse("2026-11-06T00:00:00Z");
    private static final FileParseProjectionTransformRegistry TRANSFORMS=FileParseProjectionTransformRegistry.builtins(JSON);
    static BuiltinToolDebugOperations.Dependencies ports() {
        var preprocess=new FileParsePreprocessRegistry(List.of(new PdfInspectPreprocessOperation(new FileParsePdfInspector()),new PdfBoxNativeTextPreprocessOperation(),
                new PdfBoxPreprocessOperation(false,FileParseWorkloadGuard.unlimited()),new LocalImagePreprocessOperation(new FileParseImageNormalizer()),new LocalCropPreprocessOperation(),new ZipMemberPreprocessOperation(new FileParseZipInspector())));
        return new BuiltinToolDebugOperations.Dependencies(preprocess,TRANSFORMS,null,null,synchronousCalls(),null,null,null,null,null,null,null,null,null,null,null,null,null,null,JSON);
    }
    static io.saasforge.fileparsing.application.scheduling.FileParseResourceCalls synchronousCalls() {
        var calls=mock(io.saasforge.fileparsing.application.scheduling.FileParseResourceCalls.class);
        when(calls.executeAdmitted(any(),any())).thenAnswer(call->((java.util.function.Supplier<?>)call.getArgument(1)).get());return calls;
    }
    @Test void oldCandidateProtocolRejectsIndependentDebugReferences() {
        assertThatThrownBy(() -> new FileParseProjectionInput.Candidate("page:0",List.of("tool-debug-artifact:123/candidate"),JSON.createObjectNode()))
                .isInstanceOf(IllegalArgumentException.class);
    }
    static io.saasforge.fileparsing.core.toolflow.tool.FileParseToolRegistry catalog() {
        var registrations=new java.util.ArrayList<FileParseTool>(); registrations.addAll(FileParsePreprocessTools.defaults());
        registrations.addAll(FileParseExtractionTools.defaults()); registrations.add(new NormalizeCandidateTool());
        registrations.add(new io.saasforge.fileparsing.adapter.toolflow.expression.ExpressionEvalTool());
        for(var transform:TRANSFORMS.list())registrations.add(new ProjectionTransformTool(transform.code(),TRANSFORMS,transform.code(),transform.exactVersion()));
        return new io.saasforge.fileparsing.core.toolflow.tool.FileParseToolRegistry(registrations);
    }
    @Test void allSeventeenOperationsUseTheExactRegisteredDescriptor() {
        var catalog=catalog();var tools=BuiltinToolDebugOperations.create(catalog,ports());
        assertThat(tools).hasSize(17);assertThat(tools).allSatisfy(operation -> {
            var descriptor=operation.descriptor();assertThat(descriptor.version()).isEqualTo("1");
            assertThat(descriptor).isEqualTo(catalog.require(descriptor.code(),descriptor.version()).descriptor());
        });
    }
    @Test void standaloneNormalizationInvokesTheExactRegisteredToolObject() {
        var input=JSON.readTree("{\"candidate\":{\"value\":\"  text  \"}}");
        var registered=org.mockito.Mockito.spy(new NormalizeCandidateTool());
        var result=ToolDebugLocalOperations.execute(ports(),registered,context("candidate.normalize",input,null,null),input,JSON.createObjectNode(),JSON.createObjectNode());
        org.mockito.Mockito.verify(registered).execute(any(),any());
        assertThat(result.at("/projection/candidates/0/value/value").asString()).isEqualTo("text");
        assertThat(result.at("/projection/source/artifacts/0/toolDebugArtifactId").asString()).isEqualTo("301");
    }
    @Test void debugRegistryInvokesTheExactSelectedCatalogInstance() {
        var tool=org.mockito.Mockito.spy(new NormalizeCandidateTool());var catalog=new io.saasforge.fileparsing.core.toolflow.tool.FileParseToolRegistry(List.of(tool));
        var p=ports();var resources=mock(io.saasforge.fileparsing.port.FileParseResourceAdmission.class);
        var calls=mock(io.saasforge.fileparsing.application.scheduling.FileParseResourceCalls.class);
        when(resources.tryAcquire(any(),any(),any())).thenAnswer(call->new io.saasforge.fileparsing.application.scheduling.FileParseResourcePermit(801L,802L,call.getArgument(0),"permit",call.getArgument(2),((Instant)call.getArgument(2)).plusSeconds(30)));
        when(calls.executeAdmitted(any(),any())).thenAnswer(call->((java.util.function.Supplier<?>)call.getArgument(1)).get());
        var deps=new BuiltinToolDebugOperations.Dependencies(p.preprocess(),p.transforms(),resources,ToolDebugNativeOperationsTest.POLICY,calls,p.ocrTargets(),p.ocrProfiles(),p.ocrFacts(),p.ocr(),p.aiTargets(),p.useCases(),p.requests(),p.aiFacts(),p.ai(),p.compiler(),p.evaluator(),p.expressionProviders(),p.ocrIdentityLookup(),p.aiIdentityLookup(),JSON);
        var operations=new io.saasforge.fileparsing.port.tooldebug.ToolDebugOperationRegistry(BuiltinToolDebugOperations.create(catalog,deps),catalog);
        var input=JSON.readTree("{\"candidate\":{\"value\":\"  text  \"}}");var execution=operations.freeze(ToolDebugNativeOperationsTest.user(),"candidate.normalize","1",input,JSON.createObjectNode(),JSON.createObjectNode());
        var context=context("candidate.normalize",input,null,null);var scope=new ToolDebugScope(7L,10L,88L);
        var job=io.saasforge.asynctask.core.AsyncJob.create(7L,10L,501L,new io.saasforge.asynctask.core.AsyncJobRequester(io.saasforge.security.PrincipalType.SYS_USER,88L),"tool-debug","TOOL_DEBUG","101",Map.of(),1,null,io.saasforge.asynctask.core.AsyncJobTriggerMode.SCHEDULED,0,java.time.Duration.ofSeconds(60),null,NOW);job.markRunning(NOW);
        String digest=tool.descriptor().implementationDigest();
        when(context.job()).thenReturn(job);when(context.run()).thenReturn(new ToolDebugRecords.Run(101L,scope,201L,"candidate.normalize","1",digest,"key",JSON.createObjectNode(),"b".repeat(64),501L,ToolDebugRecords.State.RUNNING,NOW,NOW.plusSeconds(60),NOW,null,null,null,1,0,null,null,null));
        var output=operations.execute(context,input,JSON.createObjectNode(),execution);
        assertThat(output.at("/projection/candidates/0/value/value").asString()).isEqualTo("text");org.mockito.Mockito.verify(tool).execute(any(),any());
    }
    @Test void typedUnknownFailureFromTheRealToolRemainsUnknown() {
        var input=JSON.readTree("{\"candidate\":{\"value\":1}}");var tool=org.mockito.Mockito.spy(new NormalizeCandidateTool());
        var failure=new io.saasforge.fileparsing.core.toolflow.tool.FileParseToolResult.Failure(io.saasforge.fileparsing.core.toolflow.tool.FileParseToolResult.FailureKind.UNKNOWN,"CONTROLLED_UNKNOWN",java.util.Set.of(),List.of());
        org.mockito.Mockito.doReturn(new io.saasforge.fileparsing.core.toolflow.tool.FileParseToolResult(null,List.of(),List.of(),failure)).when(tool).execute(any(),any());
        assertThatThrownBy(()->ToolDebugLocalOperations.execute(ports(),tool,context("candidate.normalize",input,null,null),input,JSON.createObjectNode(),JSON.createObjectNode()))
                .hasFieldOrPropertyWithValue("kind",io.saasforge.fileparsing.core.toolflow.tool.FileParseToolResult.FailureKind.UNKNOWN);
    }
    @Test void cleanAndMapUseTheRegisteredAlgorithmsWithLosslessValuesAndIndependentTestProvenance() {
        var input=JSON.readTree("{\"candidate\":{\"name\":\"  Jane  \",\"amount\":900719925474099312345,\"rate\":0.12345678901234567890123456789}}");
        var context=context("builtin.clean",input,null,null);
        var cleanTool=org.mockito.Mockito.spy(new ProjectionTransformTool("builtin.clean",TRANSFORMS,"builtin.clean","1"));
        var clean=ToolDebugLocalOperations.execute(ports(),cleanTool,context,input,JSON.readTree("{\"rules\":{\"version\":\"v1\",\"trim\":true}}"),JSON.createObjectNode());
        assertThat(clean.at("/projection/candidates/0/value/name").asString()).isEqualTo("Jane");
        assertThat(clean.at("/projection/candidates/0/value/amount").bigIntegerValue().toString()).isEqualTo("900719925474099312345");
        assertThat(clean.at("/projection/candidates/0/value/rate").decimalValue().toPlainString()).isEqualTo("0.12345678901234567890123456789");
        assertThat(clean.at("/projection/source/artifacts/0").has("artifactId")).isFalse();assertThat(clean.at("/projection/source/artifacts/0/toolDebugArtifactId").asString()).isEqualTo("301");
        var stored=org.mockito.ArgumentCaptor.forClass(byte[].class);org.mockito.Mockito.verify(context).store(org.mockito.ArgumentMatchers.eq("EVIDENCE"),org.mockito.ArgumentMatchers.eq("application/json"),stored.capture());
        assertThat(JSON.readTree(stored.getValue()).at("/inputSlots/0/sourcePointer").asString()).isEqualTo("/candidate");
        org.mockito.Mockito.verify(cleanTool).execute(any(),any());
        var mapTool=org.mockito.Mockito.spy(new ProjectionTransformTool("builtin.map",TRANSFORMS,"builtin.map","1"));
        var mapped=ToolDebugLocalOperations.execute(ports(),mapTool,context,input,
                JSON.readTree("{\"rules\":{\"version\":\"v1\",\"fields\":[{\"source\":\"/amount\",\"target\":\"/total\",\"type\":\"integer\"}]}}"),JSON.createObjectNode());
        assertThat(mapped.at("/projection/candidates/0/value/total").bigIntegerValue().toString()).isEqualTo("900719925474099312345");
        org.mockito.Mockito.verify(mapTool).execute(any(),any());
    }
    @Test void aggregateCollectAndNormalizeUseRealValuesWithoutForgingSourceArtifactIds() {
        var input=JSON.readTree("{\"candidates\":[{\"a\":1},{\"b\":2}]}");var context=context("builtin.aggregate",input,null,null);
        var aggregateTool=org.mockito.Mockito.spy(new ProjectionTransformTool("builtin.aggregate",TRANSFORMS,"builtin.aggregate","1"));
        var aggregate=ToolDebugLocalOperations.execute(ports(),aggregateTool,context,input,JSON.createObjectNode(),JSON.createObjectNode());
        assertThat(aggregate.at("/projection/candidates/0/value")).isEqualTo(JSON.readTree("{\"a\":1,\"b\":2}"));
        org.mockito.Mockito.verify(aggregateTool).execute(any(),any());
        var collectTool=org.mockito.Mockito.spy(new io.saasforge.fileparsing.adapter.toolflow.extract.CollectPagesTool());
        var collect=ToolDebugLocalOperations.execute(ports(),collectTool,context,input,JSON.createObjectNode(),JSON.createObjectNode());
        assertThat(collect.path("extractedCandidate").path("pages")).hasSize(2);assertThat(collect.path("sourceArtifactIds")).isEmpty();
        org.mockito.Mockito.verify(collectTool).execute(any(),any());
        var normalInput=JSON.readTree("{\"candidate\":{\"value\":\"  text  \"}}");var normalized=ToolDebugLocalOperations.execute(ports(),new NormalizeCandidateTool(),context("candidate.normalize",normalInput,null,null),normalInput,JSON.createObjectNode(),JSON.createObjectNode());
        assertThat(normalized.at("/projection/candidates/0/value/value").asString()).isEqualTo("text");
    }
    @Test void suppliedProductionOrGoldenReferencesAreRejectedInsteadOfBeingRewritten() {
        var input=JSON.readTree("{\"candidate\":{\"sourceRefs\":[\"artifact:99\"]}}");
        assertThatThrownBy(()->ToolDebugLocalOperations.execute(ports(),new NormalizeCandidateTool(),context("candidate.normalize",input,null,null),input,JSON.createObjectNode(),JSON.createObjectNode()))
                .hasMessage("TOOL_DEBUG_TEST_SOURCE_REFERENCE_FORBIDDEN");
    }
    @Test void sixFileOperationsExecuteTheirActualRegisteredAtomicImplementation() throws Exception {
        byte[] pdf;try(var document=new PDDocument();var output=new ByteArrayOutputStream()){document.addPage(new PDPage());document.save(output);pdf=output.toByteArray();}
        var image=new ByteArrayOutputStream();ImageIO.write(new BufferedImage(20,10,BufferedImage.TYPE_INT_RGB),"png",image);
        var archive=new ByteArrayOutputStream();try(var zip=new ZipOutputStream(archive)){zip.putNextEntry(new ZipEntry("one.txt"));zip.write("hello".getBytes(java.nio.charset.StandardCharsets.UTF_8));zip.closeEntry();}
        for(var actual:FileParsePreprocessTools.defaults()) {
            var tool=org.mockito.Mockito.spy(actual);String code=tool.descriptor().code();byte[] bytes=code.startsWith("pdf.")?pdf:code.equals("zip.member")?archive.toByteArray():image.toByteArray();
            String type=code.startsWith("pdf.")?"application/pdf":code.equals("zip.member")?"application/zip":"image/png";
            var input=JSON.readTree(code.equals("zip.member")?"{\"memberOrder\":0}":"{\"pageIndex\":0}");
            var parameters=JSON.readTree(code.equals("region.crop")?"{\"rectangle\":{\"x\":0,\"y\":0,\"width\":0.5,\"height\":1}}":"{}");
            var result=ToolDebugLocalOperations.execute(ports(),tool,context(code,input,bytes,type),input,parameters,JSON.createObjectNode());
            org.mockito.Mockito.verify(tool).execute(any(),any());
            if(code.equals("pdf.inspect")) {assertThat(result.path("pageCount").intValue()).isEqualTo(1);assertThat(result.at("/source/toolDebugArtifactId").asString()).isNotBlank();}
            else {assertThat(result.path("artifact").path("toolDebugArtifactId").asString()).isNotBlank();assertThat(result.path("artifact").has("artifactId")).isFalse();}
        }
    }
    @Test void nativeTextUsesTheSameDefaultAndExplicitPageAsTheRegisteredInput() throws Exception {
        verifyPdfPages(new io.saasforge.fileparsing.adapter.toolflow.preprocess.PdfNativeTextTool());
    }
    @Test void renderUsesTheSameDefaultAndExplicitPageAsTheRegisteredInput() throws Exception {
        verifyPdfPages(new io.saasforge.fileparsing.adapter.toolflow.preprocess.PdfRenderTool());
    }
    private void verifyPdfPages(FileParseTool actual) throws Exception {
        byte[] pdf;
        try(var document=new PDDocument();var out=new ByteArrayOutputStream()) {
            for(int n=0;n<2;n++) {
                var page=new PDPage(new org.apache.pdfbox.pdmodel.common.PDRectangle(n==0?200:100,n==0?100:200));document.addPage(page);
                try(var stream=new org.apache.pdfbox.pdmodel.PDPageContentStream(document,page)) {
                    stream.beginText();stream.setFont(new org.apache.pdfbox.pdmodel.font.PDType1Font(org.apache.pdfbox.pdmodel.font.Standard14Fonts.FontName.HELVETICA),12);
                    stream.newLineAtOffset(10,40);stream.showText(n==0?"first-page":"second-page");stream.endText();
                }
            }
            document.save(out);pdf=out.toByteArray();
        }
        for(int index=0;index<2;index++) {
            var input=index==0?JSON.createObjectNode():JSON.createObjectNode().put("pageIndex",1);
            var tool=org.mockito.Mockito.spy(actual);var context=context(tool.descriptor().code(),input,pdf,"application/pdf");
            org.assertj.core.api.Assertions.assertThatCode(()->ToolDebugLocalOperations.execute(ports(),tool,context,input,JSON.createObjectNode(),JSON.createObjectNode())).doesNotThrowAnyException();
            var received=org.mockito.ArgumentCaptor.forClass(io.saasforge.fileparsing.core.toolflow.tool.FileParseToolInput.class);
            org.mockito.Mockito.verify(tool).execute(received.capture(),any());
            assertThat(JSON.valueToTree(received.getValue().values()).at("/page/pageIndex").intValue()).isEqualTo(index);
            var bytes=org.mockito.ArgumentCaptor.forClass(byte[].class);
            org.mockito.Mockito.verify(context).store(org.mockito.ArgumentMatchers.eq(tool instanceof io.saasforge.fileparsing.adapter.toolflow.preprocess.PdfNativeTextTool?"NATIVE_TEXT":"PREPARED"),anyString(),bytes.capture());
            if(tool instanceof io.saasforge.fileparsing.adapter.toolflow.preprocess.PdfNativeTextTool)
                assertThat(new String(bytes.getValue(),java.nio.charset.StandardCharsets.UTF_8)).isEqualTo(index==0?"first-page":"second-page");
            else {
                var rendered=ImageIO.read(new java.io.ByteArrayInputStream(bytes.getValue()));
                assertThat(rendered).isNotNull();assertThat(rendered.getWidth()>rendered.getHeight()).isEqualTo(index==0);
            }
        }
    }
    @Test void nativeAndPageInspectionUseActualUploadedText() {
        var input=JSON.createObjectNode();var bytes="hello native".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        for(var actual:FileParseExtractionTools.defaults()) if(List.of("document.native-extract","document.inspect-page").contains(actual.descriptor().code())) {
            var tool=org.mockito.Mockito.spy(actual);var result=ToolDebugLocalOperations.execute(ports(),tool,context(tool.descriptor().code(),input,bytes,"text/plain"),input,JSON.createObjectNode(),JSON.createObjectNode());
            org.mockito.Mockito.verify(tool).execute(any(),any());
            if(tool.descriptor().code().equals("document.native-extract"))assertThat(result.path("candidate").path("text").asString()).isEqualTo("hello native");
            else assertThat(result.path("nativeTextLength").intValue()).isEqualTo(12);
        }
    }
    static ToolDebugContext context(String code,JsonNode input,byte[] actual,String contentType) {
        var context=mock(ToolDebugContext.class);var scope=new ToolDebugScope(7L,10L,88L);var bytes=actual==null?CanonicalJson.toCanonicalBytes(input):actual;
        var file=new ToolDebugRecords.FileInput(301L,401L,"file-401","input",contentType==null?"application/json":contentType,bytes.length,Sha256Digests.bytes(bytes));
        when(context.inputFile()).thenReturn(Optional.of(file));when(context.readFile(file)).thenReturn(bytes);
        when(context.run()).thenReturn(new ToolDebugRecords.Run(101L,scope,201L,code,"2","a".repeat(64),"key",JSON.createObjectNode(),"b".repeat(64),501L,ToolDebugRecords.State.RUNNING,NOW,NOW.plusSeconds(300),NOW,null,null,null,1,0,NOW.plusSeconds(3600),null,null));
        var ids=new AtomicLong(600);
        when(context.store(anyString(),anyString(),any(byte[].class))).thenAnswer(call->{byte[] body=call.getArgument(2);long id=ids.incrementAndGet();return new ToolDebugRecords.Artifact(id,scope,201L,101L,call.getArgument(0),null,id+1000,"output-"+id,"output",call.getArgument(1),body.length,Sha256Digests.bytes(body),"async-job:501",NOW);});
        return context;
    }
}
