package io.saasforge.fileparsing.adapter.capability;

import io.saasforge.fileparsing.core.layout.FileParseSavedOcrProjection;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;
import io.saasforge.ocr.adapter.provider.OcrGeometry;
import io.saasforge.ocr.domain.OcrLayout;
import io.saasforge.ocr.domain.OcrProviderResult;
import org.junit.jupiter.api.Test;
import java.util.List;
import java.util.Map;
import static org.assertj.core.api.Assertions.assertThat;

class FileParseSavedOcrProjectionTest {
    @Test
    void changedRulesReadSameRealProcessorRawWithoutCallingProviderOrWritingWorkspace() {
        var f = new OcrParsingTestFixture();
        f.nativeEvidencePayload = "{\"native\":[\"Old\",\"12.50\",\"New\",\"25.00\"]}";
        var blocks = new java.util.ArrayList<OcrLayout.Block>();
        String[] text = {"Old", "12.50", "New", "25.00"};
        for (int i = 0; i < 4; i++) blocks.add(new OcrLayout.Block("b" + i, OcrLayout.BlockKind.TEXT, text[i], .99,
                OcrGeometry.polygon(OcrGeometry.rectangle(i % 2 == 0 ? 10 : 40, i < 2 ? 10 : 50, 20, 10),
                        OcrLayout.Frame.INPUT_IMAGE, 100, 100), i, "/native/" + i));
        f.layout = new OcrLayout(1, "test", List.of(new OcrLayout.Page("page",100,100,null,blocks,List.of(),List.of())));
        f.ocr().execute(f.context(FileParseStageCode.EXTRACT, Map.of()));
        var raw = f.artifacts.stream().filter(a -> a.artifactRole() == FileParseArtifactRole.OCR_RAW).findFirst().orElseThrow();
        var saved = f.mapper.readValue(f.contents.get(raw.fileCode()).bytes(), OcrProviderResult.class);
        int providerCalls = f.requests.size(), writes = f.stored.size(), relations = f.relations.size(), artifacts = f.artifacts.size();
        var projection = new FileParseSavedOcrProjection(f.mapper);
        var old = projection.layout(saved, f.artifacts.getFirst(), raw.artifactId(), f.mapper.valueToTree(rules("Old")));
        var changed = projection.layout(saved, f.artifacts.getFirst(), raw.artifactId(), f.mapper.valueToTree(rules("New")));
        assertThat(old.value().at("/fields/amount").asText()).isEqualTo("12.50");
        assertThat(changed.value().at("/fields/amount").asText()).isEqualTo("25.00");
        assertThat(changed.evidence().getFirst().get("sourceArtifactId")).isEqualTo("100");
        assertThat(changed.issues()).isEmpty();
        java.util.stream.IntStream.range(0,60).parallel().forEach(index -> assertThat(projection.layout(saved,f.artifacts.getFirst(),raw.artifactId(),f.mapper.valueToTree(rules("Old"))).diagnostics())
                .isEqualTo(old.diagnostics())); // Independent invocations cannot consume each other's collection budget.

        assertThat(changed.value().has("diagnostics")).isFalse();
        assertThat(f.mapper.valueToTree(changed).path("diagnostics").path("entries").size()).isPositive();
        assertThat(f.mapper.valueToTree(changed).path("diagnostics").path("sourceArtifactId").asText()).isEqualTo("100");
        assertThat(projection.layout(saved, f.artifacts.getFirst(), raw.artifactId(), f.mapper.valueToTree(rules("Absent"))).issues())
                .anyMatch(issue -> issue.blocking() && issue.code().equals("REQUIRED_FIELD_MISSING"));
        var tampered=(tools.jackson.databind.node.ObjectNode)f.mapper.valueToTree(saved);
        tampered.set("nativeEvidence",f.mapper.valueToTree(new io.saasforge.ocr.domain.OcrNativeEvidence("test","1","recognize","{\"native\":[\"Old\",\"12.50\"]}")));
        var incomplete=f.mapper.treeToValue(tampered,OcrProviderResult.class);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> new FileParseSavedOcrProjection(f.mapper).layout(incomplete,f.artifacts.getFirst(),raw.artifactId(),f.mapper.valueToTree(rules("Old"))))
                .hasMessage("FILE_PARSE_LAYOUT_DIAGNOSTIC_SOURCE_INVALID");
        assertThat(f.requests).hasSize(providerCalls);
        assertThat(f.stored).hasSize(writes);
        assertThat(f.relations).hasSize(relations);
        assertThat(f.artifacts).hasSize(artifacts);
    }
    private static Map<String,Object> rules(String label) {
        return Map.of("version","v2","fields",List.of(Map.of("target","/amount","anchor",Map.of("text",label),
                "required",true,"direction","RIGHT")));
    }
}
