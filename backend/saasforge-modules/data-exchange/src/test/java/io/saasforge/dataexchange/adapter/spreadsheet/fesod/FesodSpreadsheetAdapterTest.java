package io.saasforge.dataexchange.adapter.spreadsheet.fesod;

import io.saasforge.dataexchange.application.port.SpreadsheetPort;
import io.saasforge.dataexchange.application.spreadsheet.GeneratedSpreadsheet;
import io.saasforge.dataexchange.application.spreadsheet.RowBatchSource;
import io.saasforge.dataexchange.application.spreadsheet.SpreadsheetBatch;
import io.saasforge.dataexchange.application.spreadsheet.SpreadsheetError;
import io.saasforge.dataexchange.application.spreadsheet.SpreadsheetFormat;
import io.saasforge.dataexchange.application.spreadsheet.SpreadsheetReadRequest;
import io.saasforge.dataexchange.application.spreadsheet.SpreadsheetRow;
import io.saasforge.dataexchange.application.spreadsheet.SpreadsheetTemplateStampRequest;
import io.saasforge.dataexchange.application.spreadsheet.SpreadsheetValidationRequest;
import io.saasforge.dataexchange.application.spreadsheet.SpreadsheetWriteRequest;
import io.saasforge.dataexchange.application.spreadsheet.SpreadsheetWorkbookWriteRequest;
import org.apache.poi.ss.usermodel.BorderStyle;
import org.apache.poi.ss.usermodel.HorizontalAlignment;
import org.apache.poi.ss.usermodel.VerticalAlignment;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermission;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FesodSpreadsheetAdapterTest {

    @TempDir
    private Path tempDir;

    @Test
    void workbookKeepsNumericAmountsAndIndependentBordersAndFonts() throws Exception {
        SpreadsheetPort adapter = new FesodSpreadsheetAdapter(new TemporaryExchangeFileManager(tempDir));
        var cell = new SpreadsheetWorkbookWriteRequest.Cell(0, new java.math.BigDecimal("-1234.50"),
                "#,##0.00;[Red](#,##0.00);\"—\"", false, false,
                "RIGHT", "MIDDLE", "NONE", "NONE", 18, "#123456", "NONE", "NONE", "THIN", "NONE");
        var request = new SpreadsheetWorkbookWriteRequest("financial", List.of(
                new SpreadsheetWorkbookWriteRequest.Sheet("Report", List.of(
                        new SpreadsheetWorkbookWriteRequest.Row(0, null, List.of(cell))), Map.of(), List.of())));
        try (GeneratedSpreadsheet generated = adapter.writeWorkbook(request);
             XSSFWorkbook workbook = new XSSFWorkbook(Files.newInputStream(generated.path()))) {
            var result = workbook.getSheetAt(0).getRow(0).getCell(0);
            assertThat(result.getCellType()).isEqualTo(org.apache.poi.ss.usermodel.CellType.NUMERIC);
            assertThat(result.getNumericCellValue()).isEqualTo(-1234.5);
            assertThat(result.getCellStyle().getBorderTop()).isEqualTo(BorderStyle.NONE);
            assertThat(result.getCellStyle().getBorderBottom()).isEqualTo(BorderStyle.THIN);
            var font = workbook.getFontAt(result.getCellStyle().getFontIndex());
            assertThat(font.getFontHeightInPoints()).isEqualTo((short) 18);
            assertThat(font.getXSSFColor().getARGBHex()).endsWith("123456");
        }
    }

    @Test
    void writeWorkbookPreservesDimensionsAndBasicCellStyles() throws Exception {
        SpreadsheetPort adapter = new FesodSpreadsheetAdapter(new TemporaryExchangeFileManager(tempDir));
        SpreadsheetWorkbookWriteRequest request = new SpreadsheetWorkbookWriteRequest("styled", List.of(
                new SpreadsheetWorkbookWriteRequest.Sheet("Summary", List.of(
                        new SpreadsheetWorkbookWriteRequest.Row(2, 24F, List.of(
                                new SpreadsheetWorkbookWriteRequest.Cell(1, "value", "0.00", true, true,
                                        "CENTER", "MIDDLE", "THIN", "YELLOW")))), Map.of(1, 4096), List.of())));

        try (GeneratedSpreadsheet generated = adapter.writeWorkbook(request);
             XSSFWorkbook workbook = new XSSFWorkbook(Files.newInputStream(generated.path()))) {
            var sheet = workbook.getSheet("Summary");
            var row = sheet.getRow(2);
            var style = row.getCell(1).getCellStyle();
            assertThat(sheet.getColumnWidth(1)).isEqualTo(4096);
            assertThat(row.getHeightInPoints()).isEqualTo(24F);
            assertThat(style.getAlignment()).isEqualTo(HorizontalAlignment.CENTER);
            assertThat(style.getVerticalAlignment()).isEqualTo(VerticalAlignment.CENTER);
            assertThat(style.getBorderTop()).isEqualTo(BorderStyle.THIN);
            assertThat(style.getFillForegroundColor()).isNotZero();
        }
    }

    @Test
    void writeWorkbookWithStableMetadataSerializesColumnsInNumericOrder() throws Exception {
        SpreadsheetPort adapter = new FesodSpreadsheetAdapter(new TemporaryExchangeFileManager(tempDir));
        var widths = Map.of(17, 1750, 3, 1400, 11, 1600, 0, 1300, 8, 1500);
        var sheet = new SpreadsheetWorkbookWriteRequest.Sheet("Summary", List.of(), widths, List.of());
        var request = new SpreadsheetWorkbookWriteRequest("reproducible", List.of(sheet),
                Instant.parse("2026-11-01T09:30:00Z"));

        try (GeneratedSpreadsheet generated = adapter.writeWorkbook(request)) {
            String worksheetXml = WorkbookXmlTestSupport.entry(generated.path(), "xl/worksheets/sheet1.xml");
            var columns = Pattern.compile("<col\\b[^>]*\\bmin=\"(\\d+)\"").matcher(worksheetXml).results()
                    .map(match -> Integer.parseInt(match.group(1))).toList();
            assertThat(columns).containsExactly(1, 4, 9, 12, 18);
        }
    }

    @Test
    void writeWorkbookReusesEquivalentStylesAndFonts() throws Exception {
        SpreadsheetPort adapter = new FesodSpreadsheetAdapter(new TemporaryExchangeFileManager(tempDir));
        List<SpreadsheetWorkbookWriteRequest.Cell> cells = java.util.stream.IntStream.range(0, 200)
                .mapToObj(column -> new SpreadsheetWorkbookWriteRequest.Cell(
                        column, column, "0.00", true, false, "RIGHT", "MIDDLE", "THIN", "YELLOW"))
                .toList();
        SpreadsheetWorkbookWriteRequest request = new SpreadsheetWorkbookWriteRequest("cached-styles", List.of(
                new SpreadsheetWorkbookWriteRequest.Sheet("Summary", List.of(
                        new SpreadsheetWorkbookWriteRequest.Row(0, null, cells)), Map.of(), List.of())));

        try (GeneratedSpreadsheet generated = adapter.writeWorkbook(request);
             XSSFWorkbook workbook = new XSSFWorkbook(Files.newInputStream(generated.path()))) {
            assertThat(workbook.getNumCellStyles()).isLessThanOrEqualTo(2);
            assertThat(workbook.getNumberOfFontsAsInt()).isLessThanOrEqualTo(2);
            assertThat(workbook.getSheet("Summary").getRow(0).getCell(199).getNumericCellValue())
                    .isEqualTo(199D);
        }
    }

    @Test
    void writeWorkbookConsumesRowsBeforeResolvingMerges() throws Exception {
        SpreadsheetPort adapter = new FesodSpreadsheetAdapter(new TemporaryExchangeFileManager(tempDir));
        AtomicInteger emittedRows = new AtomicInteger();
        SpreadsheetWorkbookWriteRequest.Sheet sheet = new SpreadsheetWorkbookWriteRequest.Sheet(
                "Summary",
                consumer -> {
                    consumer.accept(new SpreadsheetWorkbookWriteRequest.Row(0, null, List.of(
                            new SpreadsheetWorkbookWriteRequest.Cell(0, "header", null, false, false,
                                    null, null, null, null),
                            new SpreadsheetWorkbookWriteRequest.Cell(1, "header", null, false, false,
                                    null, null, null, null))));
                    emittedRows.incrementAndGet();
                },
                Map.of(),
                () -> {
                    assertThat(emittedRows).hasValue(1);
                    return List.of(new SpreadsheetWorkbookWriteRequest.Merge(0, 0, 0, 1));
                }
        );

        try (GeneratedSpreadsheet generated = adapter.writeWorkbook(
                new SpreadsheetWorkbookWriteRequest("streamed", List.of(sheet)));
             XSSFWorkbook workbook = new XSSFWorkbook(Files.newInputStream(generated.path()))) {
            assertThat(workbook.getSheet("Summary").getMergedRegions()).containsExactly(
                    new org.apache.poi.ss.util.CellRangeAddress(0, 0, 0, 1));
        }
    }

    @Test
    void readsDynamicRowsInConfiguredBatchesWithoutModelClasses() throws Exception {
        SpreadsheetPort adapter = new FesodSpreadsheetAdapter(new TemporaryExchangeFileManager(tempDir));
        Path workbook = workbook("Data", List.of("externalId", "name"), 2_017);
        List<SpreadsheetBatch> batches = new ArrayList<>();

        adapter.readBatches(new SpreadsheetReadRequest(
                workbook,
                SpreadsheetFormat.XLSX,
                "Data",
                1,
                1_000,
                10_000,
                20
        ), batches::add);

        assertThat(batches).hasSize(3);
        assertThat(batches.getFirst().rows()).hasSize(1_000);
        assertThat(batches.getLast().rows()).hasSize(17);
        assertThat(batches.getFirst().rows().getFirst().cells())
                .containsEntry("externalId", "EXT-1")
                .containsEntry("name", "Record 1");
        assertThat(batches.getLast().rows().getLast().cells())
                .containsEntry("externalId", "EXT-2017");
    }

    @Test
    void csvEscapesFormulaLikeTextAndLongIdsRemainStrings() throws Exception {
        SpreadsheetPort adapter = new FesodSpreadsheetAdapter(new TemporaryExchangeFileManager(tempDir));
        RowBatchSource rows = consumer -> consumer.accept(new SpreadsheetBatch(List.of(
                new SpreadsheetRow(1, orderedRow("name", "=2+2", "id", "9223372036854775807")),
                new SpreadsheetRow(2, orderedRow("name", "+SUM(A1:A2)", "id", "9002")),
                new SpreadsheetRow(3, orderedRow("name", "-cmd", "id", "9003")),
                new SpreadsheetRow(4, orderedRow("name", "@lookup", "id", "9004"))
        )));

        try (GeneratedSpreadsheet file = adapter.writeDirect(new SpreadsheetWriteRequest(
                SpreadsheetFormat.CSV,
                "Data",
                List.of("name", "id"),
                10,
                "export"
        ), rows)) {
            String csv = Files.readString(file.path(), StandardCharsets.UTF_8);

            assertThat(csv)
                    .contains("'=2+2,9223372036854775807")
                    .contains("'+SUM(A1:A2),9002")
                    .contains("'-cmd,9003")
                    .contains("'@lookup,9004");
        }
    }

    @Test
    void strictTemplateValidationStampsVeryHiddenIdentityMetadataBeforeSubmission() throws Exception {
        SpreadsheetPort adapter = new FesodSpreadsheetAdapter(new TemporaryExchangeFileManager(tempDir));
        Path source = workbook("Import", List.of("externalId", "name"), 0);
        String digest = sha256(source);

        try (GeneratedSpreadsheet stamped = adapter.stampTemplate(new SpreadsheetTemplateStampRequest(
                source,
                "record-import",
                3L,
                digest,
                "record-import-v3"
        ))) {
            Map<String, String> metadata = WorkbookXmlTestSupport.readMetadata(stamped.path());

            assertThat(metadata)
                    .containsEntry("templateCode", "record-import")
                    .containsEntry("version", "3")
                    .containsEntry("contentDigest", digest);
            assertThat(WorkbookXmlTestSupport.isSheetVeryHidden(stamped.path(), "_exchange_meta")).isTrue();
            assertThat(Files.exists(source)).isTrue();
        }
    }

    @Test
    void readsStampedStrictTemplateAfterStrictValidation() throws Exception {
        SpreadsheetPort adapter = new FesodSpreadsheetAdapter(new TemporaryExchangeFileManager(tempDir));
        Path source = workbook("Import", List.of("externalId", "name"), 1);
        String digest = sha256(source);

        try (GeneratedSpreadsheet stamped = adapter.stampTemplate(new SpreadsheetTemplateStampRequest(
                source,
                "record-import",
                3L,
                digest,
                "record-import-v3"
        ))) {
            assertThat(adapter.validate(new SpreadsheetValidationRequest(
                    stamped.path(),
                    SpreadsheetFormat.XLSX,
                    "Import",
                    List.of("externalId", "name"),
                    1,
                    100,
                    20,
                    true,
                    "record-import",
                    3L,
                    digest
            )).errors()).isEmpty();

            List<SpreadsheetBatch> batches = new ArrayList<>();
            adapter.readBatches(new SpreadsheetReadRequest(
                    stamped.path(),
                    SpreadsheetFormat.XLSX,
                    "Import",
                    1,
                    100,
                    100,
                    20
            ), batches::add);

            assertThat(batches).hasSize(1);
            assertThat(batches.getFirst().rows().getFirst().cells())
                    .containsEntry("externalId", "EXT-1")
                    .containsEntry("name", "Record 1");
        }
    }

    @Test
    void validateRejectsUnsupportedExtensionBeforeReadingWorkbook() throws Exception {
        SpreadsheetPort adapter = new FesodSpreadsheetAdapter(new TemporaryExchangeFileManager(tempDir));
        Path xlsm = tempDir.resolve("macro.xlsm");
        Files.writeString(xlsm, "not a workbook", StandardCharsets.UTF_8);

        assertThat(adapter.validate(new SpreadsheetValidationRequest(
                xlsm,
                SpreadsheetFormat.XLSX,
                "Data",
                List.of("externalId"),
                1,
                100,
                20
        )).errors())
                .extracting(SpreadsheetError::code)
                .contains("EXCHANGE_SPREADSHEET_UNSUPPORTED_FORMAT");
    }

    @Test
    void rowLimitFailureDeletesPartialCsvOutput() throws Exception {
        SpreadsheetPort adapter = new FesodSpreadsheetAdapter(new TemporaryExchangeFileManager(tempDir));
        RowBatchSource rows = consumer -> consumer.accept(new SpreadsheetBatch(List.of(
                new SpreadsheetRow(1, orderedRow("name", "first", "id", "1")),
                new SpreadsheetRow(2, orderedRow("name", "second", "id", "2"))
        )));

        assertThatThrownBy(() -> adapter.writeDirect(new SpreadsheetWriteRequest(
                SpreadsheetFormat.CSV,
                "Data",
                List.of("name", "id"),
                1,
                "limited"
        ), rows)).isInstanceOf(SpreadsheetProcessingException.class)
                .hasMessageContaining("EXCHANGE_SPREADSHEET_ROW_LIMIT_EXCEEDED");

        assertThat(generatedFiles()).isEmpty();
    }

    @Test
    void tempFilesUsePrivateRootAndQuotaOverflowDeletesGeneratedOutput() throws Exception {
        Path managedRoot = tempDir.resolve("managed-temp");
        SpreadsheetPort adapter = new FesodSpreadsheetAdapter(new TemporaryExchangeFileManager(managedRoot, 32, 10));
        RowBatchSource rows = consumer -> consumer.accept(new SpreadsheetBatch(List.of(
                new SpreadsheetRow(1, orderedRow("name", "this row exceeds quota", "id", "9223372036854775807"))
        )));

        assertThatThrownBy(() -> adapter.writeDirect(new SpreadsheetWriteRequest(
                SpreadsheetFormat.CSV,
                "Data",
                List.of("name", "id"),
                10,
                "quota"
        ), rows)).isInstanceOf(SpreadsheetProcessingException.class)
                .hasMessageContaining("EXCHANGE_TEMP_FILE_QUOTA_EXCEEDED");

        if (supportsPosixPermissions(managedRoot)) {
            assertThat(Files.getPosixFilePermissions(managedRoot))
                    .containsExactlyInAnyOrder(
                            PosixFilePermission.OWNER_READ,
                            PosixFilePermission.OWNER_WRITE,
                            PosixFilePermission.OWNER_EXECUTE
                    );
        }
        assertThat(generatedFiles(managedRoot)).isEmpty();
    }

    @Test
    void stampFailureDeletesTaskPrivateCopy() throws Exception {
        SpreadsheetPort adapter = new FesodSpreadsheetAdapter(new TemporaryExchangeFileManager(tempDir));
        Path invalidSource = tempDir.resolve("source.xlsx");
        Files.writeString(invalidSource, "invalid workbook", StandardCharsets.UTF_8);

        assertThatThrownBy(() -> adapter.stampTemplate(new SpreadsheetTemplateStampRequest(
                invalidSource,
                "record-import",
                3L,
                "digest",
                "broken-template"
        ))).isInstanceOf(SpreadsheetProcessingException.class)
                .hasMessageContaining("EXCHANGE_TEMPLATE_STAMP_FAILED");

        assertThat(generatedFiles())
                .containsExactly(invalidSource);
    }

    private Path workbook(String sheetName, List<String> headers, int rows) throws IOException {
        Path workbook = tempDir.resolve(sheetName + "-" + rows + ".xlsx");
        WorkbookXmlTestSupport.writeWorkbook(workbook, sheetName, headers, rows);
        return workbook;
    }

    private List<Path> generatedFiles() throws IOException {
        return generatedFiles(tempDir);
    }

    private List<Path> generatedFiles(Path root) throws IOException {
        if (!Files.exists(root)) {
            return List.of();
        }
        try (java.util.stream.Stream<Path> files = Files.list(root)) {
            return files.filter(Files::isRegularFile).sorted().toList();
        }
    }

    private static boolean supportsPosixPermissions(Path path) throws IOException {
        try {
            Files.getPosixFilePermissions(path);
            return true;
        } catch (UnsupportedOperationException ex) {
            return false;
        }
    }

    private static Map<String, String> orderedRow(String firstKey, String firstValue, String secondKey, String secondValue) {
        Map<String, String> row = new LinkedHashMap<>();
        row.put(firstKey, firstValue);
        row.put(secondKey, secondValue);
        return row;
    }

    private static String sha256(Path path) throws IOException {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(Files.readAllBytes(path)));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 is not available", ex);
        }
    }

    static final class WorkbookXmlTestSupport {

        private WorkbookXmlTestSupport() {
        }

        static void writeWorkbook(Path path, String sheetName, List<String> headers, int rows) throws IOException {
            try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(path))) {
                put(zip, "[Content_Types].xml", """
                        <?xml version="1.0" encoding="UTF-8"?>
                        <Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
                          <Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
                          <Default Extension="xml" ContentType="application/xml"/>
                          <Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/>
                          <Override PartName="/xl/worksheets/sheet1.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/>
                        </Types>
                        """);
                put(zip, "_rels/.rels", """
                        <?xml version="1.0" encoding="UTF-8"?>
                        <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
                          <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="xl/workbook.xml"/>
                        </Relationships>
                        """);
                put(zip, "xl/workbook.xml", """
                        <?xml version="1.0" encoding="UTF-8"?>
                        <workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"
                                  xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
                          <sheets>
                            <sheet name="%s" sheetId="1" r:id="rId1"/>
                          </sheets>
                        </workbook>
                        """.formatted(escapeXml(sheetName)));
                put(zip, "xl/_rels/workbook.xml.rels", """
                        <?xml version="1.0" encoding="UTF-8"?>
                        <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
                          <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet1.xml"/>
                        </Relationships>
                        """);
                put(zip, "xl/worksheets/sheet1.xml", sheet(headers, rows));
            }
        }

        static Map<String, String> readMetadata(Path workbook) throws IOException {
            String metadata = WorkbookXmlTestSupport.entry(workbook, "xl/worksheets/sheet2.xml");
            Map<String, String> values = new LinkedHashMap<>();
            List<String> cells = WorkbookXmlTestSupport.inlineStrings(metadata);
            if (cells.isEmpty()) {
                List<String> sharedStrings = WorkbookXmlTestSupport.inlineStrings(
                        WorkbookXmlTestSupport.entry(workbook, "xl/sharedStrings.xml")
                );
                cells = WorkbookXmlTestSupport.sharedStringCells(metadata, sharedStrings);
            }
            for (int index = 0; index + 1 < cells.size(); index += 2) {
                values.put(cells.get(index), cells.get(index + 1));
            }
            return values;
        }

        static boolean isSheetVeryHidden(Path workbook, String sheetName) throws IOException {
            String workbookXml = WorkbookXmlTestSupport.entry(workbook, "xl/workbook.xml");
            return workbookXml.contains("name=\"" + sheetName + "\"")
                    && workbookXml.contains("state=\"veryHidden\"");
        }

        static String entry(Path workbook, String entryName) throws IOException {
            try (java.util.zip.ZipFile zip = new java.util.zip.ZipFile(workbook.toFile())) {
                ZipEntry entry = zip.getEntry(entryName);
                assertThat(entry).as(entryName).isNotNull();
                return new String(zip.getInputStream(entry).readAllBytes(), StandardCharsets.UTF_8);
            }
        }

        static List<String> inlineStrings(String sheetXml) {
            List<String> values = new ArrayList<>();
            java.util.regex.Matcher matcher = java.util.regex.Pattern
                    .compile("<t>(.*?)</t>")
                    .matcher(sheetXml);
            while (matcher.find()) {
                values.add(unescapeXml(matcher.group(1)));
            }
            return values;
        }

        static List<String> sharedStringCells(String sheetXml, List<String> sharedStrings) {
            List<String> values = new ArrayList<>();
            java.util.regex.Matcher matcher = java.util.regex.Pattern
                    .compile("<c[^>]*t=\"s\"[^>]*>\\s*<v>(\\d+)</v>\\s*</c>")
                    .matcher(sheetXml);
            while (matcher.find()) {
                int index = Integer.parseInt(matcher.group(1));
                values.add(sharedStrings.get(index));
            }
            return values;
        }

        private static String sheet(List<String> headers, int rows) {
            StringBuilder xml = new StringBuilder("""
                    <?xml version="1.0" encoding="UTF-8"?>
                    <worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
                      <sheetData>
                    """);
            appendRow(xml, 1, headers);
            for (int row = 1; row <= rows; row++) {
                appendRow(xml, row + 1, List.of("EXT-" + row, "Record " + row));
            }
            xml.append("""
                      </sheetData>
                    </worksheet>
                    """);
            return xml.toString();
        }

        private static void appendRow(StringBuilder xml, int rowNumber, List<String> values) {
            xml.append("    <row r=\"").append(rowNumber).append("\">\n");
            for (int column = 0; column < values.size(); column++) {
                xml.append("      <c r=\"")
                        .append(columnName(column))
                        .append(rowNumber)
                        .append("\" t=\"inlineStr\"><is><t>")
                        .append(escapeXml(values.get(column)))
                        .append("</t></is></c>\n");
            }
            xml.append("    </row>\n");
        }

        static void put(ZipOutputStream zip, String name, String content) throws IOException {
            zip.putNextEntry(new ZipEntry(name));
            zip.write(content.getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        }

        private static String columnName(int index) {
            return String.valueOf((char) ('A' + index));
        }

        private static String escapeXml(String value) {
            return value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                    .replace("\"", "&quot;");
        }

        private static String unescapeXml(String value) {
            return value.replace("&quot;", "\"").replace("&gt;", ">").replace("&lt;", "<")
                    .replace("&amp;", "&");
        }
    }
}
