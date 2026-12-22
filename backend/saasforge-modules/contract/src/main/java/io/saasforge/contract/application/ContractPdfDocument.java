package io.saasforge.contract.application;

import io.saasforge.common.crypto.Sha256Digests;
import java.math.BigDecimal;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

public record ContractPdfDocument(
        String filename,
        byte[] content,
        String checksumSha256,
        List<Page> pages,
        List<FieldKeywordMatches> keywordMatches
) {

    private static final int MAX_DECIMAL_INPUT_LENGTH = 256;
    private static final int MAX_DECIMAL_PRECISION = 128;
    private static final int MAX_DECIMAL_ABSOLUTE_SCALE = 128;

    public ContractPdfDocument {
        filename = requireText(filename, "filename");
        content = Objects.requireNonNull(content, "content must not be null").clone();
        if (content.length == 0) {
            throw new IllegalArgumentException("content must not be empty");
        }
        checksumSha256 = requireText(checksumSha256, "checksumSha256");
        if (!checksumSha256.matches("[0-9a-f]{64}") || !checksumSha256.equals(checksum(content))) {
            throw new IllegalArgumentException("checksumSha256 must equal the lowercase SHA-256 of content");
        }
        pages = List.copyOf(Objects.requireNonNull(pages, "pages must not be null"));
        if (pages.isEmpty()) {
            throw new IllegalArgumentException("pages must not be empty");
        }
        for (int index = 0; index < pages.size(); index++) {
            if (pages.get(index).pageNo() != index + 1) {
                throw new IllegalArgumentException("page numbers must be continuous from 1");
            }
        }
        keywordMatches = List.copyOf(Objects.requireNonNull(
                keywordMatches, "keywordMatches must not be null"));
        Set<String> fieldKeys = new HashSet<>();
        for (FieldKeywordMatches group : keywordMatches) {
            if (!fieldKeys.add(group.fieldKey())) {
                throw new IllegalArgumentException("keyword match fieldKey must be unique");
            }
        }
    }

    @Override
    public byte[] content() {
        return content.clone();
    }

    @Override
    public String toString() {
        return "ContractPdfDocument[filename=" + filename + ", content=<redacted>, checksumSha256="
                + checksumSha256 + ", pages=" + pages + ", keywordMatches=<redacted>]";
    }

    public record Page(int pageNo, String width, String height, int rotation) {

        public Page {
            if (pageNo < 1) {
                throw new IllegalArgumentException("pageNo must be positive");
            }
            width = positiveDecimal(width, "width");
            height = positiveDecimal(height, "height");
            if (rotation != 0 && rotation != 90 && rotation != 180 && rotation != 270) {
                throw new IllegalArgumentException("rotation must be 0, 90, 180, or 270");
            }
        }
    }

    public record FieldKeywordMatches(String fieldKey, String keyword, List<KeywordMatch> matches) {

        public FieldKeywordMatches {
            fieldKey = requireText(fieldKey, "fieldKey");
            keyword = requireText(keyword, "keyword");
            matches = List.copyOf(Objects.requireNonNull(matches, "matches must not be null"));
            for (int index = 0; index < matches.size(); index++) {
                if (matches.get(index).occurrence() != index + 1) {
                    throw new IllegalArgumentException("keyword occurrences must be continuous from 1");
                }
            }
        }

        @Override
        public String toString() {
            return "FieldKeywordMatches[fieldKey=" + fieldKey + ", keyword=<redacted>, matches=" + matches + "]";
        }
    }

    public record KeywordMatch(int occurrence, int pageNo, String x, String y) {

        public KeywordMatch {
            if (occurrence < 1) {
                throw new IllegalArgumentException("occurrence must be positive");
            }
            if (pageNo < 1) {
                throw new IllegalArgumentException("pageNo must be positive");
            }
            x = decimal(x, "x");
            y = decimal(y, "y");
        }
    }

    private static String positiveDecimal(String value, String name) {
        BigDecimal decimal = parsedDecimal(value, name);
        if (decimal.signum() <= 0) {
            throw new IllegalArgumentException(name + " must be positive");
        }
        return canonical(decimal);
    }

    private static String decimal(String value, String name) {
        return canonical(parsedDecimal(value, name));
    }

    private static BigDecimal parsedDecimal(String value, String name) {
        if (value != null && value.length() > MAX_DECIMAL_INPUT_LENGTH) {
            throw new IllegalArgumentException(name + " exceeds the decimal input limit");
        }
        String required = requireText(value, name);
        try {
            return bounded(new BigDecimal(required), name);
        } catch (NumberFormatException exception) {
            throw new IllegalArgumentException(name + " must be a decimal", exception);
        }
    }

    private static String canonical(BigDecimal value) {
        BigDecimal checked = bounded(value, "decimal");
        if (checked.signum() == 0) {
            return "0";
        }
        BigDecimal stripped = bounded(checked.stripTrailingZeros(), "decimal");
        return stripped.toPlainString();
    }

    private static BigDecimal bounded(BigDecimal value, String name) {
        int scale = value.scale();
        int precision = value.precision();
        long exponent = (long) precision - scale - 1L;
        if (scale < -MAX_DECIMAL_ABSOLUTE_SCALE
                || scale > MAX_DECIMAL_ABSOLUTE_SCALE
                || precision > MAX_DECIMAL_PRECISION
                || exponent < -MAX_DECIMAL_ABSOLUTE_SCALE
                || exponent > MAX_DECIMAL_ABSOLUTE_SCALE) {
            throw new IllegalArgumentException(name + " exceeds the decimal normalization limit");
        }
        return value;
    }

    private static String requireText(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        return value;
    }

    private static String checksum(byte[] value) {
        return Sha256Digests.bytes(value);
    }
}
