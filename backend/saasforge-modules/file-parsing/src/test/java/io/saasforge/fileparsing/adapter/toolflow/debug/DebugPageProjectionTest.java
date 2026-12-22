package io.saasforge.fileparsing.adapter.toolflow.debug;

import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.fileparsing.core.debug.FileParseDebugPlan;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords;
import io.saasforge.fileparsing.core.debug.FileParseDebugTechnicalFile;
import io.saasforge.fileparsing.core.preprocess.FileParseAffineGeometry;
import io.saasforge.fileparsing.core.workspace.FileParseArtifact;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;
import io.saasforge.fileparsing.port.FileParseDebugOutputFilePort.Role;
import io.saasforge.ocr.domain.OcrProviderResult;
import io.saasforge.ocr.domain.OcrTextBlock;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DebugPageProjectionTest {
    static final String HASH="a".repeat(64);
    static final Instant NOW=Instant.parse("2026-10-31T00:00:00Z");
    static final tools.jackson.databind.json.JsonMapper JSON=JsonContractSupport.strictMapper();
    final DebugPageProjection projection=new DebugPageProjection(JSON);
    @Test void derivedNativeTextUsesActualDebugFileReferencesAndVerifiedBytes() {
        byte[] bytes="saved native text".getBytes(StandardCharsets.UTF_8);
        var text=file(201,Role.INPUT_TEXT,bytes,null,null,FileParseDebugPlan.Side.CANDIDATE);
        var result=projection.nativeText(original(),text,bytes);
        assertThat(result.candidate().path("text").asString()).isEqualTo("saved native text");
        assertThat(result.candidate().path("sourceReferences").get(0).path("debugTechnicalFileId").asString()).isEqualTo(text.id().toString());
        assertThat(result.candidate().path("sourceReferences").get(0).has("artifactId")).isFalse();
        assertThat(result.digest()).isEqualTo(projection.nativeText(original(),text,bytes).digest());
        assertThatThrownBy(() -> projection.nativeText(original(),text,"changed".getBytes(StandardCharsets.UTF_8)))
                .hasMessage("DEBUG_FLOW_PROJECTION_BODY_DRIFT");
    }
    @Test void ocrProjectionPreservesRealDebugGeometryAndNeverInventsAProductionRawArtifact() {
        var image=file(201,Role.INPUT_PNG,new byte[]{1},null,new FileParseAffineGeometry(100,200,50,100,2,0,0,2,0,0),FileParseDebugPlan.Side.CANDIDATE);
        var raw=raw();
        var saved=file(202,Role.OCR_RAW,JsonContractSupport.canonicalJson(JSON.valueToTree(raw)).getBytes(StandardCharsets.UTF_8),image,null,FileParseDebugPlan.Side.CANDIDATE);
        var result=projection.ocr(original(),image,saved,raw);
        assertThat(result.candidate().path("ocrSource").path("sourceArtifactId").asString()).isEqualTo("101");
        assertThat(result.candidate().path("ocrSource").path("debugRawFileId").asString()).isEqualTo(saved.fileId().toString());
        assertThat(result.candidate().path("ocrSource").path("debugInputFileId").asString()).isEqualTo(image.fileId().toString());
        assertThat(result.candidate().path("ocrSource").path("outputToSource")).isEqualTo(JSON.valueToTree(image.geometry()));
        assertThat(result.candidate().path("ocrSource").has("ocrArtifactId")).isFalse();
        assertThat(result.candidate().path("textBlocks").get(0).asString()).isEqualTo("actual returned text");
        var wrongSide=file(203,Role.OCR_RAW,JsonContractSupport.canonicalJson(JSON.valueToTree(raw)).getBytes(StandardCharsets.UTF_8),image,null,FileParseDebugPlan.Side.BASELINE);
        assertThatThrownBy(() -> projection.ocr(original(),image,wrongSide,raw)).hasMessage("DEBUG_FLOW_PROJECTION_OWNER_DRIFT");
        assertThatThrownBy(() -> projection.ocr(original(),image,saved,new OcrProviderResult("different","text",List.of(),List.of(),List.of(),List.of())))
                .hasMessage("DEBUG_FLOW_PROJECTION_BODY_DRIFT");
    }
    @Test void aiProjectionChecksTheSavedNativeResponseAndActualSchema() {
        var response=new io.saasforge.ai.port.AiModelResponse("returned",JSON.readTree("{\"total\":42}"),1,2);
        var saved=file(202,Role.AI_RAW,JsonContractSupport.canonicalJson(JSON.valueToTree(response)).getBytes(StandardCharsets.UTF_8),null,null,FileParseDebugPlan.Side.CANDIDATE);
        var schema=JSON.readTree("{\"type\":\"object\",\"properties\":{\"total\":{\"type\":\"number\"}},\"required\":[\"total\"],\"additionalProperties\":false}");
        assertThat(projection.ai(original(),null,saved,response,schema).candidate()).isEqualTo(response.output());
        assertThatThrownBy(() -> projection.ai(original(),null,saved,response,JSON.readTree("{\"type\":\"object\",\"required\":[\"missing\"]}")))
                .hasMessage("FLOW_AI_OUTPUT_SCHEMA_INVALID");
    }
    @Test void layoutPreservesDebugEvidenceAndOnlyVerifiedContentProblemsAllowFallback() {
        var blocks=new java.util.ArrayList<io.saasforge.ocr.domain.OcrLayout.Block>();
        for(int index=0;index<2;index++)blocks.add(new io.saasforge.ocr.domain.OcrLayout.Block("b"+index,
                io.saasforge.ocr.domain.OcrLayout.BlockKind.TEXT,index==0?"Label":"25.00",0.99,
                io.saasforge.ocr.adapter.provider.OcrGeometry.polygon(io.saasforge.ocr.adapter.provider.OcrGeometry.rectangle(10+40*index,10,20,10),
                        io.saasforge.ocr.domain.OcrLayout.Frame.INPUT_IMAGE,100,200),index,"/native/"+index));
        var layout=new io.saasforge.ocr.domain.OcrLayout(1,"controlled",List.of(
                new io.saasforge.ocr.domain.OcrLayout.Page("page",100,200,null,blocks,List.of(),List.of())));
        var raw=new OcrProviderResult("returned","text",List.of(),List.of(),List.of(),List.of(),layout,
                new io.saasforge.ocr.domain.OcrNativeEvidence("controlled","1","recognize","{\"native\":[\"Label\",\"25.00\"]}"));
        var saved=file(202,Role.OCR_RAW,JsonContractSupport.canonicalJson(JSON.valueToTree(raw)).getBytes(StandardCharsets.UTF_8),null,null,FileParseDebugPlan.Side.CANDIDATE);
        var rules=JSON.valueToTree(Map.of("version","v2","fields",List.of(Map.of("target","/amount","anchor",Map.of("text","Label"),"required",true,"direction","RIGHT"))));
        var image=file(204,Role.INPUT_PNG,new byte[]{1},null,new FileParseAffineGeometry(100,200,100,200,1,0,0,1,0,0),FileParseDebugPlan.Side.CANDIDATE);
        var derivedRaw=file(205,Role.OCR_RAW,JsonContractSupport.canonicalJson(JSON.valueToTree(raw)).getBytes(StandardCharsets.UTF_8),image,null,FileParseDebugPlan.Side.CANDIDATE);
        var framed=projection.layout(original(),image,derivedRaw,raw,rules);
        assertThat(framed.fieldEvidence().getFirst().get("outputToSource")).isInstanceOf(Map.class);
        tools.jackson.databind.JsonNode outputFrame=JSON.valueToTree(framed.fieldEvidence().getFirst().get("outputToSource"));
        assertThat(outputFrame).isEqualTo(JSON.valueToTree(image.geometry()));
        assertThat(framed.diagnostics().get("outputToSource")).isInstanceOf(Map.class);
        var result=projection.layout(original(),null,saved,raw,rules);
        assertThat(result.candidate().at("/fields/amount").asString()).isEqualTo("25.00");
        assertThat(result.fieldEvidence().getFirst().get("debugRawFileId")).isEqualTo(saved.fileId().toString());
        assertThat(result.failure()).isNull();
        var absent=JSON.valueToTree(Map.of("version","v2","fields",List.of(Map.of("target","/amount","anchor",Map.of("text","Absent"),"required",true,"direction","RIGHT"))));
        assertThat(projection.layout(original(),null,saved,raw,absent).failure().contentReasons()).containsExactly(
                io.saasforge.fileparsing.core.quality.FileParseContentFailureReason.FIELD_MISSING);
        assertThatThrownBy(() -> projection.layout(original(),null,saved,raw,JSON.createObjectNode())).hasMessage("FILE_PARSE_LAYOUT_INVALID_RULES");
        var noEvidence=new OcrProviderResult(raw.providerRequestId(),raw.documentType(),raw.fields(),raw.textBlocks(),raw.tables(),raw.warnings(),layout);
        var unverified=file(203,Role.OCR_RAW,JsonContractSupport.canonicalJson(JSON.valueToTree(noEvidence)).getBytes(StandardCharsets.UTF_8),null,null,FileParseDebugPlan.Side.CANDIDATE);
        assertThatThrownBy(() -> projection.layout(original(),null,unverified,noEvidence,absent)).hasMessage("FILE_PARSE_LAYOUT_NATIVE_EVIDENCE_UNAVAILABLE");
    }
    @Test void independentImageCoordinatesUseTheActualFileFrameAndDimensions() {
        var media=new io.saasforge.fileparsing.core.debug.FileParseDebugMedia("image/png",2,3,
                new io.saasforge.fileparsing.core.debug.FileParseDebugMedia.Frame(io.saasforge.fileparsing.core.debug.FileParseDebugMedia.FrameKind.SELF_FILE,null,null));
        var image=file(201,Role.INPUT_PNG,new byte[]{1},null,null,FileParseDebugPlan.Side.CANDIDATE,media);
        var raw=raw();var saved=file(202,Role.OCR_RAW,JsonContractSupport.canonicalJson(JSON.valueToTree(raw)).getBytes(StandardCharsets.UTF_8),image,null,FileParseDebugPlan.Side.CANDIDATE);
        var source=projection.ocr(original(),image,saved,raw).candidate().path("ocrSource");
        assertThat(source.path("width").intValue()).isEqualTo(2);assertThat(source.path("height").intValue()).isEqualTo(3);
        assertThat(source.path("debugCoordinateFrameFileId").asString()).isEqualTo(image.fileId().toString());
        assertThat(source.has("outputToSource")).isFalse();assertThat(source.path("sourceArtifactId").asString()).isEqualTo("101");
    }
    @Test void derivedCsvAndJsonRetainTheirActualNativeContentTypes() {
        for(var role:List.of(Role.INPUT_JSON,Role.INPUT_CSV)) {
            var bytes=(role==Role.INPUT_JSON?"{\"field\":1}":"field\n1").getBytes(StandardCharsets.UTF_8);
            var file=file(201,role,bytes,null,null,FileParseDebugPlan.Side.CANDIDATE);
            var result=projection.nativeText(original(),file,bytes);
            assertThat(result.candidate().path("sourceReferences").get(0).path("debugTechnicalFileId").asString()).isEqualTo("201");
            assertThat(result.failure()).isNull();
        }
    }
    private static OcrProviderResult raw() {
        return new OcrProviderResult("controlled-return","text",List.of(),List.of(new OcrTextBlock("actual returned text",0.9)),List.of(),List.of());
    }
    private static FileParseArtifact original() {
        return new FileParseArtifact(101L,7L,10L,400L,null,300L,FileParseArtifactRole.PREPROCESS_PAGE,"original-image","image/png",1,HASH,
                0,null,100,200,true,false,Map.of(),"SYSTEM",null,"source-fixture",NOW);
    }
    private static FileParseDebugTechnicalFile file(long id,Role role,byte[] bytes,FileParseDebugTechnicalFile parent,
            FileParseAffineGeometry geometry,FileParseDebugPlan.Side side) {
        return file(id,role,bytes,parent,geometry,side,null);
    }
    private static FileParseDebugTechnicalFile file(long id,Role role,byte[] bytes,FileParseDebugTechnicalFile parent,
            FileParseAffineGeometry geometry,FileParseDebugPlan.Side side,io.saasforge.fileparsing.core.debug.FileParseDebugMedia media) {
        return new FileParseDebugTechnicalFile(id,new FileParseDebugRecords.Scope(7L,10L),800L,802L,side,HASH,"root-a","flow:1",HASH,HASH,
                400L,101L,HASH,parent==null?HASH:parent.digest(),role,parent==null?null:parent.id(),id+1000,"debug-file-"+id,
                Sha256Digests.bytes(bytes),bytes.length,geometry,"async-job:900/attempt:1",NOW,0,role==Role.AI_RAW?456L:null,301L,media);
    }
}
