package io.saasforge.esign.adapter.provider.esignbao;

import java.math.BigDecimal;
import java.util.Objects;

public record EsignbaoKeywordPositionResult(String fieldKey, int pageNo, BigDecimal x, BigDecimal y) {

    public EsignbaoKeywordPositionResult {
        if (fieldKey == null || fieldKey.isBlank()) {
            throw new IllegalArgumentException("fieldKey must not be blank");
        }
        if (pageNo < 1) {
            throw new IllegalArgumentException("pageNo must be at least 1");
        }
        Objects.requireNonNull(x, "x must not be null");
        Objects.requireNonNull(y, "y must not be null");
    }
}
