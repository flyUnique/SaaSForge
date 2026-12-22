package io.saasforge.fileparsing.core.business;

/** A business-declared request-list column reading the existing safe summary. */
public record FileParseSummaryColumn(String key, String title, int width) {
    public FileParseSummaryColumn {
        if (key == null || key.isBlank() || !key.equals(key.trim())) {
            throw new IllegalArgumentException("summary column key must be non-blank and trimmed");
        }
        if (title == null || title.isBlank() || !title.equals(title.trim())) {
            throw new IllegalArgumentException("summary column title must be non-blank and trimmed");
        }
        if (width < 60 || width > 600) {
            throw new IllegalArgumentException("summary column width must be between 60 and 600");
        }
    }
}
