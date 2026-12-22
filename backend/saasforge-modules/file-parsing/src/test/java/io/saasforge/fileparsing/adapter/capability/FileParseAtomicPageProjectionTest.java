package io.saasforge.fileparsing.adapter.capability;

import io.saasforge.fileparsing.adapter.toolflow.extract.FileParseAtomicPageProjection;
import io.saasforge.fileparsing.core.quality.FileParseContentFailureReason;
import io.saasforge.fileparsing.core.workspace.FileParseArtifact;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;
import io.saasforge.ocr.adapter.provider.OcrGeometry;
import io.saasforge.ocr.domain.OcrField;
import io.saasforge.ocr.domain.OcrLayout;
import io.saasforge.ocr.domain.OcrNativeEvidence;
import io.saasforge.ocr.domain.OcrProviderResult;
import io.saasforge.ocr.domain.OcrTextBlock;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FileParseAtomicPageProjectionTest {
    final JsonMapper json=new JsonMapper();
    final FileParseAtomicPageProjection projection=new FileParseAtomicPageProjection(json);
    FileParseArtifact artifact(long id,long app,FileParseArtifactRole role,String type,byte[] bytes) {
        return new FileParseArtifact(id,7L,app,100L,null,400L,role,"controlled-"+id,type,bytes.length,io.saasforge.common.crypto.Sha256Digests.bytes(bytes),0,null,null,null,false,true,Map.of(),"SYSTEM",null,"actual-test-source",Instant.parse("2026-10-31T00:00:00Z"));
    }
    @Test void nativeProjectionReusesTheBoundedUtf8DecoderAndActualSourceReference() {
        byte[] text="actual native page text".getBytes(StandardCharsets.UTF_8);
        var source=artifact(31,10,FileParseArtifactRole.NATIVE_TEXT,"text/plain",text);
        var result=projection.nativeText(source,text);
        assertThat(result.candidate().path("text").asText()).isEqualTo("actual native page text");
        assertThat(result.candidate().at("/sourceReferences/0/artifactId").asText()).isEqualTo("31");
        assertThat(result.failure()).isNull();assertThat(result.digest()).hasSize(64);
        assertThatThrownBy(() -> projection.nativeText(source,new byte[]{(byte)0xff})).isInstanceOf(IllegalArgumentException.class);
    }
    @Test void lowQualityIsStillAConfirmedProjectionAndCannotBeConfusedWithContentFailure() {
        var raw=new OcrProviderResult("actual","text",List.of(new OcrField("amount","10",0.1)),List.of(new OcrTextBlock("short",0.1)),List.of(),List.of());
        var source=artifact(31,10,FileParseArtifactRole.PREPROCESS_PAGE,"image/png",new byte[]{1});
        var evidence=artifact(32,10,FileParseArtifactRole.OCR_RAW,"application/json",json.writeValueAsBytes(raw));
        var result=projection.ocr(raw,source,evidence);
        assertThat(result.failure()).isNull();assertThat(result.candidate().at("/fields/amount").asText()).isEqualTo("10");
        assertThat(result.candidate().at("/ocrSource/ocrArtifactId").asText()).isEqualTo("32");
        var foreign=artifact(33,20,FileParseArtifactRole.OCR_RAW,"application/json",json.writeValueAsBytes(raw));
        assertThatThrownBy(() -> projection.ocr(raw,source,foreign)).hasMessageContaining("FLOW_EXTRACTION_RAW_SOURCE_DRIFT");
    }
    @Test void layoutContentEvidenceAndAnUnverifiedRawPathRemainDifferentOutcomes() {
        var region=OcrGeometry.polygon(OcrGeometry.rectangle(10,10,20,10),OcrLayout.Frame.INPUT_IMAGE,100,100);
        var layout=new OcrLayout(1,"controlled",List.of(new OcrLayout.Page("page",100,100,null,
                List.of(new OcrLayout.Block("label",OcrLayout.BlockKind.TEXT,"Total",0.99,region,0,"/native/0")),List.of(),List.of())));
        var raw=new OcrProviderResult("actual","text",List.of(),List.of(),List.of(),List.of(),layout,new OcrNativeEvidence("controlled","1","recognize","{\"native\":[\"Total\"]}"));
        var source=artifact(31,10,FileParseArtifactRole.PREPROCESS_PAGE,"image/png",new byte[]{1});
        var evidence=artifact(32,10,FileParseArtifactRole.OCR_RAW,"application/json",json.writeValueAsBytes(raw));
        var rules=json.valueToTree(Map.of("version","v2","fields",List.of(Map.of("target","/amount","anchor",Map.of("text","Absent"),"required",true,"direction","RIGHT"))));
        var content=projection.layout(raw,source,evidence,rules);
        assertThat(content.failure().contentReasons()).containsExactly(FileParseContentFailureReason.FIELD_MISSING);
        assertThat(content.diagnostics()).isNotEmpty();
        var tampered=raw.withNativeEvidence(new OcrNativeEvidence("controlled","1","recognize","{\"native\":[]}"));
        var changedEvidence=artifact(34,10,FileParseArtifactRole.OCR_RAW,"application/json",json.writeValueAsBytes(tampered));
        assertThatThrownBy(() -> projection.layout(tampered,source,changedEvidence,rules)).isInstanceOf(IllegalArgumentException.class);
    }
}
