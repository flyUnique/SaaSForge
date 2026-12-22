package io.saasforge.esign.adapter.provider.esignbao;

import tools.jackson.databind.JsonNode;
import io.saasforge.esign.application.EsignException;
import io.saasforge.esign.domain.EsignSignField;
import io.saasforge.esign.domain.EsignSignFieldPositionType;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

public final class EsignbaoSignFieldPositionMapper {

    private static final int MAX_DECIMAL_INPUT_LENGTH = 256;
    private static final int MAX_DECIMAL_PRECISION = 128;
    private static final int MAX_DECIMAL_ABSOLUTE_SCALE = 128;

    public MappedPosition mapCoordinate(EsignSignField field) {
        if (field == null || field.positionType() != EsignSignFieldPositionType.COORDINATE) {
            throw EsignException.providerRejected();
        }
        return new MappedPosition(
                positivePage(field.pageNo()), decimal(field.x()), decimal(field.y()),
                decimal(field.width()), decimal(field.height())
        );
    }

    public MappedPosition mapKeyword(EsignSignField field, JsonNode keywordNode) {
        if (field == null || field.positionType() != EsignSignFieldPositionType.KEYWORD) {
            throw EsignException.providerRejected();
        }
        KeywordPosition selected = selectKeywordPosition(keywordNode, field.keywordOccurrence());
        return new MappedPosition(
                selected.pageNo(),
                add(selected.x(), decimalOrZero(field.keywordOffsetX())),
                add(selected.y(), decimalOrZero(field.keywordOffsetY())),
                decimal(field.width()),
                decimal(field.height())
        );
    }

    public KeywordPosition selectKeywordPosition(JsonNode keywordNode, Integer occurrence) {
        if (keywordNode == null || occurrence == null || occurrence < 1) {
            throw EsignException.providerRejected();
        }
        List<KeywordPosition> positions = enumerateKeywordPositions(keywordNode);
        if (occurrence > positions.size()) {
            throw EsignException.providerRejected();
        }
        return positions.get(occurrence - 1);
    }

    public List<KeywordPosition> enumerateKeywordPositions(JsonNode keywordNode) {
        if (keywordNode == null) {
            throw EsignException.providerRejected();
        }
        List<KeywordPosition> positions = new ArrayList<>();
        JsonNode positionNodes = keywordNode.path("positions");
        if (!positionNodes.isArray()) {
            throw EsignException.providerRejected();
        }
        for (JsonNode positionNode : positionNodes) {
            int pageNo = positivePage(positionNode.path("pageNum"));
            JsonNode coordinates = positionNode.path("coordinates");
            if (!coordinates.isArray()) {
                throw EsignException.providerRejected();
            }
            for (JsonNode coordinate : coordinates) {
                positions.add(new KeywordPosition(
                        pageNo,
                        decimal(coordinate.path("positionX")),
                        decimal(coordinate.path("positionY"))
                ));
            }
        }
        positions.sort(Comparator.comparingInt(KeywordPosition::pageNo)
                .thenComparing(KeywordPosition::y, Comparator.reverseOrder())
                .thenComparing(KeywordPosition::x));
        return List.copyOf(positions);
    }

    private static int positivePage(Integer pageNo) {
        if (pageNo == null || pageNo < 1) {
            throw EsignException.providerRejected();
        }
        return pageNo;
    }

    private static int positivePage(JsonNode pageNo) {
        if (!pageNo.canConvertToInt() || pageNo.intValue() < 1) {
            throw EsignException.providerRejected();
        }
        return pageNo.intValue();
    }

    private static BigDecimal decimal(String value) {
        if (value == null || value.length() > MAX_DECIMAL_INPUT_LENGTH || value.isBlank()) {
            throw EsignException.providerRejected();
        }
        try {
            return bounded(new BigDecimal(value));
        } catch (NumberFormatException exception) {
            throw EsignException.providerRejected();
        }
    }

    private static BigDecimal decimal(JsonNode value) {
        if (!value.isNumber()) {
            throw EsignException.providerRejected();
        }
        try {
            String input = value.asText();
            if (input.length() > MAX_DECIMAL_INPUT_LENGTH) {
                throw EsignException.providerRejected();
            }
            return bounded(value.decimalValue());
        } catch (EsignException exception) {
            throw exception;
        } catch (RuntimeException exception) {
            throw EsignException.providerRejected();
        }
    }

    private static BigDecimal decimalOrZero(String value) {
        if (value == null) {
            return BigDecimal.ZERO;
        }
        if (value.length() > MAX_DECIMAL_INPUT_LENGTH) {
            throw EsignException.providerRejected();
        }
        return value.isBlank() ? BigDecimal.ZERO : decimal(value);
    }

    private static BigDecimal add(BigDecimal left, BigDecimal right) {
        try {
            return bounded(bounded(left).add(bounded(right)));
        } catch (ArithmeticException exception) {
            throw EsignException.providerRejected();
        }
    }

    private static BigDecimal bounded(BigDecimal value) {
        if (value == null) {
            throw EsignException.providerRejected();
        }
        int scale = value.scale();
        int precision = value.precision();
        long exponent = (long) precision - scale - 1L;
        if (scale < -MAX_DECIMAL_ABSOLUTE_SCALE
                || scale > MAX_DECIMAL_ABSOLUTE_SCALE
                || precision > MAX_DECIMAL_PRECISION
                || exponent < -MAX_DECIMAL_ABSOLUTE_SCALE
                || exponent > MAX_DECIMAL_ABSOLUTE_SCALE) {
            throw EsignException.providerRejected();
        }
        return value;
    }

    public record MappedPosition(
            int pageNo,
            BigDecimal x,
            BigDecimal y,
            BigDecimal width,
            BigDecimal height
    ) {

        public MappedPosition {
            pageNo = positivePage(pageNo);
            x = bounded(x);
            y = bounded(y);
            width = bounded(width);
            height = bounded(height);
        }
    }

    public record KeywordPosition(int pageNo, BigDecimal x, BigDecimal y) {

        public KeywordPosition {
            pageNo = positivePage(pageNo);
            x = bounded(x);
            y = bounded(y);
        }
    }
}
