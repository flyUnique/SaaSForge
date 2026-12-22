package io.saasforge.contract.application;

import io.saasforge.contract.domain.ContractSignFieldDefinition;
import io.saasforge.contract.domain.ContractSignFieldDefinition.CoordinateOrigin;
import io.saasforge.esign.domain.EsignSignFieldPositionType;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public final class ContractPdfLayoutValidator {

    private static final int MAX_DECIMAL_INPUT_LENGTH = 256;
    private static final int MAX_DECIMAL_PRECISION = 128;
    private static final int MAX_DECIMAL_ABSOLUTE_SCALE = 128;

    public ValidationResult validate(
            ContractPdfDocument document,
            List<ContractSignFieldDefinition> fields
    ) {
        Objects.requireNonNull(document, "document must not be null");
        return validate(document.pages(), document.keywordMatches(), fields);
    }

    public ValidationResult validate(
            List<ContractPdfDocument.Page> documentPages,
            List<ContractPdfDocument.FieldKeywordMatches> documentKeywordMatches,
            List<ContractSignFieldDefinition> fields
    ) {
        List<ContractSignFieldDefinition> input = List.copyOf(Objects.requireNonNull(
                fields, "fields must not be null"));
        List<ContractPdfDocument.Page> pageList = List.copyOf(Objects.requireNonNull(
                documentPages, "documentPages must not be null"));
        if (pageList.isEmpty()) {
            throw ContractException.previewPdfInvalid();
        }
        Map<Integer, ContractPdfDocument.Page> pages = new LinkedHashMap<>();
        for (int index = 0; index < pageList.size(); index++) {
            ContractPdfDocument.Page page = pageList.get(index);
            if (page.pageNo() != index + 1) {
                throw ContractException.previewPdfInvalid();
            }
            ContractPdfDocument.Page previous = pages.put(page.pageNo(), page);
            if (previous != null) {
                throw ContractException.previewPdfInvalid();
            }
        }
        Map<String, ContractPdfDocument.FieldKeywordMatches> keywordGroups = new LinkedHashMap<>();
        for (ContractPdfDocument.FieldKeywordMatches group : List.copyOf(Objects.requireNonNull(
                documentKeywordMatches, "documentKeywordMatches must not be null"))) {
            ContractPdfDocument.FieldKeywordMatches previous = keywordGroups.put(group.fieldKey(), group);
            if (previous != null) {
                throw ContractException.previewPdfInvalid();
            }
        }

        List<ContractSignFieldDefinition> normalized = new ArrayList<>(input.size());
        List<ResolvedSignField> resolved = new ArrayList<>(input.size());
        for (ContractSignFieldDefinition field : input) {
            Objects.requireNonNull(field, "sign field must not be null");
            if (field.positionType() == EsignSignFieldPositionType.COORDINATE) {
                normalizeCoordinate(field, pages, normalized, resolved);
            } else if (field.positionType() == EsignSignFieldPositionType.KEYWORD) {
                normalizeKeyword(field, pages, keywordGroups, normalized, resolved);
            } else {
                throw ContractException.signFieldOutOfBounds();
            }
        }
        return new ValidationResult(normalized, resolved);
    }

    private static void normalizeCoordinate(
            ContractSignFieldDefinition field,
            Map<Integer, ContractPdfDocument.Page> pages,
            List<ContractSignFieldDefinition> normalized,
            List<ResolvedSignField> resolved
    ) {
        BigDecimal x = decimal(field.x());
        BigDecimal y = decimal(field.y());
        BigDecimal width = decimal(field.width());
        BigDecimal height = decimal(field.height());
        if (field.coordinateOrigin() != CoordinateOrigin.PDF_BOTTOM_LEFT) {
            throw ContractException.templateSchemaInvalid("coordinateOrigin must be PDF_BOTTOM_LEFT");
        }
        ContractPdfDocument.Page page = page(pages, field.pageNo());
        validateRectangle(
                x, y, width, height,
                decimal(page.width()), decimal(page.height())
        );
        String canonicalX = canonical(x);
        String canonicalY = canonical(y);
        String canonicalWidth = canonical(width);
        String canonicalHeight = canonical(height);
        normalized.add(new ContractSignFieldDefinition(
                field.fieldKey(),
                field.signerKey(),
                field.actionsBySignerType(),
                EsignSignFieldPositionType.COORDINATE,
                field.pageNo(),
                canonicalX,
                canonicalY,
                canonicalWidth,
                canonicalHeight,
                null,
                null,
                null,
                field.sealPurpose(),
                null,
                CoordinateOrigin.PDF_BOTTOM_LEFT
        ));
        resolved.add(new ResolvedSignField(
                field.fieldKey(), field.pageNo(), canonicalX, canonicalY,
                canonicalWidth, canonicalHeight, EsignSignFieldPositionType.COORDINATE
        ));
    }

    private static void normalizeKeyword(
            ContractSignFieldDefinition field,
            Map<Integer, ContractPdfDocument.Page> pages,
            Map<String, ContractPdfDocument.FieldKeywordMatches> keywordGroups,
            List<ContractSignFieldDefinition> normalized,
            List<ResolvedSignField> resolved
    ) {
        ContractPdfDocument.FieldKeywordMatches group = keywordGroups.get(field.fieldKey());
        if (group == null || group.matches().isEmpty()) {
            throw ContractException.signKeywordNotFound();
        }
        if (!Objects.equals(group.keyword(), field.keyword())) {
            throw ContractException.previewPdfInvalid();
        }
        Integer occurrence = field.keywordOccurrence();
        if (occurrence == null || occurrence < 1) {
            throw ContractException.signKeywordOccurrenceInvalid();
        }
        int selectedOccurrence = occurrence;
        ContractPdfDocument.KeywordMatch match = group.matches().stream()
                .filter(candidate -> candidate.occurrence() == selectedOccurrence)
                .findFirst()
                .orElseThrow(ContractException::signKeywordOccurrenceInvalid);

        ContractPdfDocument.Page page = page(pages, match.pageNo());
        BigDecimal offsetX = optionalDecimal(field.keywordOffsetX());
        BigDecimal offsetY = optionalDecimal(field.keywordOffsetY());
        BigDecimal x = add(decimal(match.x()), offsetX);
        BigDecimal y = add(decimal(match.y()), offsetY);
        BigDecimal width = decimal(field.width());
        BigDecimal height = decimal(field.height());
        validateRectangle(
                x, y, width, height,
                decimal(page.width()), decimal(page.height())
        );
        String canonicalX = canonical(x);
        String canonicalY = canonical(y);
        String canonicalWidth = canonical(width);
        String canonicalHeight = canonical(height);
        normalized.add(new ContractSignFieldDefinition(
                field.fieldKey(),
                field.signerKey(),
                field.actionsBySignerType(),
                EsignSignFieldPositionType.KEYWORD,
                null,
                null,
                null,
                canonicalWidth,
                canonicalHeight,
                field.keyword(),
                canonicalOptional(field.keywordOffsetX(), offsetX),
                canonicalOptional(field.keywordOffsetY(), offsetY),
                field.sealPurpose(),
                occurrence,
                null
        ));
        resolved.add(new ResolvedSignField(
                field.fieldKey(), match.pageNo(), canonicalX, canonicalY,
                canonicalWidth, canonicalHeight, EsignSignFieldPositionType.KEYWORD
        ));
    }

    private static ContractPdfDocument.Page page(
            Map<Integer, ContractPdfDocument.Page> pages,
            Integer pageNo
    ) {
        if (pageNo == null) {
            throw ContractException.signFieldOutOfBounds();
        }
        ContractPdfDocument.Page page = pages.get(pageNo);
        if (page == null) {
            throw ContractException.signFieldOutOfBounds();
        }
        return page;
    }

    private static void validateRectangle(
            BigDecimal x,
            BigDecimal y,
            BigDecimal width,
            BigDecimal height,
            BigDecimal pageWidth,
            BigDecimal pageHeight
    ) {
        BigDecimal checkedX = bounded(x);
        BigDecimal checkedY = bounded(y);
        BigDecimal checkedWidth = bounded(width);
        BigDecimal checkedHeight = bounded(height);
        BigDecimal checkedPageWidth = bounded(pageWidth);
        BigDecimal checkedPageHeight = bounded(pageHeight);
        if (x.signum() < 0
                || y.signum() < 0
                || width.signum() <= 0
                || height.signum() <= 0
                || add(checkedX, checkedWidth).compareTo(checkedPageWidth) > 0
                || add(checkedY, checkedHeight).compareTo(checkedPageHeight) > 0) {
            throw ContractException.signFieldOutOfBounds();
        }
    }

    private static BigDecimal decimal(String value) {
        if (value == null || value.length() > MAX_DECIMAL_INPUT_LENGTH || value.isBlank()) {
            throw ContractException.signFieldOutOfBounds();
        }
        try {
            return bounded(new BigDecimal(value));
        } catch (NumberFormatException exception) {
            throw ContractException.signFieldOutOfBounds();
        }
    }

    private static BigDecimal optionalDecimal(String value) {
        if (value == null) {
            return BigDecimal.ZERO;
        }
        if (value.length() > MAX_DECIMAL_INPUT_LENGTH) {
            throw ContractException.signFieldOutOfBounds();
        }
        return value.isBlank() ? BigDecimal.ZERO : decimal(value);
    }

    private static String canonicalOptional(String original, BigDecimal value) {
        return original == null || original.isBlank() ? null : canonical(value);
    }

    private static String canonical(BigDecimal value) {
        BigDecimal checked = bounded(value);
        if (checked.signum() == 0) {
            return "0";
        }
        BigDecimal stripped = bounded(checked.stripTrailingZeros());
        return stripped.toPlainString();
    }

    private static BigDecimal add(BigDecimal left, BigDecimal right) {
        return bounded(bounded(left).add(bounded(right)));
    }

    private static BigDecimal subtract(BigDecimal left, BigDecimal right) {
        return bounded(bounded(left).subtract(bounded(right)));
    }

    private static BigDecimal bounded(BigDecimal value) {
        int scale = value.scale();
        int precision = value.precision();
        long exponent = (long) precision - scale - 1L;
        if (scale < -MAX_DECIMAL_ABSOLUTE_SCALE
                || scale > MAX_DECIMAL_ABSOLUTE_SCALE
                || precision > MAX_DECIMAL_PRECISION
                || exponent < -MAX_DECIMAL_ABSOLUTE_SCALE
                || exponent > MAX_DECIMAL_ABSOLUTE_SCALE) {
            throw ContractException.signFieldOutOfBounds();
        }
        return value;
    }

    public record ValidationResult(
            List<ContractSignFieldDefinition> normalizedFields,
            List<ResolvedSignField> resolvedFields
    ) {

        public ValidationResult {
            normalizedFields = List.copyOf(Objects.requireNonNull(
                    normalizedFields, "normalizedFields must not be null"));
            resolvedFields = List.copyOf(Objects.requireNonNull(
                    resolvedFields, "resolvedFields must not be null"));
        }
    }

    public record ResolvedSignField(
            String fieldKey,
            int pageNo,
            String x,
            String y,
            String width,
            String height,
            EsignSignFieldPositionType positionType
    ) {

        public ResolvedSignField {
            if (fieldKey == null || fieldKey.isBlank()) {
                throw new IllegalArgumentException("fieldKey must not be blank");
            }
            if (pageNo < 1) {
                throw new IllegalArgumentException("pageNo must be positive");
            }
            x = canonicalResolved(decimalValue(x, "x"));
            y = canonicalResolved(decimalValue(y, "y"));
            width = canonicalResolved(decimalValue(width, "width"));
            height = canonicalResolved(decimalValue(height, "height"));
            if (new BigDecimal(width).signum() <= 0 || new BigDecimal(height).signum() <= 0) {
                throw new IllegalArgumentException("resolved width and height must be positive");
            }
            positionType = Objects.requireNonNull(positionType, "positionType must not be null");
        }

        private static BigDecimal decimalValue(String value, String name) {
            if (value == null || value.length() > MAX_DECIMAL_INPUT_LENGTH || value.isBlank()) {
                throw new IllegalArgumentException(name + " must not be blank");
            }
            try {
                return boundedResolved(new BigDecimal(value), name);
            } catch (NumberFormatException exception) {
                throw new IllegalArgumentException(name + " must be a decimal", exception);
            }
        }

        private static String canonicalResolved(BigDecimal value) {
            BigDecimal checked = boundedResolved(value, "resolved decimal");
            if (checked.signum() == 0) {
                return "0";
            }
            BigDecimal stripped = boundedResolved(checked.stripTrailingZeros(), "resolved decimal");
            return stripped.toPlainString();
        }

        private static BigDecimal boundedResolved(BigDecimal value, String name) {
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
    }
}
