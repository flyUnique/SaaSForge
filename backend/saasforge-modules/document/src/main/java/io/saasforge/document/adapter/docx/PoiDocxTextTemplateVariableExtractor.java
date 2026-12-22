package io.saasforge.document.adapter.docx;

import io.saasforge.document.domain.DocumentTemplateType;
import io.saasforge.document.port.DocumentTemplateVariableExtractor;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFFooter;
import org.apache.poi.xwpf.usermodel.XWPFHeader;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFRun;
import org.apache.poi.xwpf.usermodel.XWPFTable;
import org.apache.poi.xwpf.usermodel.XWPFTableCell;
import org.apache.poi.xwpf.usermodel.XWPFTableRow;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

public class PoiDocxTextTemplateVariableExtractor implements DocumentTemplateVariableExtractor {

    private static final Pattern VARIABLE_KEY = Pattern.compile("[A-Za-z_][A-Za-z0-9_]{0,127}");
    private static final int MAX_VARIABLES = 200;

    @Override
    public boolean supports(DocumentTemplateType templateType) {
        return templateType == DocumentTemplateType.DOCX_TEXT;
    }

    @Override
    public List<String> extract(byte[] templateBytes) {
        Objects.requireNonNull(templateBytes, "templateBytes must not be null");
        try (XWPFDocument document = new XWPFDocument(new ByteArrayInputStream(templateBytes))) {
            Set<String> variables = new LinkedHashSet<>();
            collectParagraphs(document.getParagraphs(), variables);
            collectTables(document.getTables(), variables);
            collectHeaders(document, variables);
            collectFooters(document, variables);
            return List.copyOf(variables);
        } catch (IOException | RuntimeException ex) {
            throw new IllegalArgumentException("failed to extract DOCX template variables", ex);
        }
    }

    private void collectHeaders(XWPFDocument document, Set<String> variables) {
        for (XWPFHeader header : document.getHeaderList()) {
            collectParagraphs(header.getParagraphs(), variables);
            collectTables(header.getTables(), variables);
        }
    }

    private void collectFooters(XWPFDocument document, Set<String> variables) {
        for (XWPFFooter footer : document.getFooterList()) {
            collectParagraphs(footer.getParagraphs(), variables);
            collectTables(footer.getTables(), variables);
        }
    }

    private void collectTables(List<XWPFTable> tables, Set<String> variables) {
        for (XWPFTable table : tables) {
            for (XWPFTableRow row : table.getRows()) {
                for (XWPFTableCell cell : row.getTableCells()) {
                    collectParagraphs(cell.getParagraphs(), variables);
                    collectTables(cell.getTables(), variables);
                }
            }
        }
    }

    private void collectParagraphs(List<XWPFParagraph> paragraphs, Set<String> variables) {
        for (XWPFParagraph paragraph : paragraphs) {
            collectTextVariables(paragraphText(paragraph), variables);
        }
    }

    private String paragraphText(XWPFParagraph paragraph) {
        StringBuilder text = new StringBuilder();
        for (XWPFRun run : paragraph.getRuns()) {
            String value = run.text();
            if (value != null && !value.isEmpty()) {
                text.append(value);
            }
        }
        return text.toString();
    }

    private void collectTextVariables(String text, Set<String> variables) {
        int cursor = 0;
        while (cursor < text.length() && variables.size() < MAX_VARIABLES) {
            int start = text.indexOf("${", cursor);
            if (start < 0) {
                break;
            }
            int end = text.indexOf('}', start + 2);
            if (end < 0) {
                break;
            }
            String key = text.substring(start + 2, end).trim();
            if (VARIABLE_KEY.matcher(key).matches()) {
                variables.add(key);
            }
            cursor = end + 1;
        }
    }
}
