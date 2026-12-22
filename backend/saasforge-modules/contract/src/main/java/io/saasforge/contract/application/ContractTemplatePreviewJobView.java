package io.saasforge.contract.application;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Set;

public record ContractTemplatePreviewJobView(
        Long jobId,
        String previewId,
        Status status,
        String fileCode,
        String pdfChecksum,
        Integer pageCount,
        List<PageView> pages,
        List<KeywordMatchView> keywordMatches,
        List<ResolvedFieldView> resolvedFields,
        String inputHash,
        String errorCode,
        Instant expiresAt
) {

    private static final int MAX_DECIMAL_INPUT_LENGTH = 256;
    private static final int MAX_DECIMAL_PRECISION = 128;
    private static final int MAX_DECIMAL_ABSOLUTE_SCALE = 128;
    private static final Set<String> SAFE_ERROR_CODES = Set.of(
            "CONTRACT_PDF_CONVERSION_UNAVAILABLE",
            "CONTRACT_PDF_CONVERSION_FAILED",
            "CONTRACT_PDF_CONVERSION_TIMEOUT",
            ContractException.PDF_CONVERSION_RESULT_UNKNOWN,
            "CONTRACT_TEMPLATE_PREVIEW_EXPIRED",
            "CONTRACT_TEMPLATE_PREVIEW_STALE",
            "CONTRACT_SIGN_KEYWORD_NOT_FOUND",
            "CONTRACT_SIGN_KEYWORD_AMBIGUOUS",
            "CONTRACT_SIGN_KEYWORD_OCCURRENCE_INVALID",
            "CONTRACT_SIGN_FIELD_OUT_OF_BOUNDS",
            "CONTRACT_PREVIEW_PDF_INVALID"
    );

    public ContractTemplatePreviewJobView {
        jobId = positiveId(jobId, "jobId");
        previewId = previewId(previewId);
        status = Objects.requireNonNull(status, "status must not be null");
        inputHash = checksum(inputHash, "inputHash");
        pages = immutable(pages, "pages");
        keywordMatches = immutable(keywordMatches, "keywordMatches");
        resolvedFields = immutable(resolvedFields, "resolvedFields");
        if (status == Status.SUCCEEDED) {
            fileCode = requireText(fileCode, "fileCode");
            pdfChecksum = checksum(pdfChecksum, "pdfChecksum");
            if (pageCount == null || pageCount < 1 || pageCount != pages.size()) {
                throw new IllegalArgumentException("pageCount must match non-empty pages");
            }
            for (int index = 0; index < pages.size(); index++) {
                if (pages.get(index).pageNo() != index + 1) {
                    throw new IllegalArgumentException("page numbers must be continuous from 1");
                }
            }
            if (errorCode != null) {
                throw new IllegalArgumentException("successful preview must not have errorCode");
            }
            expiresAt = Objects.requireNonNull(expiresAt, "successful preview expiresAt must not be null");
        } else {
            if (fileCode != null || pdfChecksum != null || pageCount != null
                    || !pages.isEmpty() || !keywordMatches.isEmpty() || !resolvedFields.isEmpty()) {
                throw new IllegalArgumentException("non-successful preview must not expose PDF data");
            }
            if (status == Status.PENDING || status == Status.RUNNING) {
                if (errorCode != null || expiresAt != null) {
                    throw new IllegalArgumentException("active preview must not have terminal metadata");
                }
            } else {
                errorCode = safeErrorCode(errorCode);
                if (status == Status.FAILED && expiresAt != null) {
                    throw new IllegalArgumentException("failed preview must not have expiresAt");
                }
            }
        }
    }

    public enum Status {
        PENDING,
        RUNNING,
        SUCCEEDED,
        FAILED,
        EXPIRED
    }

    public record PageView(int pageNo, String width, String height, int rotation) {
        public PageView {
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

    public record KeywordMatchView(
            String fieldKey,
            int occurrence,
            int pageNo,
            String x,
            String y
    ) {
        public KeywordMatchView {
            fieldKey = requireText(fieldKey, "fieldKey");
            if (occurrence < 1 || pageNo < 1) {
                throw new IllegalArgumentException("keyword occurrence and pageNo must be positive");
            }
            x = decimal(x, "x");
            y = decimal(y, "y");
        }
    }

    public record ResolvedFieldView(
            String fieldKey,
            String positionType,
            int pageNo,
            String x,
            String y,
            String width,
            String height
    ) {
        public ResolvedFieldView {
            fieldKey = requireText(fieldKey, "fieldKey");
            if (!"COORDINATE".equals(positionType) && !"KEYWORD".equals(positionType)) {
                throw new IllegalArgumentException("positionType must be COORDINATE or KEYWORD");
            }
            if (pageNo < 1) {
                throw new IllegalArgumentException("pageNo must be positive");
            }
            x = decimal(x, "x");
            y = decimal(y, "y");
            width = positiveDecimal(width, "width");
            height = positiveDecimal(height, "height");
        }
    }

    public static boolean isSafeErrorCode(String errorCode) {
        return SAFE_ERROR_CODES.contains(errorCode);
    }

    private static String safeErrorCode(String value) {
        if (!isSafeErrorCode(value)) {
            throw new IllegalArgumentException("errorCode is not allowlisted");
        }
        return value;
    }

    private static String previewId(String value) {
        if (value == null || !value.matches("ctpa-[0-9a-f]{64}")) {
            throw new IllegalArgumentException("previewId must be a contract preview attempt key");
        }
        return value;
    }

    private static String checksum(String value, String name) {
        if (value == null || !value.matches("[0-9a-f]{64}")) {
            throw new IllegalArgumentException(name + " must be a lowercase SHA-256");
        }
        return value;
    }

    private static Long positiveId(Long value, String name) {
        if (value == null || value < 1) {
            throw new IllegalArgumentException(name + " must be positive");
        }
        return value;
    }

    private static <T> List<T> immutable(List<T> values, String name) {
        List<T> copied = List.copyOf(Objects.requireNonNull(values, name + " must not be null"));
        copied.forEach(value -> Objects.requireNonNull(value, name + " must not contain null"));
        return copied;
    }

    private static String positiveDecimal(String value, String name) {
        BigDecimal decimal = parseDecimal(value, name);
        if (decimal.signum() <= 0) {
            throw new IllegalArgumentException(name + " must be positive");
        }
        return canonical(decimal);
    }

    private static String decimal(String value, String name) {
        return canonical(parseDecimal(value, name));
    }

    private static BigDecimal parseDecimal(String value, String name) {
        String required = requireText(value, name);
        if (required.length() > MAX_DECIMAL_INPUT_LENGTH) {
            throw new IllegalArgumentException(name + " exceeds the decimal input limit");
        }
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
        return bounded(checked.stripTrailingZeros(), "decimal").toPlainString();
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
}
