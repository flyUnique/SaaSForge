package io.saasforge.dataexchange.adapter.spreadsheet.fesod;

import io.saasforge.dataexchange.application.port.SpreadsheetPort;
import io.saasforge.dataexchange.application.spreadsheet.GeneratedSpreadsheet;
import io.saasforge.dataexchange.application.spreadsheet.RowBatchSource;
import io.saasforge.dataexchange.application.spreadsheet.SpreadsheetBatch;
import io.saasforge.dataexchange.application.spreadsheet.SpreadsheetBatchConsumer;
import io.saasforge.dataexchange.application.spreadsheet.SpreadsheetError;
import io.saasforge.dataexchange.application.spreadsheet.SpreadsheetFillRequest;
import io.saasforge.dataexchange.application.spreadsheet.SpreadsheetFormat;
import io.saasforge.dataexchange.application.spreadsheet.SpreadsheetReadRequest;
import io.saasforge.dataexchange.application.spreadsheet.SpreadsheetRow;
import io.saasforge.dataexchange.application.spreadsheet.SpreadsheetTemplateStampRequest;
import io.saasforge.dataexchange.application.spreadsheet.SpreadsheetValidationRequest;
import io.saasforge.dataexchange.application.spreadsheet.SpreadsheetValidationResult;
import io.saasforge.dataexchange.application.spreadsheet.SpreadsheetWriteRequest;
import io.saasforge.dataexchange.application.spreadsheet.SpreadsheetWorkbookWriteRequest;
import org.apache.fesod.sheet.ExcelWriter;
import org.apache.fesod.sheet.FesodSheet;
import org.apache.fesod.sheet.support.ExcelTypeEnum;
import org.apache.fesod.sheet.write.metadata.WriteSheet;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.SheetVisibility;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.DataFormat;
import org.apache.poi.ss.usermodel.Font;
import org.apache.poi.ss.usermodel.BorderStyle;
import org.apache.poi.ss.usermodel.FillPatternType;
import org.apache.poi.ss.usermodel.HorizontalAlignment;
import org.apache.poi.ss.usermodel.IndexedColors;
import org.apache.poi.ss.usermodel.VerticalAlignment;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.apache.poi.xssf.streaming.SXSSFWorkbook;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.concurrent.atomic.AtomicLong;

public class FesodSpreadsheetAdapter implements SpreadsheetPort {

    private static final String METADATA_SHEET_NAME = "_exchange_meta";

    private final TemporaryExchangeFileManager tempFiles;
    private final SpreadsheetSecurityInspector securityInspector;

    public FesodSpreadsheetAdapter(TemporaryExchangeFileManager tempFiles) {
        this(tempFiles, new SpreadsheetSecurityInspector());
    }

    public FesodSpreadsheetAdapter(TemporaryExchangeFileManager tempFiles, SpreadsheetSecurityInspector securityInspector) {
        if (tempFiles == null) {
            throw new IllegalArgumentException("tempFiles must not be null");
        }
        if (securityInspector == null) {
            throw new IllegalArgumentException("securityInspector must not be null");
        }
        this.tempFiles = tempFiles;
        this.securityInspector = securityInspector;
    }

    @Override
    public SpreadsheetValidationResult validate(SpreadsheetValidationRequest request) {
        return new SpreadsheetValidationResult(securityInspector.inspect(request));
    }

    @Override
    public void readBatches(SpreadsheetReadRequest request, SpreadsheetBatchConsumer consumer) {
        SpreadsheetValidationResult validation = validate(new SpreadsheetValidationRequest(
                request.path(),
                request.format(),
                request.sheetName(),
                List.of(),
                request.headerRowNumber(),
                request.maxRows(),
                request.maxColumns()
        ));
        if (!validation.valid()) {
            SpreadsheetError firstError = validation.errors().getFirst();
            throw new SpreadsheetProcessingException(firstError.code());
        }
        FesodBatchReadListener listener = new FesodBatchReadListener(request, consumer);
        FesodSheet.read(request.path().toFile(), listener)
                .headRowNumber(request.headerRowNumber())
                .ignoreEmptyRow(true)
                .sheet(request.sheetName())
                .doRead();
    }

    @Override
    public GeneratedSpreadsheet writeDirect(SpreadsheetWriteRequest request, RowBatchSource rows) {
        if (request.format() == SpreadsheetFormat.CSV) {
            return writeCsv(request, rows);
        }
        if (request.format() == SpreadsheetFormat.XLSX) {
            return writeXlsx(request, rows);
        }
        throw new SpreadsheetProcessingException("EXCHANGE_SPREADSHEET_UNSUPPORTED_FORMAT");
    }

    @Override
    public GeneratedSpreadsheet writeWorkbook(SpreadsheetWorkbookWriteRequest request) {
        Path output = tempFiles.create(request.filenamePrefix(), SpreadsheetFormat.XLSX);
        boolean success = false;
        SXSSFWorkbook workbook = new SXSSFWorkbook(100);
        workbook.setCompressTempFiles(true);
        boolean reproducible = request.createdAt() != null;
        try (workbook; java.io.OutputStream stream = Files.newOutputStream(output)) {
            if (reproducible) {
                workbook.getXSSFWorkbook().getProperties().getCoreProperties()
                        .setCreated(Optional.of(Date.from(request.createdAt())));
            }
            AtomicLong rowCount = new AtomicLong();
            DataFormat dataFormat = workbook.createDataFormat();
            Map<WorkbookStyleKey, CellStyle> styles = new HashMap<>();
            Map<WorkbookFontKey, Font> fonts = new HashMap<>();
            for (SpreadsheetWorkbookWriteRequest.Sheet input : request.sheets()) {
                Sheet sheet = workbook.createSheet(input.name());
                var widths = reproducible ? new TreeMap<>(input.widths()) : input.widths();
                widths.forEach(sheet::setColumnWidth);
                input.rows().readRows(inputRow -> {
                    Row row = sheet.createRow(inputRow.index());
                    if (inputRow.height() != null) row.setHeightInPoints(inputRow.height());
                    for (SpreadsheetWorkbookWriteRequest.Cell inputCell : inputRow.cells()) {
                        Cell cell = row.createCell(inputCell.column());
                        writeWorkbookCell(cell, inputCell.value());
                        cell.setCellStyle(workbookStyle(
                                workbook, dataFormat, styles, fonts, inputCell));
                    }
                    rowCount.incrementAndGet();
                });
                for (SpreadsheetWorkbookWriteRequest.Merge merge : input.merges().get()) {
                    sheet.addMergedRegion(new CellRangeAddress(
                            merge.firstRow(), merge.lastRow(),
                            merge.firstColumn(), merge.lastColumn()));
                }
            }
            workbook.write(stream);
            GeneratedSpreadsheet generated = generated(output, request.filenamePrefix(), SpreadsheetFormat.XLSX, rowCount.get());
            success = true;
            return generated;
        } catch (IOException exception) { throw new SpreadsheetProcessingException("EXCHANGE_XLSX_WRITE_FAILED", exception); }
        finally {
            workbook.dispose();
            if (!success) tempFiles.deleteQuietly(output);
        }
    }

    private static CellStyle workbookStyle(
            SXSSFWorkbook workbook,
            DataFormat dataFormat,
            Map<WorkbookStyleKey, CellStyle> styles,
            Map<WorkbookFontKey, Font> fonts,
            SpreadsheetWorkbookWriteRequest.Cell input
    ) {
        WorkbookStyleKey key = new WorkbookStyleKey(
                input.numberFormat(), input.bold(), input.italic(), input.horizontalAlignment(),
                input.verticalAlignment(), input.border(), input.fill(), input.fontSize(), input.fontColor(),
                input.borderTop(), input.borderRight(), input.borderBottom(), input.borderLeft());
        return styles.computeIfAbsent(key, ignored -> {
            CellStyle style = workbook.createCellStyle();
            WorkbookFontKey fontKey = new WorkbookFontKey(input.bold(), input.italic(), input.fontSize(), input.fontColor());
            Font font = fonts.computeIfAbsent(fontKey, unused -> {
                Font created = workbook.createFont();
                created.setBold(input.bold());
                created.setItalic(input.italic());
                if (input.fontSize() != null) created.setFontHeightInPoints(input.fontSize().shortValue());
                if (input.fontColor() != null) {
                    ((org.apache.poi.xssf.usermodel.XSSFFont) created).setColor(new org.apache.poi.xssf.usermodel.XSSFColor(
                            java.util.HexFormat.of().parseHex(input.fontColor().substring(1)), null));
                }
                return created;
            });
            style.setFont(font);
            style.setAlignment(horizontalAlignment(input.horizontalAlignment()));
            style.setVerticalAlignment(verticalAlignment(input.verticalAlignment()));
            BorderStyle border = borderStyle(input.border());
            style.setBorderTop(input.borderTop() == null ? border : borderStyle(input.borderTop()));
            style.setBorderRight(input.borderRight() == null ? border : borderStyle(input.borderRight()));
            style.setBorderBottom(input.borderBottom() == null ? border : borderStyle(input.borderBottom()));
            style.setBorderLeft(input.borderLeft() == null ? border : borderStyle(input.borderLeft()));
            IndexedColors fill = fillColor(input.fill());
            if (fill != null) {
                style.setFillForegroundColor(fill.getIndex());
                style.setFillPattern(FillPatternType.SOLID_FOREGROUND);
            }
            if (input.numberFormat() != null) {
                style.setDataFormat(dataFormat.getFormat(input.numberFormat()));
            }
            return style;
        });
    }

    private record WorkbookStyleKey(
            String numberFormat,
            boolean bold,
            boolean italic,
            String horizontalAlignment,
            String verticalAlignment,
            String border,
            String fill, Integer fontSize, String fontColor,
            String borderTop, String borderRight, String borderBottom, String borderLeft
    ) {
    }

    private record WorkbookFontKey(boolean bold, boolean italic, Integer fontSize, String fontColor) {
    }

    private static void writeWorkbookCell(Cell cell, Object value) {
        if (value == null) return;
        if (value instanceof Number number) cell.setCellValue(number.doubleValue());
        else if (value instanceof Boolean bool) cell.setCellValue(bool);
        else if (value instanceof java.time.LocalDate date) cell.setCellValue(date);
        else if (value instanceof java.time.Instant instant) cell.setCellValue(java.util.Date.from(instant));
        else cell.setCellValue(value.toString());
    }

    private static HorizontalAlignment horizontalAlignment(String value) {
        if ("LEFT".equals(value)) return HorizontalAlignment.LEFT;
        if ("CENTER".equals(value)) return HorizontalAlignment.CENTER;
        if ("RIGHT".equals(value)) return HorizontalAlignment.RIGHT;
        return HorizontalAlignment.GENERAL;
    }

    private static VerticalAlignment verticalAlignment(String value) {
        if ("TOP".equals(value)) return VerticalAlignment.TOP;
        if ("MIDDLE".equals(value)) return VerticalAlignment.CENTER;
        if ("BOTTOM".equals(value)) return VerticalAlignment.BOTTOM;
        return VerticalAlignment.BOTTOM;
    }

    private static BorderStyle borderStyle(String value) {
        if ("THIN".equals(value)) return BorderStyle.THIN;
        if ("MEDIUM".equals(value)) return BorderStyle.MEDIUM;
        if ("THICK".equals(value)) return BorderStyle.THICK;
        return BorderStyle.NONE;
    }

    private static IndexedColors fillColor(String value) {
        if ("GRAY".equals(value)) return IndexedColors.GREY_25_PERCENT;
        if ("BLUE".equals(value)) return IndexedColors.LIGHT_BLUE;
        if ("GREEN".equals(value)) return IndexedColors.LIGHT_GREEN;
        if ("YELLOW".equals(value)) return IndexedColors.YELLOW;
        if ("RED".equals(value)) return IndexedColors.RED;
        return null;
    }

    @Override
    public GeneratedSpreadsheet fillTemplate(SpreadsheetFillRequest request, RowBatchSource rows) {
        Path output = tempFiles.create(request.filenamePrefix(), SpreadsheetFormat.XLSX);
        boolean success = false;
        try {
            Files.copy(request.templatePath(), output, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            GeneratedSpreadsheet generated = generated(output, request.filenamePrefix(), SpreadsheetFormat.XLSX, 0);
            success = true;
            return generated;
        } catch (IOException ex) {
            throw new SpreadsheetProcessingException("EXCHANGE_TEMPLATE_FILL_FAILED", ex);
        } finally {
            if (!success) {
                tempFiles.deleteQuietly(output);
            }
        }
    }

    @Override
    public GeneratedSpreadsheet stampTemplate(SpreadsheetTemplateStampRequest request) {
        Path output = tempFiles.create(request.filenamePrefix(), SpreadsheetFormat.XLSX);
        boolean success = false;
        try {
            Files.copy(request.sourcePath(), output, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            try (XSSFWorkbook workbook = new XSSFWorkbook(Files.newInputStream(output))) {
                removeMetadataSheet(workbook);
                Sheet sheet = workbook.createSheet(METADATA_SHEET_NAME);
                appendMetadata(sheet, "templateCode", request.templateCode());
                appendMetadata(sheet, "version", request.templateVersionId().toString());
                appendMetadata(sheet, "contentDigest", request.contentDigest());
                workbook.setSheetVisibility(workbook.getSheetIndex(sheet), SheetVisibility.VERY_HIDDEN);
                try (java.io.OutputStream outputStream = Files.newOutputStream(output)) {
                    workbook.write(outputStream);
                }
            }
            GeneratedSpreadsheet generated = generated(output, request.filenamePrefix(), SpreadsheetFormat.XLSX, 0);
            success = true;
            return generated;
        } catch (IOException ex) {
            throw new SpreadsheetProcessingException("EXCHANGE_TEMPLATE_STAMP_FAILED", ex);
        } catch (RuntimeException ex) {
            throw new SpreadsheetProcessingException("EXCHANGE_TEMPLATE_STAMP_FAILED", ex);
        } finally {
            if (!success) {
                tempFiles.deleteQuietly(output);
            }
        }
    }

    private GeneratedSpreadsheet writeCsv(SpreadsheetWriteRequest request, RowBatchSource rows) {
        Path output = tempFiles.create(request.filenamePrefix(), SpreadsheetFormat.CSV);
        AtomicLong rowCount = new AtomicLong();
        boolean success = false;
        try (java.io.BufferedWriter writer = Files.newBufferedWriter(output, StandardCharsets.UTF_8)) {
            writer.write(csvLine(request.headers()));
            writer.newLine();
            rows.readBatches(batch -> writeCsvBatch(writer, request, batch, rowCount));
            writer.flush();
            GeneratedSpreadsheet generated = generated(output, request.filenamePrefix(), SpreadsheetFormat.CSV, rowCount.get());
            success = true;
            return generated;
        } catch (IOException ex) {
            throw new SpreadsheetProcessingException("EXCHANGE_CSV_WRITE_FAILED", ex);
        } finally {
            if (!success) {
                tempFiles.deleteQuietly(output);
            }
        }
    }

    private void writeCsvBatch(
            java.io.BufferedWriter writer,
            SpreadsheetWriteRequest request,
            SpreadsheetBatch batch,
            AtomicLong rowCount
    ) {
        for (SpreadsheetRow row : batch.rows()) {
            if (rowCount.incrementAndGet() > request.maxRows()) {
                throw new SpreadsheetProcessingException("EXCHANGE_SPREADSHEET_ROW_LIMIT_EXCEEDED");
            }
            try {
                writer.write(csvLine(valuesForHeaders(request.headers(), row.cells())));
                writer.newLine();
            } catch (IOException ex) {
                throw new UncheckedIOException(ex);
            }
        }
    }

    private GeneratedSpreadsheet writeXlsx(SpreadsheetWriteRequest request, RowBatchSource rows) {
        Path output = tempFiles.create(request.filenamePrefix(), SpreadsheetFormat.XLSX);
        AtomicLong rowCount = new AtomicLong();
        boolean success = false;
        try (ExcelWriter writer = FesodSheet.write(output.toFile())
                .excelType(ExcelTypeEnum.XLSX)
                .head(fesodHead(request.headers()))
                .build()) {
            WriteSheet sheet = FesodSheet.writerSheet(request.sheetName()).build();
            rows.readBatches(batch -> writeXlsxBatch(writer, sheet, request, batch, rowCount));
            writer.finish();
            GeneratedSpreadsheet generated = generated(output, request.filenamePrefix(), SpreadsheetFormat.XLSX, rowCount.get());
            success = true;
            return generated;
        } catch (IOException ex) {
            throw new SpreadsheetProcessingException("EXCHANGE_XLSX_WRITE_FAILED", ex);
        } finally {
            if (!success) {
                tempFiles.deleteQuietly(output);
            }
        }
    }

    private void writeXlsxBatch(
            ExcelWriter writer,
            WriteSheet sheet,
            SpreadsheetWriteRequest request,
            SpreadsheetBatch batch,
            AtomicLong rowCount
    ) {
        List<List<String>> data = new ArrayList<>();
        for (SpreadsheetRow row : batch.rows()) {
            if (rowCount.incrementAndGet() > request.maxRows()) {
                throw new SpreadsheetProcessingException("EXCHANGE_SPREADSHEET_ROW_LIMIT_EXCEEDED");
            }
            data.add(valuesForHeaders(request.headers(), row.cells()));
        }
        if (!data.isEmpty()) {
            writer.write(data, sheet);
        }
    }

    private GeneratedSpreadsheet generated(Path path, String filenamePrefix, SpreadsheetFormat format, long rowCount)
            throws IOException {
        tempFiles.verifyWithinQuota(path);
        String filename = filenamePrefix + format.extension();
        return new GeneratedSpreadsheet(
                path,
                filename,
                format.contentType(),
                Files.size(path),
                tempFiles.checksumSha256(path),
                rowCount
        );
    }

    private static List<List<String>> fesodHead(List<String> headers) {
        return headers.stream().map(List::of).toList();
    }

    private static List<String> valuesForHeaders(List<String> headers, Map<String, String> cells) {
        List<String> values = new ArrayList<>();
        for (String header : headers) {
            values.add(cells.getOrDefault(header, ""));
        }
        return values;
    }

    private static String csvLine(List<String> values) {
        return values.stream()
                .map(FesodSpreadsheetAdapter::escapeCsv)
                .reduce((left, right) -> left + "," + right)
                .orElse("");
    }

    private static String escapeCsv(String value) {
        String safe = escapeFormula(value == null ? "" : value);
        if (safe.contains(",") || safe.contains("\"") || safe.contains("\n") || safe.contains("\r")) {
            return "\"" + safe.replace("\"", "\"\"") + "\"";
        }
        return safe;
    }

    private static String escapeFormula(String value) {
        if (value.startsWith("=") || value.startsWith("+") || value.startsWith("-") || value.startsWith("@")) {
            return "'" + value;
        }
        return value;
    }

    private static void removeMetadataSheet(XSSFWorkbook workbook) {
        int index = workbook.getSheetIndex(METADATA_SHEET_NAME);
        if (index >= 0) {
            workbook.removeSheetAt(index);
        }
    }

    private static void appendMetadata(Sheet sheet, String key, String value) {
        int rowNumber = sheet.getPhysicalNumberOfRows() == 0 ? 0 : sheet.getLastRowNum() + 1;
        Row row = sheet.createRow(rowNumber);
        Cell keyCell = row.createCell(0);
        keyCell.setCellValue(key);
        Cell valueCell = row.createCell(1);
        valueCell.setCellValue(value);
    }
}
