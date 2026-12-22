package io.saasforge.document.adapter.docx;

import org.apache.poi.wp.usermodel.HeaderFooterType;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFFooter;
import org.apache.poi.xwpf.usermodel.XWPFHeader;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFTable;
import org.apache.poi.xwpf.usermodel.XWPFTableCell;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PoiDocxTextTemplateRenderAdapterTest {

    @Test
    void replacesPlaceholdersInParagraphsTablesHeadersAndSplitRuns() throws Exception {
        byte[] template = createDocxWithParagraphTableAndHeader();
        PoiDocxTextTemplateRenderAdapter adapter = new PoiDocxTextTemplateRenderAdapter();

        byte[] rendered = adapter.render(template, Map.of(
                "companyName", "Platform Console Limited",
                "brNo", "12345678",
                "clientName", "Acme"
        ));

        try (XWPFDocument document = new XWPFDocument(new ByteArrayInputStream(rendered))) {
            assertThat(document.getParagraphs().get(0).getText()).isEqualTo("Company: Platform Console Limited");
            assertThat(document.getTables().get(0).getRow(0).getCell(0).getText()).isEqualTo("BR: 12345678");
            assertThat(document.getHeaderList().get(0).getParagraphs().get(0).getText()).isEqualTo("Client Acme");
        }
    }

    @Test
    void keepsUnknownPlaceholdersAndRendersNullValuesAsBlankText() throws Exception {
        byte[] template = createDocxWithParagraph("Known ${known} Unknown ${unknown} Empty ${empty}");
        Map<String, String> variables = new HashMap<>();
        variables.put("known", "K");
        variables.put("empty", null);
        PoiDocxTextTemplateRenderAdapter adapter = new PoiDocxTextTemplateRenderAdapter();

        byte[] rendered = adapter.render(template, variables);

        try (XWPFDocument document = new XWPFDocument(new ByteArrayInputStream(rendered))) {
            assertThat(document.getParagraphs().get(0).getText())
                    .isEqualTo("Known K Unknown ${unknown} Empty ");
        }
    }

    @Test
    void rejectsInvalidDocxBytes() {
        PoiDocxTextTemplateRenderAdapter adapter = new PoiDocxTextTemplateRenderAdapter();

        assertThatThrownBy(() -> adapter.render("not-docx".getBytes(StandardCharsets.UTF_8), Map.of()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("failed to render DOCX text template");
    }

    @Test
    void extractsUniquePlaceholdersInDocumentOrderAcrossParagraphsTablesHeadersFootersAndSplitRuns()
            throws Exception {
        byte[] template = createDocxWithParagraphTableHeaderAndFooterPlaceholders();

        assertThat(new PoiDocxTextTemplateVariableExtractor().extract(template))
                .containsExactly("companyName", "brNo", "clientName", "contractNo");
    }

    private static byte[] createDocxWithParagraphTableAndHeader() throws Exception {
        try (XWPFDocument document = new XWPFDocument()) {
            XWPFParagraph paragraph = document.createParagraph();
            paragraph.createRun().setText("Company: ");
            paragraph.createRun().setText("${company");
            paragraph.createRun().setText("Name}");

            XWPFTable table = document.createTable(1, 1);
            XWPFTableCell cell = table.getRow(0).getCell(0);
            cell.removeParagraph(0);
            cell.addParagraph().createRun().setText("BR: ${brNo}");

            XWPFHeader header = document.createHeader(HeaderFooterType.DEFAULT);
            header.createParagraph().createRun().setText("Client ${clientName}");

            ByteArrayOutputStream output = new ByteArrayOutputStream();
            document.write(output);
            return output.toByteArray();
        }
    }

    private static byte[] createDocxWithParagraphTableHeaderAndFooterPlaceholders() throws Exception {
        try (XWPFDocument document = new XWPFDocument()) {
            XWPFParagraph paragraph = document.createParagraph();
            paragraph.createRun().setText("Company: ");
            paragraph.createRun().setText("${company");
            paragraph.createRun().setText("Name} duplicate ${companyName} malformed ${not_closed");

            XWPFTable table = document.createTable(1, 1);
            XWPFTableCell cell = table.getRow(0).getCell(0);
            cell.removeParagraph(0);
            cell.addParagraph().createRun().setText("BR: ${brNo}");

            XWPFHeader header = document.createHeader(HeaderFooterType.DEFAULT);
            header.createParagraph().createRun().setText("Client ${clientName}");

            XWPFFooter footer = document.createFooter(HeaderFooterType.DEFAULT);
            footer.createParagraph().createRun().setText("Contract ${contractNo}");

            ByteArrayOutputStream output = new ByteArrayOutputStream();
            document.write(output);
            return output.toByteArray();
        }
    }

    private static byte[] createDocxWithParagraph(String text) throws Exception {
        try (XWPFDocument document = new XWPFDocument()) {
            document.createParagraph().createRun().setText(text);
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            document.write(output);
            return output.toByteArray();
        }
    }
}
