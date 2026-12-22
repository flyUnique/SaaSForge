package io.saasforge.dataexchange.adapter.spreadsheet.fesod;

import io.saasforge.dataexchange.application.spreadsheet.SpreadsheetError;
import io.saasforge.dataexchange.application.spreadsheet.SpreadsheetFormat;
import io.saasforge.dataexchange.application.spreadsheet.SpreadsheetValidationRequest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.function.Consumer;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

import static org.assertj.core.api.Assertions.assertThat;

class SpreadsheetSecurityInspectorTest {

    @TempDir
    private Path tempDir;

    @Test
    void rejectsMacroEnabledWorkbookPayload() throws Exception {
        Path workbook = unsafeWorkbook("macro.xlsx", zip -> put(zip, "xl/vbaProject.bin", "macro"));

        assertThat(inspector().inspect(validationRequest(workbook)))
                .extracting(SpreadsheetError::code)
                .contains("EXCHANGE_SPREADSHEET_MACRO_NOT_ALLOWED");
    }

    @Test
    void rejectsExternalWorkbookLinks() throws Exception {
        Path workbook = unsafeWorkbook("external.xlsx", zip -> {
            put(zip, "xl/externalLinks/externalLink1.xml", """
                    <?xml version="1.0" encoding="UTF-8"?>
                    <externalLink xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"/>
                    """);
            put(zip, "xl/externalLinks/_rels/externalLink1.xml.rels", """
                    <?xml version="1.0" encoding="UTF-8"?>
                    <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
                      <Relationship Id="rId1" TargetMode="External" Target="https://example.invalid/source.xlsx"/>
                    </Relationships>
                    """);
        });

        assertThat(inspector().inspect(validationRequest(workbook)))
                .extracting(SpreadsheetError::code)
                .contains("EXCHANGE_SPREADSHEET_EXTERNAL_LINK_NOT_ALLOWED");
    }

    @Test
    void rejectsFormulaCellsInDataArea() throws Exception {
        Path workbook = tempDir.resolve("formula.xlsx");
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(workbook))) {
            FesodSpreadsheetAdapterTest.WorkbookXmlTestSupport.put(zip, "[Content_Types].xml", """
                    <?xml version="1.0" encoding="UTF-8"?>
                    <Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
                      <Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
                      <Default Extension="xml" ContentType="application/xml"/>
                      <Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/>
                      <Override PartName="/xl/worksheets/sheet1.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/>
                    </Types>
                    """);
            FesodSpreadsheetAdapterTest.WorkbookXmlTestSupport.put(zip, "_rels/.rels", """
                    <?xml version="1.0" encoding="UTF-8"?>
                    <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
                      <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="xl/workbook.xml"/>
                    </Relationships>
                    """);
            FesodSpreadsheetAdapterTest.WorkbookXmlTestSupport.put(zip, "xl/workbook.xml", """
                    <?xml version="1.0" encoding="UTF-8"?>
                    <workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"
                              xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
                      <sheets>
                        <sheet name="Data" sheetId="1" r:id="rId1"/>
                      </sheets>
                    </workbook>
                    """);
            FesodSpreadsheetAdapterTest.WorkbookXmlTestSupport.put(zip, "xl/_rels/workbook.xml.rels", """
                    <?xml version="1.0" encoding="UTF-8"?>
                    <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
                      <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet1.xml"/>
                    </Relationships>
                    """);
            FesodSpreadsheetAdapterTest.WorkbookXmlTestSupport.put(zip, "xl/worksheets/sheet1.xml", """
                    <?xml version="1.0" encoding="UTF-8"?>
                    <worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
                      <sheetData>
                        <row r="1">
                          <c r="A1" t="inlineStr"><is><t>externalId</t></is></c>
                        </row>
                        <row r="2">
                          <c r="A2"><f>HYPERLINK("https://example.invalid","x")</f><v>0</v></c>
                        </row>
                      </sheetData>
                    </worksheet>
                    """);
        }

        assertThat(inspector().inspect(validationRequest(workbook)))
                .extracting(SpreadsheetError::code)
                .contains("EXCHANGE_SPREADSHEET_FORMULA_NOT_ALLOWED");
    }

    @Test
    void rejectsZipEntriesThatExceedUncompressedBudget() throws Exception {
        Path workbook = tempDir.resolve("bomb.xlsx");
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(workbook))) {
            byte[] repeated = "A".repeat(20_000).getBytes(StandardCharsets.UTF_8);
            zip.putNextEntry(new ZipEntry("xl/worksheets/sheet1.xml"));
            zip.write(repeated);
            zip.closeEntry();
        }

        SpreadsheetSecurityInspector strictInspector = new SpreadsheetSecurityInspector(
                1_000_000,
                1_000,
                20,
                100,
                0.01d
        );

        assertThat(strictInspector.inspect(validationRequest(workbook)))
                .extracting(SpreadsheetError::code)
                .contains("EXCHANGE_SPREADSHEET_ZIP_BOMB");
    }

    @Test
    void detectsExternalLinkSignatureSplitAcrossScanChunks() throws Exception {
        Path workbook = unsafeWorkbook("split-external.xlsx", zip -> put(
                zip,
                "xl/worksheets/_rels/sheet1.xml.rels",
                "AAAAATargetMode=\"External\""
        ));
        SpreadsheetSecurityInspector tinyChunkInspector = new SpreadsheetSecurityInspector(
                1_000_000,
                1_000_000,
                100,
                10,
                0.001d
        );

        assertThat(tinyChunkInspector.inspect(validationRequest(workbook)))
                .extracting(SpreadsheetError::code)
                .contains("EXCHANGE_SPREADSHEET_EXTERNAL_LINK_NOT_ALLOWED");
    }

    @Test
    void validatesHeadersAgainstTheConfiguredSheetRelationship() throws Exception {
        Path workbook = twoSheetWorkbook();

        assertThat(inspector().inspect(validationRequest(workbook)))
                .extracting(SpreadsheetError::code)
                .contains("EXCHANGE_SPREADSHEET_SHEET_MISMATCH");
    }

    @Test
    void strictTemplateValidationRequiresVeryHiddenIdentityMetadata() throws Exception {
        Path workbook = tempDir.resolve("strict-missing-metadata.xlsx");
        FesodSpreadsheetAdapterTest.WorkbookXmlTestSupport.writeWorkbook(
                workbook,
                "Data",
                List.of("externalId"),
                1
        );

        assertThat(inspector().inspect(new SpreadsheetValidationRequest(
                workbook,
                SpreadsheetFormat.XLSX,
                "Data",
                List.of("externalId"),
                1,
                100,
                20,
                true,
                "record-import",
                3L,
                "digest"
        ))).extracting(SpreadsheetError::code)
                .contains("EXCHANGE_SPREADSHEET_METADATA_MISSING");
    }

    @Test
    void validatesHeadersAtTheConfiguredHeaderRowNumber() throws Exception {
        Path workbook = headerRowWorkbook();

        assertThat(inspector().inspect(new SpreadsheetValidationRequest(
                workbook,
                SpreadsheetFormat.XLSX,
                "Data",
                List.of("externalId"),
                2,
                100,
                20
        ))).extracting(SpreadsheetError::code)
                .contains("EXCHANGE_SPREADSHEET_HEADER_MISMATCH");
    }

    @Test
    void rejectsHeadersShiftedAwayFromTheFirstConfiguredColumns() throws Exception {
        Path workbook = shiftedHeaderWorkbook();

        assertThat(inspector().inspect(new SpreadsheetValidationRequest(
                workbook,
                SpreadsheetFormat.XLSX,
                "Data",
                List.of("externalId"),
                2,
                100,
                20
        ))).extracting(SpreadsheetError::code)
                .contains("EXCHANGE_SPREADSHEET_HEADER_MISMATCH");
    }

    @Test
    void rejectsHiddenUnexpectedWorkbookSheets() throws Exception {
        Path workbook = hiddenExtraSheetWorkbook();

        assertThat(inspector().inspect(validationRequest(workbook)))
                .extracting(SpreadsheetError::code)
                .contains("EXCHANGE_SPREADSHEET_SHEET_MISMATCH");
    }

    @Test
    void rejectsHiddenUnexpectedWorkbookSheetsBeyondMetadataPrefix() throws Exception {
        Path workbook = hiddenExtraSheetAfterLargeWorkbookPrefix();

        assertThat(inspector().inspect(validationRequest(workbook)))
                .extracting(SpreadsheetError::code)
                .contains("EXCHANGE_SPREADSHEET_SHEET_MISMATCH");
    }

    @Test
    void rejectsUnexpectedHeadersBeyondConfiguredHeaderList() throws Exception {
        Path workbook = extraHeaderWorkbook();

        assertThat(inspector().inspect(validationRequest(workbook)))
                .extracting(SpreadsheetError::code)
                .contains("EXCHANGE_SPREADSHEET_HEADER_MISMATCH");
    }

    @Test
    void rejectsWorksheetCellsBeyondConfiguredColumnLimit() throws Exception {
        Path workbook = overWideWorkbook();

        assertThat(inspector().inspect(new SpreadsheetValidationRequest(
                workbook,
                SpreadsheetFormat.XLSX,
                "Data",
                List.of("externalId"),
                1,
                100,
                2
        ))).extracting(SpreadsheetError::code)
                .contains("EXCHANGE_SPREADSHEET_COLUMN_LIMIT_EXCEEDED");
    }

    @Test
    void rejectsCellTextBeyondConfiguredTextLimitBeforeFesodReads() throws Exception {
        Path workbook = longTextWorkbook();
        SpreadsheetSecurityInspector strictTextInspector = new SpreadsheetSecurityInspector(
                1_000_000,
                1_000_000,
                100,
                10,
                0.001d
        );

        assertThat(strictTextInspector.inspect(validationRequest(workbook)))
                .extracting(SpreadsheetError::code)
                .contains("EXCHANGE_SPREADSHEET_TEXT_LIMIT_EXCEEDED");
    }

    @Test
    void rejectsRichTextCellBeyondConfiguredTextLimitBeforeFesodReads() throws Exception {
        Path workbook = richTextWorkbook();
        SpreadsheetSecurityInspector strictTextInspector = new SpreadsheetSecurityInspector(
                1_000_000,
                1_000_000,
                100,
                10,
                0.001d
        );

        assertThat(strictTextInspector.inspect(validationRequest(workbook)))
                .extracting(SpreadsheetError::code)
                .contains("EXCHANGE_SPREADSHEET_TEXT_LIMIT_EXCEEDED");
    }

    private Path unsafeWorkbook(String name, Consumer<ZipOutputStream> extraEntries) throws IOException {
        Path safe = tempDir.resolve("safe-" + name);
        FesodSpreadsheetAdapterTest.WorkbookXmlTestSupport.writeWorkbook(
                safe,
                "Data",
                List.of("externalId"),
                1
        );
        Path unsafe = tempDir.resolve(name);
        try (ZipFile source = new ZipFile(safe.toFile());
             ZipOutputStream target = new ZipOutputStream(Files.newOutputStream(unsafe))) {
            source.stream().forEach(entry -> copy(source, target, entry));
            extraEntries.accept(target);
        }
        return unsafe;
    }

    private SpreadsheetSecurityInspector inspector() {
        return new SpreadsheetSecurityInspector(
                10_000_000,
                20_000_000,
                200,
                100,
                0.001d
        );
    }

    private SpreadsheetValidationRequest validationRequest(Path workbook) {
        return new SpreadsheetValidationRequest(
                workbook,
                SpreadsheetFormat.XLSX,
                "Data",
                List.of("externalId"),
                1,
                100,
                20
        );
    }

    private Path twoSheetWorkbook() throws IOException {
        Path workbook = tempDir.resolve("two-sheets.xlsx");
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(workbook))) {
            FesodSpreadsheetAdapterTest.WorkbookXmlTestSupport.put(zip, "[Content_Types].xml", """
                    <?xml version="1.0" encoding="UTF-8"?>
                    <Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
                      <Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
                      <Default Extension="xml" ContentType="application/xml"/>
                      <Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/>
                      <Override PartName="/xl/worksheets/sheet1.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/>
                      <Override PartName="/xl/worksheets/sheet2.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/>
                    </Types>
                    """);
            FesodSpreadsheetAdapterTest.WorkbookXmlTestSupport.put(zip, "_rels/.rels", """
                    <?xml version="1.0" encoding="UTF-8"?>
                    <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
                      <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="xl/workbook.xml"/>
                    </Relationships>
                    """);
            FesodSpreadsheetAdapterTest.WorkbookXmlTestSupport.put(zip, "xl/workbook.xml", """
                    <?xml version="1.0" encoding="UTF-8"?>
                    <workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"
                              xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
                      <sheets>
                        <sheet name="Wrong" sheetId="1" r:id="rId1"/>
                        <sheet name="Data" sheetId="2" r:id="rId2"/>
                      </sheets>
                    </workbook>
                    """);
            FesodSpreadsheetAdapterTest.WorkbookXmlTestSupport.put(zip, "xl/_rels/workbook.xml.rels", """
                    <?xml version="1.0" encoding="UTF-8"?>
                    <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
                      <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet1.xml"/>
                      <Relationship Id="rId2" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet2.xml"/>
                    </Relationships>
                    """);
            FesodSpreadsheetAdapterTest.WorkbookXmlTestSupport.put(zip, "xl/worksheets/sheet1.xml", """
                    <?xml version="1.0" encoding="UTF-8"?>
                    <worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
                      <sheetData>
                        <row r="1"><c r="A1" t="inlineStr"><is><t>externalId</t></is></c></row>
                      </sheetData>
                    </worksheet>
                    """);
            FesodSpreadsheetAdapterTest.WorkbookXmlTestSupport.put(zip, "xl/worksheets/sheet2.xml", """
                    <?xml version="1.0" encoding="UTF-8"?>
                    <worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
                      <sheetData>
                        <row r="1"><c r="A1" t="inlineStr"><is><t>wrongHeader</t></is></c></row>
                      </sheetData>
                    </worksheet>
                    """);
        }
        return workbook;
    }

    private Path headerRowWorkbook() throws IOException {
        Path workbook = tempDir.resolve("header-row.xlsx");
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(workbook))) {
            FesodSpreadsheetAdapterTest.WorkbookXmlTestSupport.put(zip, "[Content_Types].xml", """
                    <?xml version="1.0" encoding="UTF-8"?>
                    <Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
                      <Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
                      <Default Extension="xml" ContentType="application/xml"/>
                      <Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/>
                      <Override PartName="/xl/worksheets/sheet1.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/>
                    </Types>
                    """);
            FesodSpreadsheetAdapterTest.WorkbookXmlTestSupport.put(zip, "_rels/.rels", """
                    <?xml version="1.0" encoding="UTF-8"?>
                    <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
                      <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="xl/workbook.xml"/>
                    </Relationships>
                    """);
            FesodSpreadsheetAdapterTest.WorkbookXmlTestSupport.put(zip, "xl/workbook.xml", """
                    <?xml version="1.0" encoding="UTF-8"?>
                    <workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"
                              xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
                      <sheets>
                        <sheet name="Data" sheetId="1" r:id="rId1"/>
                      </sheets>
                    </workbook>
                    """);
            FesodSpreadsheetAdapterTest.WorkbookXmlTestSupport.put(zip, "xl/_rels/workbook.xml.rels", """
                    <?xml version="1.0" encoding="UTF-8"?>
                    <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
                      <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet1.xml"/>
                    </Relationships>
                    """);
            FesodSpreadsheetAdapterTest.WorkbookXmlTestSupport.put(zip, "xl/worksheets/sheet1.xml", """
                    <?xml version="1.0" encoding="UTF-8"?>
                    <worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
                      <sheetData>
                        <row r="1"><c r="A1" t="inlineStr"><is><t>externalId</t></is></c></row>
                        <row r="2"><c r="A2" t="inlineStr"><is><t>wrongHeader</t></is></c></row>
                      </sheetData>
                    </worksheet>
                    """);
        }
        return workbook;
    }

    private Path shiftedHeaderWorkbook() throws IOException {
        return singleSheetWorkbook("shifted-header.xlsx", """
                <?xml version="1.0" encoding="UTF-8"?>
                <worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
                  <sheetData>
                    <row r="1"><c r="A1" t="inlineStr"><is><t>title</t></is></c></row>
                    <row r="2"><c r="B2" t="inlineStr"><is><t>externalId</t></is></c></row>
                  </sheetData>
                </worksheet>
                """);
    }

    private Path hiddenExtraSheetWorkbook() throws IOException {
        Path workbook = tempDir.resolve("hidden-extra-sheet.xlsx");
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(workbook))) {
            FesodSpreadsheetAdapterTest.WorkbookXmlTestSupport.put(zip, "[Content_Types].xml", """
                    <?xml version="1.0" encoding="UTF-8"?>
                    <Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
                      <Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
                      <Default Extension="xml" ContentType="application/xml"/>
                      <Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/>
                      <Override PartName="/xl/worksheets/sheet1.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/>
                      <Override PartName="/xl/worksheets/sheet2.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/>
                    </Types>
                    """);
            FesodSpreadsheetAdapterTest.WorkbookXmlTestSupport.put(zip, "_rels/.rels", """
                    <?xml version="1.0" encoding="UTF-8"?>
                    <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
                      <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="xl/workbook.xml"/>
                    </Relationships>
                    """);
            FesodSpreadsheetAdapterTest.WorkbookXmlTestSupport.put(zip, "xl/workbook.xml", """
                    <?xml version="1.0" encoding="UTF-8"?>
                    <workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"
                              xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
                      <sheets>
                        <sheet name="Data" sheetId="1" r:id="rId1"/>
                        <sheet name="HiddenPayload" sheetId="2" r:id="rId2" state="hidden"/>
                      </sheets>
                    </workbook>
                    """);
            FesodSpreadsheetAdapterTest.WorkbookXmlTestSupport.put(zip, "xl/_rels/workbook.xml.rels", """
                    <?xml version="1.0" encoding="UTF-8"?>
                    <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
                      <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet1.xml"/>
                      <Relationship Id="rId2" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet2.xml"/>
                    </Relationships>
                    """);
            FesodSpreadsheetAdapterTest.WorkbookXmlTestSupport.put(zip, "xl/worksheets/sheet1.xml", """
                    <?xml version="1.0" encoding="UTF-8"?>
                    <worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
                      <sheetData>
                        <row r="1"><c r="A1" t="inlineStr"><is><t>externalId</t></is></c></row>
                      </sheetData>
                    </worksheet>
                    """);
            FesodSpreadsheetAdapterTest.WorkbookXmlTestSupport.put(zip, "xl/worksheets/sheet2.xml", """
                    <?xml version="1.0" encoding="UTF-8"?>
                    <worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
                      <sheetData>
                        <row r="1"><c r="A1" t="inlineStr"><is><t>payload</t></is></c></row>
                      </sheetData>
                    </worksheet>
                    """);
        }
        return workbook;
    }

    private Path hiddenExtraSheetAfterLargeWorkbookPrefix() throws IOException {
        Path workbook = tempDir.resolve("hidden-extra-sheet-after-prefix.xlsx");
        String filler = " ".repeat(70_000);
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(workbook))) {
            FesodSpreadsheetAdapterTest.WorkbookXmlTestSupport.put(zip, "[Content_Types].xml", """
                    <?xml version="1.0" encoding="UTF-8"?>
                    <Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
                      <Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
                      <Default Extension="xml" ContentType="application/xml"/>
                      <Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/>
                      <Override PartName="/xl/worksheets/sheet1.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/>
                      <Override PartName="/xl/worksheets/sheet2.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/>
                    </Types>
                    """);
            FesodSpreadsheetAdapterTest.WorkbookXmlTestSupport.put(zip, "_rels/.rels", """
                    <?xml version="1.0" encoding="UTF-8"?>
                    <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
                      <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="xl/workbook.xml"/>
                    </Relationships>
                    """);
            FesodSpreadsheetAdapterTest.WorkbookXmlTestSupport.put(zip, "xl/workbook.xml", """
                    <?xml version="1.0" encoding="UTF-8"?>
                    <workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"
                              xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
                      <sheets>
                        <sheet name="Data" sheetId="1" r:id="rId1"/>
                    %s
                        <sheet name="HiddenPayload" sheetId="2" r:id="rId2" state="hidden"/>
                      </sheets>
                    </workbook>
                    """.formatted(filler));
            FesodSpreadsheetAdapterTest.WorkbookXmlTestSupport.put(zip, "xl/_rels/workbook.xml.rels", """
                    <?xml version="1.0" encoding="UTF-8"?>
                    <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
                      <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet1.xml"/>
                      <Relationship Id="rId2" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet2.xml"/>
                    </Relationships>
                    """);
            FesodSpreadsheetAdapterTest.WorkbookXmlTestSupport.put(zip, "xl/worksheets/sheet1.xml", """
                    <?xml version="1.0" encoding="UTF-8"?>
                    <worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
                      <sheetData>
                        <row r="1"><c r="A1" t="inlineStr"><is><t>externalId</t></is></c></row>
                      </sheetData>
                    </worksheet>
                    """);
            FesodSpreadsheetAdapterTest.WorkbookXmlTestSupport.put(zip, "xl/worksheets/sheet2.xml", """
                    <?xml version="1.0" encoding="UTF-8"?>
                    <worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
                      <sheetData>
                        <row r="1"><c r="A1" t="inlineStr"><is><t>payload</t></is></c></row>
                      </sheetData>
                    </worksheet>
                    """);
        }
        return workbook;
    }

    private Path extraHeaderWorkbook() throws IOException {
        return singleSheetWorkbook("extra-header.xlsx", """
                <?xml version="1.0" encoding="UTF-8"?>
                <worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
                  <sheetData>
                    <row r="1">
                      <c r="A1" t="inlineStr"><is><t>externalId</t></is></c>
                      <c r="B1" t="inlineStr"><is><t>unexpected</t></is></c>
                    </row>
                  </sheetData>
                </worksheet>
                """);
    }

    private Path overWideWorkbook() throws IOException {
        return singleSheetWorkbook("over-wide.xlsx", """
                <?xml version="1.0" encoding="UTF-8"?>
                <worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
                  <sheetData>
                    <row r="1">
                      <c r="A1" t="inlineStr"><is><t>externalId</t></is></c>
                      <c r="C1" t="inlineStr"><is><t>unexpected</t></is></c>
                    </row>
                  </sheetData>
                </worksheet>
                """);
    }

    private Path longTextWorkbook() throws IOException {
        return singleSheetWorkbook("long-text.xlsx", """
                <?xml version="1.0" encoding="UTF-8"?>
                <worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
                  <sheetData>
                    <row r="1"><c r="A1" t="inlineStr"><is><t>externalId</t></is></c></row>
                    <row r="2"><c r="A2" t="inlineStr"><is><t>this value is too long</t></is></c></row>
                  </sheetData>
                </worksheet>
                """);
    }

    private Path richTextWorkbook() throws IOException {
        return singleSheetWorkbook("rich-text.xlsx", """
                <?xml version="1.0" encoding="UTF-8"?>
                <worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
                  <sheetData>
                    <row r="1"><c r="A1" t="inlineStr"><is><t>externalId</t></is></c></row>
                    <row r="2">
                      <c r="A2" t="inlineStr">
                        <is>
                          <r><t>short</t></r>
                          <r><t>split</t></r>
                          <r><t>value</t></r>
                        </is>
                      </c>
                    </row>
                  </sheetData>
                </worksheet>
                """);
    }

    private Path singleSheetWorkbook(String name, String sheetXml) throws IOException {
        Path workbook = tempDir.resolve(name);
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(workbook))) {
            FesodSpreadsheetAdapterTest.WorkbookXmlTestSupport.put(zip, "[Content_Types].xml", """
                    <?xml version="1.0" encoding="UTF-8"?>
                    <Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
                      <Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
                      <Default Extension="xml" ContentType="application/xml"/>
                      <Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/>
                      <Override PartName="/xl/worksheets/sheet1.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/>
                    </Types>
                    """);
            FesodSpreadsheetAdapterTest.WorkbookXmlTestSupport.put(zip, "_rels/.rels", """
                    <?xml version="1.0" encoding="UTF-8"?>
                    <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
                      <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="xl/workbook.xml"/>
                    </Relationships>
                    """);
            FesodSpreadsheetAdapterTest.WorkbookXmlTestSupport.put(zip, "xl/workbook.xml", """
                    <?xml version="1.0" encoding="UTF-8"?>
                    <workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"
                              xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
                      <sheets>
                        <sheet name="Data" sheetId="1" r:id="rId1"/>
                      </sheets>
                    </workbook>
                    """);
            FesodSpreadsheetAdapterTest.WorkbookXmlTestSupport.put(zip, "xl/_rels/workbook.xml.rels", """
                    <?xml version="1.0" encoding="UTF-8"?>
                    <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
                      <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet1.xml"/>
                    </Relationships>
                    """);
            FesodSpreadsheetAdapterTest.WorkbookXmlTestSupport.put(zip, "xl/worksheets/sheet1.xml", sheetXml);
        }
        return workbook;
    }

    private static void copy(ZipFile source, ZipOutputStream target, ZipEntry entry) {
        try {
            target.putNextEntry(new ZipEntry(entry.getName()));
            target.write(source.getInputStream(entry).readAllBytes());
            target.closeEntry();
        } catch (IOException ex) {
            throw new IllegalStateException("Failed to copy workbook entry " + entry.getName(), ex);
        }
    }

    private static void put(ZipOutputStream zip, String name, String content) {
        try {
            zip.putNextEntry(new ZipEntry(name));
            zip.write(content.getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        } catch (IOException ex) {
            throw new IllegalStateException("Failed to add workbook entry " + name, ex);
        }
    }
}
