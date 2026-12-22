package io.saasforge.reporting.adapter.render;

import io.saasforge.reporting.application.port.ReportSpreadsheetPort;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.font.PDType0Font;
import java.awt.Color;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.zip.GZIPInputStream;

/** Generic paginated workbook drawing. Consumes already evaluated values; never calculates report totals. */
public final class WorkbookPdfDocument {
    private static final float MARGIN = 30;
    private static final PDRectangle PAPER = new PDRectangle(PDRectangle.A4.getHeight(), PDRectangle.A4.getWidth());
    private static final float WIDTH = PAPER.getWidth() - 2 * MARGIN;
    private static final float TOP = PAPER.getHeight() - 48;
    private static final String ACCOUNTING = "#,##0.00;[Red](#,##0.00);\"—\"";

    public byte[] write(ReportSpreadsheetPort.Workbook workbook) {
        return write(workbook, null);
    }

    byte[] write(ReportSpreadsheetPort.Workbook workbook, Long documentIdSeed) {
        try (var document = new PDDocument(); var resource = WorkbookPdfDocument.class.getResourceAsStream("/reporting/fonts/NotoSansCJKtc-Regular.ttf.gz")) {
            if (resource == null) throw new IllegalStateException("workbook PDF font is missing");
            document.setDocumentId(documentIdSeed);
            PDFont font;
            try (var input = new GZIPInputStream(resource)) { font = PDType0Font.load(document, input, true); }
            for (var sheet : workbook.sheets()) drawSheet(document, font, sheet);
            var output = new ByteArrayOutputStream();
            document.save(output);
            if (output.size() > 50 * 1024 * 1024) throw new IllegalArgumentException("PDF exceeds the 50 MiB artifact budget");
            return output.toByteArray();
        } catch (IOException exception) { throw new UncheckedIOException("workbook PDF rendering failed", exception); }
    }

    private void drawSheet(PDDocument document, PDFont font, ReportSpreadsheetPort.Sheet sheet) throws IOException {
        int columns = Math.max(1, Math.max(sheet.columnWidths().keySet().stream().mapToInt(i -> i + 1).max().orElse(1),
                sheet.rows().stream().flatMap(row -> row.cells().stream()).mapToInt(cell -> cell.column() + 1).max().orElse(1)));
        float[] positions = new float[columns + 1];
        double weight = 0;
        for (int i = 0; i < columns; i++) weight += Math.max(1, sheet.columnWidths().getOrDefault(i, 2048));
        for (int i = 0; i < columns; i++) positions[i + 1] = positions[i] + (float) (WIDTH * Math.max(1, sheet.columnWidths().getOrDefault(i, 2048)) / weight);
        Map<Integer, Float> heights = new TreeMap<>();
        for (var row : sheet.rows()) {
            float height = row.height() == null ? 18 : Math.max(1, row.height());
            for (var cell : row.cells()) {
                var merge = merged(sheet, row.index(), cell.column());
                if (merge != null && (merge.firstRow() != row.index() || merge.firstColumn() != cell.column())) continue;
                float cellWidth = positions[merge == null ? cell.column() + 1 : merge.lastColumn() + 1] - positions[cell.column()];
                if (merge == null || merge.firstRow() == merge.lastRow()) height = Math.max(height,
                        wrap(font, display(cell), size(cell), cellWidth - 8).size() * (size(cell) + 3) + 6);
            }
            heights.put(row.index(), height);
        }
        PDPageContentStream stream = null;
        float y = MARGIN;
        try {
            for (var row : sheet.rows()) {
                float height = heights.get(row.index());
                float block = height;
                for (var merge : sheet.merges()) if (merge.firstRow() == row.index()) {
                    float mergedHeight = 0;
                    for (int i = merge.firstRow(); i <= merge.lastRow(); i++) mergedHeight += heights.getOrDefault(i, 18f);
                    block = Math.max(block, mergedHeight);
                }
                if (block > TOP - MARGIN) throw new IllegalArgumentException("a workbook row or merged block exceeds printable page height");
                if (stream == null || y - block < MARGIN) {
                    if (stream != null) stream.close();
                    if (document.getNumberOfPages() >= 1000) throw new IllegalArgumentException("PDF exceeds the 1000 page budget");
                    var page = new PDPage(PAPER); document.addPage(page);
                    stream = new PDPageContentStream(document, page); y = TOP;
                    text(stream, font, sheet.name(), 10, MARGIN, PAPER.getHeight() - 24, Color.DARK_GRAY, false, false);
                    text(stream, font, Integer.toString(document.getNumberOfPages()), 8, PAPER.getWidth() - 45, 16, Color.GRAY, false, false);
                }
                for (var cell : row.cells()) {
                    var merge = merged(sheet, row.index(), cell.column());
                    if (merge != null && (merge.firstRow() != row.index() || merge.firstColumn() != cell.column())) continue;
                    float x = MARGIN + positions[cell.column()];
                    float width = positions[merge == null ? cell.column() + 1 : merge.lastColumn() + 1] - positions[cell.column()];
                    float cellHeight = height;
                    if (merge != null) for (int i = row.index() + 1; i <= merge.lastRow(); i++) cellHeight += heights.getOrDefault(i, 18f);
                    drawCell(stream, font, cell, x, y, width, cellHeight);
                }
                y -= height;
            }
        } finally { if (stream != null) stream.close(); }
    }

    private static ReportSpreadsheetPort.Merge merged(ReportSpreadsheetPort.Sheet sheet, int row, int column) {
        return sheet.merges().stream().filter(m -> row >= m.firstRow() && row <= m.lastRow() && column >= m.firstColumn() && column <= m.lastColumn()).findFirst().orElse(null);
    }
    private static float size(ReportSpreadsheetPort.Cell cell) { return cell.style() == null || cell.style().fontSize() == null ? 10 : cell.style().fontSize(); }
    private static String display(ReportSpreadsheetPort.Cell cell) {
        if (cell.value() == null) return "";
        if (!(cell.value() instanceof BigDecimal number) || cell.style() == null || cell.style().numberFormat() == null) return cell.value().toString();
        String format = cell.style().numberFormat();
        if (!List.of("0", "0.00", "#,##0.00", ACCOUNTING).contains(format)) return number.toPlainString();
        BigDecimal rounded = number.setScale(format.equals("0") ? 0 : 2, RoundingMode.HALF_EVEN);
        if (ACCOUNTING.equals(format) && rounded.signum() == 0) return "—";
        var decimal = new DecimalFormat(ACCOUNTING.equals(format) ? "#,##0.00" : format, DecimalFormatSymbols.getInstance(Locale.ROOT));
        decimal.setRoundingMode(RoundingMode.HALF_EVEN);
        return ACCOUNTING.equals(format) && rounded.signum() < 0 ? "(" + decimal.format(rounded.abs()) + ")" : decimal.format(rounded);
    }
    private static List<String> wrap(PDFont font, String value, float size, float width) throws IOException {
        var lines = new ArrayList<String>();
        for (String paragraph : value.replace("\t", "    ").split("\n", -1)) {
            var current = new StringBuilder();
            for (int offset = 0; offset < paragraph.length();) {
                int point = paragraph.codePointAt(offset); offset += Character.charCount(point);
                if (Character.isISOControl(point)) continue;
                String next = new String(Character.toChars(point));
                if (!current.isEmpty() && font.getStringWidth(current + next) * size / 1000 > width) { lines.add(current.toString()); current.setLength(0); }
                current.append(next);
            }
            lines.add(current.toString());
        }
        return lines;
    }
    private static void drawCell(PDPageContentStream stream, PDFont font, ReportSpreadsheetPort.Cell cell, float x, float top, float width, float height) throws IOException {
        var style = cell.style();
        if (style != null && style.fill() != null) { stream.setNonStrokingColor(color(style.fill(), Color.WHITE)); stream.addRect(x, top - height, width, height); stream.fill(); }
        if (style != null) {
            edge(stream, style.borderTop() == null ? style.border() : style.borderTop(), x, top, x + width, top);
            edge(stream, style.borderBottom() == null ? style.border() : style.borderBottom(), x, top - height, x + width, top - height);
            edge(stream, style.borderLeft() == null ? style.border() : style.borderLeft(), x, top, x, top - height);
            edge(stream, style.borderRight() == null ? style.border() : style.borderRight(), x + width, top, x + width, top - height);
        }
        float size = size(cell); var lines = wrap(font, display(cell), size, width - 8);
        if (lines.size() * (size + 3) + 3 > height) throw new IllegalArgumentException("merged workbook text exceeds its printable height");
        float textHeight = lines.size() * (size + 3);
        float inset = style != null && "BOTTOM".equals(style.verticalAlignment()) ? height - textHeight
                : style != null && "MIDDLE".equals(style.verticalAlignment()) ? (height - textHeight) / 2 : 3;
        float baseline = top - size - Math.max(3, inset);
        Color ink = style == null ? Color.BLACK : color(style.fontColor(), Color.BLACK);
        if (style != null && ACCOUNTING.equals(style.numberFormat()) && cell.value() instanceof BigDecimal amount && amount.setScale(2, RoundingMode.HALF_EVEN).signum() < 0) ink = Color.RED;
        for (String line : lines) {
            float length = font.getStringWidth(line) * size / 1000;
            float left = style != null && "RIGHT".equalsIgnoreCase(style.horizontalAlignment()) ? x + width - length - 4
                    : style != null && "CENTER".equalsIgnoreCase(style.horizontalAlignment()) ? x + (width - length) / 2 : x + 4;
            text(stream, font, line, size, left, baseline, ink, style != null && style.bold(), style != null && style.italic()); baseline -= size + 3;
        }
    }
    private static Color color(String value, Color fallback) { try { return value == null ? fallback : switch (value) { case "GRAY" -> new Color(0xf1f5f9); case "BLUE" -> new Color(0xdbeafe); case "GREEN" -> new Color(0xdcfce7); case "YELLOW" -> new Color(0xfef9c3); case "RED" -> new Color(0xfee2e2); default -> Color.decode(value); }; } catch (NumberFormatException ignored) { return fallback; } }
    private static void edge(PDPageContentStream stream, String border, float x, float y, float endX, float endY) throws IOException {
        if (border == null || "NONE".equalsIgnoreCase(border)) return;
        stream.setStrokingColor(Color.BLACK); stream.setLineWidth("THICK".equalsIgnoreCase(border) ? 2f : "MEDIUM".equalsIgnoreCase(border) ? 1f : .5f);
        stream.moveTo(x, y); stream.lineTo(endX, endY); stream.stroke();
        if ("DOUBLE".equalsIgnoreCase(border) && y == endY) { stream.moveTo(x, y - 2); stream.lineTo(endX, y - 2); stream.stroke(); }
    }
    private static void text(PDPageContentStream stream, PDFont font, String value, float size, float x, float y, Color color, boolean bold, boolean italic) throws IOException {
        stream.setNonStrokingColor(color); stream.setStrokingColor(color);
        stream.setRenderingMode(bold ? org.apache.pdfbox.pdmodel.graphics.state.RenderingMode.FILL_STROKE : org.apache.pdfbox.pdmodel.graphics.state.RenderingMode.FILL);
        stream.setLineWidth(.2f); stream.beginText(); stream.setFont(font, size); stream.setTextMatrix(new org.apache.pdfbox.util.Matrix(1, 0, italic ? .2f : 0, 1, x, y)); stream.showText(value); stream.endText();
    }
}
