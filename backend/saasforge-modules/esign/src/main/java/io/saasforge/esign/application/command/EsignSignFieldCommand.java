package io.saasforge.esign.application.command;

import io.saasforge.esign.domain.EsignSignAction;
import io.saasforge.esign.domain.EsignSignFieldPositionType;

import java.util.Objects;

public record EsignSignFieldCommand(
        String fieldKey,
        String signerKey,
        EsignSignAction action,
        EsignSignFieldPositionType positionType,
        Integer pageNo,
        String x,
        String y,
        String width,
        String height,
        String keyword,
        String keywordOffsetX,
        String keywordOffsetY,
        Integer keywordOccurrence
) {
    public EsignSignFieldCommand {
        Objects.requireNonNull(action, "action must not be null");
        Objects.requireNonNull(positionType, "positionType must not be null");
        requireText(fieldKey, "fieldKey must not be blank");
        requireText(signerKey, "signerKey must not be blank");
        requireText(width, "width must not be blank");
        requireText(height, "height must not be blank");
        if (positionType == EsignSignFieldPositionType.COORDINATE) {
            Objects.requireNonNull(pageNo, "pageNo must not be null");
            if (pageNo < 1) throw new IllegalArgumentException("pageNo must be positive");
            requireText(x, "x must not be blank");
            requireText(y, "y must not be blank");
            if (keywordOccurrence != null) {
                throw new IllegalArgumentException("keywordOccurrence must be null for coordinate position");
            }
        } else {
            requireText(keyword, "keyword must not be blank");
            if (keywordOccurrence == null || keywordOccurrence < 1) {
                throw new IllegalArgumentException("keywordOccurrence must be positive for keyword position");
            }
        }
    }
    private static void requireText(String value, String message) { if (value == null || value.isBlank()) throw new IllegalArgumentException(message); }
}
