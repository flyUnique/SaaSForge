package io.saasforge.document.adapter.docx;

import io.saasforge.document.port.DocxTextTemplateRenderPort;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFFooter;
import org.apache.poi.xwpf.usermodel.XWPFHeader;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFRun;
import org.apache.poi.xwpf.usermodel.XWPFTable;
import org.apache.poi.xwpf.usermodel.XWPFTableCell;
import org.apache.poi.xwpf.usermodel.XWPFTableRow;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTR;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public class PoiDocxTextTemplateRenderAdapter implements DocxTextTemplateRenderPort {

    @Override
    public byte[] render(byte[] templateDocx, Map<String, String> variables) {
        Objects.requireNonNull(templateDocx, "templateDocx must not be null");
        Objects.requireNonNull(variables, "variables must not be null");
        try (XWPFDocument document = new XWPFDocument(new ByteArrayInputStream(templateDocx))) {
            renderParagraphs(document.getParagraphs(), variables);
            renderTables(document.getTables(), variables);
            renderHeaders(document, variables);
            renderFooters(document, variables);

            ByteArrayOutputStream output = new ByteArrayOutputStream();
            document.write(output);
            return output.toByteArray();
        } catch (IOException | RuntimeException ex) {
            throw new IllegalArgumentException("failed to render DOCX text template", ex);
        }
    }

    private void renderHeaders(XWPFDocument document, Map<String, String> variables) {
        for (XWPFHeader header : document.getHeaderList()) {
            renderParagraphs(header.getParagraphs(), variables);
            renderTables(header.getTables(), variables);
        }
    }

    private void renderFooters(XWPFDocument document, Map<String, String> variables) {
        for (XWPFFooter footer : document.getFooterList()) {
            renderParagraphs(footer.getParagraphs(), variables);
            renderTables(footer.getTables(), variables);
        }
    }

    private void renderTables(List<XWPFTable> tables, Map<String, String> variables) {
        for (XWPFTable table : tables) {
            for (XWPFTableRow row : table.getRows()) {
                for (XWPFTableCell cell : row.getTableCells()) {
                    renderParagraphs(cell.getParagraphs(), variables);
                    renderTables(cell.getTables(), variables);
                }
            }
        }
    }

    private void renderParagraphs(List<XWPFParagraph> paragraphs, Map<String, String> variables) {
        for (XWPFParagraph paragraph : paragraphs) {
            renderParagraph(paragraph, variables);
        }
    }

    private void renderParagraph(XWPFParagraph paragraph, Map<String, String> variables) {
        List<RunSegment> segments = collectRunSegments(paragraph);
        if (segments.isEmpty()) {
            return;
        }

        StringBuilder text = new StringBuilder();
        for (RunSegment segment : segments) {
            text.append(segment.text());
        }

        List<TextReplacement> replacements = collectTextReplacements(text.toString(), variables);
        if (replacements.isEmpty()) {
            return;
        }

        List<MutableRunText> mutableRunTexts = new ArrayList<>(segments.size());
        for (RunSegment segment : segments) {
            mutableRunTexts.add(new MutableRunText(segment.text()));
        }

        List<TextReplacement> reverseReplacements = new ArrayList<>(replacements);
        Collections.reverse(reverseReplacements);
        for (TextReplacement replacement : reverseReplacements) {
            applyReplacement(replacement, segments, mutableRunTexts);
        }

        for (int index = 0; index < segments.size(); index++) {
            setRunText(segments.get(index).run(), mutableRunTexts.get(index).text());
        }
    }

    private List<RunSegment> collectRunSegments(XWPFParagraph paragraph) {
        List<RunSegment> segments = new ArrayList<>();
        int offset = 0;
        for (XWPFRun run : paragraph.getRuns()) {
            String text = run.text();
            if (text == null || text.isEmpty()) {
                continue;
            }
            int end = offset + text.length();
            segments.add(new RunSegment(run, offset, end, text));
            offset = end;
        }
        return segments;
    }

    private List<TextReplacement> collectTextReplacements(String text, Map<String, String> variables) {
        List<TextReplacement> replacements = new ArrayList<>();
        int cursor = 0;
        while (cursor < text.length()) {
            int start = text.indexOf("${", cursor);
            if (start < 0) {
                break;
            }
            int end = text.indexOf('}', start + 2);
            if (end < 0) {
                break;
            }
            String key = text.substring(start + 2, end);
            if (!key.isBlank() && variables.containsKey(key)) {
                String value = variables.get(key);
                replacements.add(new TextReplacement(start, end + 1, value == null ? "" : value));
            }
            cursor = end + 1;
        }
        return replacements;
    }

    private void applyReplacement(
            TextReplacement replacement,
            List<RunSegment> segments,
            List<MutableRunText> mutableRunTexts
    ) {
        RunLocation start = findLocation(segments, replacement.start());
        RunLocation end = findLocation(segments, replacement.end() - 1);
        if (start.runIndex() == end.runIndex()) {
            MutableRunText runText = mutableRunTexts.get(start.runIndex());
            runText.replace(start.localOffset(), end.localOffset() + 1, replacement.value());
            return;
        }

        MutableRunText firstRunText = mutableRunTexts.get(start.runIndex());
        firstRunText.replace(start.localOffset(), firstRunText.text().length(), replacement.value());
        for (int index = start.runIndex() + 1; index < end.runIndex(); index++) {
            mutableRunTexts.get(index).setText("");
        }
        MutableRunText lastRunText = mutableRunTexts.get(end.runIndex());
        lastRunText.replace(0, end.localOffset() + 1, "");
    }

    private RunLocation findLocation(List<RunSegment> segments, int offset) {
        for (int index = 0; index < segments.size(); index++) {
            RunSegment segment = segments.get(index);
            if (offset >= segment.start() && offset < segment.end()) {
                return new RunLocation(index, offset - segment.start());
            }
        }
        throw new IllegalArgumentException("run offset out of range: " + offset);
    }

    private void setRunText(XWPFRun run, String text) {
        CTR ctr = run.getCTR();
        int textNodeCount = ctr.sizeOfTArray();
        if (textNodeCount == 0) {
            run.setText(text);
            return;
        }
        run.setText(text, 0);
        for (int index = textNodeCount - 1; index > 0; index--) {
            ctr.removeT(index);
        }
    }

    private record RunSegment(XWPFRun run, int start, int end, String text) {
    }

    private record RunLocation(int runIndex, int localOffset) {
    }

    private record TextReplacement(int start, int end, String value) {
    }

    private static final class MutableRunText {

        private String text;

        private MutableRunText(String text) {
            this.text = text;
        }

        private String text() {
            return text;
        }

        private void setText(String text) {
            this.text = text;
        }

        private void replace(int start, int end, String value) {
            this.text = text.substring(0, start) + value + text.substring(end);
        }
    }
}
