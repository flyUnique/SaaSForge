package io.saasforge.fileparsing.adapter.preprocess;

import io.saasforge.fileparsing.port.FileParsePreprocessOperation;
import io.saasforge.fileparsing.port.FileParseWorkloadGuard;
import io.saasforge.fileparsing.core.preprocess.FileParsePreprocessFailure;
import io.saasforge.fileparsing.support.PopplerTestFixture;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.io.ByteArrayOutputStream;
import java.nio.file.Path;
import java.nio.file.Files;
import java.util.Map;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class LocalPreprocessOperationsTest {
    @TempDir Path temporary;
    @Test void pdfBoxNormalizationKeepsPagesAndPageBoxesAndRejectsUnreadableInput() throws Exception {
        byte[] bytes = pdf(); byte[] original = bytes.clone();
        var operation = new PdfBoxPreprocessOperation(true, FileParseWorkloadGuard.unlimited());
        var result = operation.execute(new FileParsePreprocessOperation.Input(bytes, "application/pdf", null), Map.of());
        try (var document = Loader.loadPDF(result.bytes())) {
            assertThat(document.getNumberOfPages()).isEqualTo(2);
            assertThat(document.getPage(1).getCropBox().getWidth()).isEqualTo(100);
            assertThat(document.getPage(1).getRotation()).isEqualTo(90);
        }
        assertThat(bytes).isEqualTo(original);
        assertThatThrownBy(() -> operation.execute(new FileParsePreprocessOperation.Input(new byte[]{1, 2}, "application/pdf", null), Map.of()))
                .isInstanceOf(FileParsePreprocessFailure.class);
    }
    @Test void actualPopplerRendersOnlyRequestedPageAndCleansWorkspace() throws Exception {
        var poppler = PopplerTestFixture.installed(temporary);
        var operation = poppler.operation(temporary);
        var result = operation.execute(new FileParsePreprocessOperation.Input(pdf(), "application/pdf", 1), Map.of("dpi", 72));
        var image = javax.imageio.ImageIO.read(new java.io.ByteArrayInputStream(result.bytes()));
        assertThat(image.getWidth()).isEqualTo(60);
        assertThat(image.getHeight()).isEqualTo(100);
        try (var entries = Files.list(temporary)) { assertThat(entries.toList()).isEmpty(); }
        assertThatThrownBy(() -> new PopplerPreprocessOperation(temporary.resolve("missing"), poppler.version(), temporary)
                .requireAvailable()).isInstanceOfSatisfying(FileParsePreprocessFailure.class,
                        failure -> assertThat(failure.code()).isEqualTo("FILE_PARSE_POPPLER_UNAVAILABLE"));
        assertThatThrownBy(() -> new PopplerPreprocessOperation(poppler.executable(), "0.0.0", temporary).requireAvailable())
                .isInstanceOfSatisfying(FileParsePreprocessFailure.class,
                        failure -> assertThat(failure.code()).isEqualTo("FILE_PARSE_POPPLER_VERSION_CHANGED"));
    }
    @Test void nativeTextHonorsTheOwningDocumentPageBudgetBeforeExtractingASelectedPage() throws Exception {
        var operation=new PdfBoxNativeTextPreprocessOperation();
        assertThatThrownBy(()->operation.execute(new FileParsePreprocessOperation.Input(pdf(),"application/pdf",0),Map.of("maxPages",1)))
                .isInstanceOfSatisfying(FileParsePreprocessFailure.class,failure->{
                    assertThat(failure.kind()).isEqualTo(FileParsePreprocessFailure.Kind.BUDGET);
                    assertThat(failure.code()).isEqualTo("FILE_PARSE_NATIVE_TEXT_PAGE_LIMIT");
                });
        assertThat(operation.execute(new FileParsePreprocessOperation.Input(pdf(),"application/pdf",0),Map.of("maxPages",2)).metadata())
                .containsEntry("textLength",0).containsEntry("sourceDocumentPageCount",2);
    }
    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.CsvSource({"0,72,100,40","90,72,40,100","180,72,100,40","270,72,40,100","0,150,209,84","90,150,84,209"})
    void popplerUsesNonzeroCropBoxAndMapsActualRasterToPdfBoxReferenceGrid(int rotation,int dpi,int width,int height) throws Exception {
        var poppler = PopplerTestFixture.installed(temporary);
        byte[] bytes;
        try (var document = new PDDocument(); var output = new ByteArrayOutputStream()) {
            var page = new PDPage(new PDRectangle(200,100)); page.setCropBox(new PDRectangle(50,25,100,40)); page.setRotation(rotation);
            document.addPage(page);
            try (var stream = new org.apache.pdfbox.pdmodel.PDPageContentStream(document,page)) {
                stream.setNonStrokingColor(java.awt.Color.BLUE); stream.addRect(0,0,200,100); stream.fill();
                stream.setNonStrokingColor(java.awt.Color.GREEN); stream.addRect(50,25,100,40); stream.fill();
            }
            document.save(output); bytes=output.toByteArray();
        }
        var input = new FileParsePreprocessOperation.Input(bytes,"application/pdf",0);
        var reference = new PdfBoxPreprocessOperation(false,FileParseWorkloadGuard.unlimited()).execute(input,Map.of("dpi",dpi));
        var result = poppler.operation(temporary).execute(input, Map.of("dpi", dpi));
        var rendered = javax.imageio.ImageIO.read(new java.io.ByteArrayInputStream(result.bytes()));
        assertThat(rendered.getWidth()).isEqualTo(width); assertThat(rendered.getHeight()).isEqualTo(height);
        assertThat(rendered.getRGB(1,1)).isEqualTo(java.awt.Color.GREEN.getRGB());
        assertThat(result.geometry().sourceWidth()).isEqualTo(reference.geometry().outputWidth());
        assertThat(result.geometry().sourceHeight()).isEqualTo(reference.geometry().outputHeight());
        assertThat(result.geometry().toSource(width,height)).containsExactly(reference.geometry().outputWidth(),reference.geometry().outputHeight());
        var facts = new tools.jackson.databind.json.JsonMapper().valueToTree(result.metadata()).path("pdfPageGeometry");
        assertThat(facts.path("cropBox").path("x").asDouble()).isEqualTo(50);
        assertThat(facts.path("cropBox").path("y").asDouble()).isEqualTo(25);
        assertThat(facts.path("cropBox").path("width").asDouble()).isEqualTo(100);
        assertThat(facts.path("cropBox").path("height").asDouble()).isEqualTo(40);
        assertThat(facts.path("mediaBox").path("width").asDouble()).isEqualTo(200);
        assertThat(facts.path("rotation").asInt()).isEqualTo(rotation);
        assertThat(facts.path("dpi").asInt()).isEqualTo(dpi);
        try(var entries=Files.list(temporary)) { assertThat(entries.toList()).isEmpty(); }
    }
    private byte[] pdf() throws Exception {
        try (var document = new PDDocument(); var bytes = new ByteArrayOutputStream()) {
            document.addPage(new PDPage(new PDRectangle(80, 40)));
            var rotated = new PDPage(new PDRectangle(100, 60)); rotated.setRotation(90); document.addPage(rotated);
            document.save(bytes); return bytes.toByteArray();
        }
    }
}
