package io.saasforge.fileparsing.adapter.capability;

import io.saasforge.fileparsing.core.layout.LayoutFieldExtractionEngine;
import io.saasforge.fileparsing.core.quality.FileParseContentFailureException;
import io.saasforge.fileparsing.core.quality.FileParseContentFailureReason;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.stage.FileParseStageExecutionException;
import io.saasforge.fileparsing.core.workspace.FileParseArtifact;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;
import io.saasforge.fileparsing.port.FileParseArtifactContent;
import io.saasforge.fileparsing.port.FileParseWorkloadGuard;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.pdfbox.pdmodel.graphics.image.LosslessFactory;
import org.apache.pdfbox.pdmodel.graphics.state.RenderingMode;
import org.junit.jupiter.api.Test;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DocumentPdfLayoutExtractProcessorTest {
    @Test
    void appliesV2RulesToDoubleColumnsAndBindsFieldsToPrivatePdfBlocks() throws IOException {
        var fixture = fixture(0);
        var result = processor(fixture).execute(fixture.context(FileParseStageCode.EXTRACT, rules()));
        var candidate = fixture.mapper.valueToTree(result.safePayload().get("extractedCandidate"));
        assertThat(candidate.at("/fields/left").asText()).isEqualTo("125");
        assertThat(candidate.at("/fields/right").asText()).isEqualTo("842");

        var evidence = fixture.artifacts.stream().filter(a -> a.artifactRole() == FileParseArtifactRole.EVIDENCE).findFirst().orElseThrow();
        var layout = fixture.mapper.readTree(fixture.contents.get(evidence.fileCode()).bytes());
        assertThat(layout.path("schema").asText()).isEqualTo("pdf-native-layout-v1");
        assertThat(layout.path("pageIndex").intValue()).isZero();
        assertThat(layout.path("blocks")).hasSize(4);
        assertThat(evidence.restricted()).isTrue();
        assertThat(evidence.safeSummary()).containsEntry("sourceArtifactId", "100").containsEntry("pdfArtifactId", "90");
        var field = candidate.at("/fieldEvidence/1");
        assertThat(field.path("layoutEvidenceArtifactId").asText()).isEqualTo(evidence.artifactId().toString());
        assertThat(field.path("pdfArtifactId").asText()).isEqualTo("90");
        var source = field.at("/sources/0");
        assertThat(layout.at(source.path("providerPath").asText()).path("text").asText()).isEqualTo("842");
        assertThat(source.at("/region/normalizedPolygon/0/x").doubleValue()).isGreaterThan(0.6);
        assertThat(source.at("/region/pixelPolygon/0/x").doubleValue()).isGreaterThan(240);
        assertThat(fixture.requests).isEmpty();
        assertThat(fixture.artifacts).extracting(FileParseArtifact::artifactRole).doesNotContain(FileParseArtifactRole.OCR_RAW);
    }

    @Test
    void scanPageProducesBoundEvidenceForTheExistingContentFallback() throws IOException {
        var fixture = fixture(1);
        assertThatThrownBy(() -> processor(fixture).execute(fixture.context(FileParseStageCode.EXTRACT, rules())))
                .isInstanceOfSatisfying(FileParseContentFailureException.class, failure -> {
                    assertThat(failure).hasMessage("FILE_PARSE_PDF_LAYOUT_EMPTY_PAGE");
                    assertThat(failure.reasons()).containsExactly(FileParseContentFailureReason.FIELD_MISSING);
                    assertThat(failure.sourceArtifactIds()).containsExactly(100L);
                    var evidence = fixture.artifacts.getLast();
                    assertThat(failure.evidenceArtifactIds()).containsExactly(evidence.artifactId());
                    assertThat(fixture.mapper.readTree(fixture.contents.get(evidence.fileCode()).bytes()).path("blocks")).isEmpty();
                });
        assertThat(fixture.artifacts).extracting(FileParseArtifact::artifactRole).doesNotContain(FileParseArtifactRole.EXTRACTED_JSON);
    }

    @Test
    void rejectsChangedSourceBytesAsHardFailureBeforePublishing() throws IOException {
        var fixture = fixture(0);
        var stored = fixture.contents.get("pdf");
        byte[] bytes = stored.bytes();
        bytes[0] = 0;
        fixture.contents.put("pdf", new FileParseArtifactContent("pdf", "mixed.pdf", "application/pdf",
                bytes.length, stored.checksumSha256(), bytes));
        assertThatThrownBy(() -> processor(fixture).execute(fixture.context(FileParseStageCode.EXTRACT, rules())))
                .isInstanceOf(FileParseStageExecutionException.class).isNotInstanceOf(FileParseContentFailureException.class)
                .hasMessage("FILE_PARSE_PDF_LAYOUT_SOURCE_INVALID");
        assertThat(fixture.stored).isEmpty();
    }

    @Test
    void unsupportedTextClipIsAHardFailureWithoutLayoutEvidenceOrOcrFallback() throws IOException {
        var fixture = fixture(2);
        assertThatThrownBy(() -> processor(fixture).execute(fixture.context(FileParseStageCode.EXTRACT, rules())))
                .isInstanceOf(FileParseStageExecutionException.class).isNotInstanceOf(FileParseContentFailureException.class)
                .hasMessage("FILE_PARSE_PDF_LAYOUT_TEXT_CLIP_UNSUPPORTED");
        assertThat(fixture.stored).isEmpty();
    }

    private static DocumentPdfLayoutExtractProcessor processor(OcrParsingTestFixture fixture) {
        return new DocumentPdfLayoutExtractProcessor(fixture.port, new LayoutFieldExtractionEngine(), fixture.mapper,
                FileParseWorkloadGuard.unlimited());
    }

    private static Map<String, Object> rules() {
        return Map.of("layoutRules", Map.of("version", "v2", "fields", List.of(
                Map.of("target", "/left", "anchor", Map.of("text", "Debit"), "direction", "RIGHT", "maxDistance", 0.25,
                        "required", true),
                Map.of("target", "/right", "anchor", Map.of("text", "Credit"), "direction", "RIGHT", "maxDistance", 0.25,
                        "required", true))));
    }

    private static OcrParsingTestFixture fixture(int pageIndex) throws IOException {
        var fixture = new OcrParsingTestFixture();
        byte[] bytes = mixedPdf();
        String digest = FileParseContentDigests.sha256Hex(bytes);
        fixture.contents.put("pdf", new FileParseArtifactContent("pdf", "mixed.pdf", "application/pdf", bytes.length, digest, bytes));
        fixture.artifacts.clear();
        fixture.artifacts.add(new FileParseArtifact(90L, 7L, 1L, 301L, 90L, null, FileParseArtifactRole.INPUT,
                "pdf", "application/pdf", bytes.length, digest, null, null, null, null,
                false, true, Map.of(), "SYSTEM", null, "test", OcrParsingTestFixture.NOW));
        fixture.artifacts.add(OcrParsingTestFixture.page(100L, 1L, pageIndex, 400, 400,
                Map.of("pdfPageIndex", pageIndex, "preprocessBinding",
                        Map.of("sourceArtifactId", "90", "inputDigest", digest, "outputDigest", "checksum"))));
        return fixture;
    }

    private static byte[] mixedPdf() throws IOException {
        try (var document = new PDDocument(); var output = new ByteArrayOutputStream()) {
            var text = new PDPage(new PDRectangle(400, 400));
            document.addPage(text);
            try (var content = new PDPageContentStream(document, text)) {
                write(content, "Debit", 20, 340);
                write(content, "125", 90, 340);
                write(content, "Credit", 200, 340);
                write(content, "842", 270, 340);
            }
            var scan = new PDPage(new PDRectangle(400, 400));
            document.addPage(scan);
            try (var content = new PDPageContentStream(document, scan)) {
                content.drawImage(LosslessFactory.createFromImage(document, new BufferedImage(8, 8, BufferedImage.TYPE_INT_RGB)),
                        20, 300, 200, 50);
            }
            var textClip = new PDPage(new PDRectangle(400, 400));
            document.addPage(textClip);
            try (var content = new PDPageContentStream(document, textClip)) {
                content.setRenderingMode(RenderingMode.NEITHER_CLIP);
                write(content, "H", 5, 10);
                content.setRenderingMode(RenderingMode.FILL);
                write(content, "Debit", 20, 340);
                write(content, "125", 90, 340);
            }
            document.save(output);
            return output.toByteArray();
        }
    }

    private static void write(PDPageContentStream content, String text, float x, float y) throws IOException {
        content.beginText();
        content.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 12);
        content.newLineAtOffset(x, y);
        content.showText(text);
        content.endText();
    }
}
