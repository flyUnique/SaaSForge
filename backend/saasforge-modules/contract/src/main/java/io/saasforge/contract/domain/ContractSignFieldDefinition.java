package io.saasforge.contract.domain;

import io.saasforge.esign.domain.EsignSignAction;
import io.saasforge.esign.domain.EsignSignFieldPositionType;
import io.saasforge.esign.domain.EsignSignerType;

import java.util.Map;
import java.util.Objects;

public record ContractSignFieldDefinition(
        String fieldKey,
        String signerKey,
        Map<EsignSignerType, EsignSignAction> actionsBySignerType,
        EsignSignFieldPositionType positionType,
        Integer pageNo,
        String x,
        String y,
        String width,
        String height,
        String keyword,
        String keywordOffsetX,
        String keywordOffsetY,
        String sealPurpose,
        Integer keywordOccurrence,
        CoordinateOrigin coordinateOrigin
) {
    public ContractSignFieldDefinition {
        fieldKey = ContractSigningDomainSupport.requireText(fieldKey, "fieldKey");
        signerKey = ContractSigningDomainSupport.requireText(signerKey, "signerKey");
        actionsBySignerType = Map.copyOf(Objects.requireNonNull(
                actionsBySignerType,
                "actionsBySignerType must not be null"
        ));
        if (actionsBySignerType.isEmpty()) {
            throw new IllegalArgumentException("actionsBySignerType must not be empty");
        }
        positionType = Objects.requireNonNull(positionType, "positionType must not be null");
        width = ContractSigningDomainSupport.requireText(width, "width");
        height = ContractSigningDomainSupport.requireText(height, "height");
        keywordOffsetX = ContractSigningDomainSupport.optionalText(keywordOffsetX);
        keywordOffsetY = ContractSigningDomainSupport.optionalText(keywordOffsetY);
        sealPurpose = ContractSigningDomainSupport.optionalText(sealPurpose);
        if (positionType == EsignSignFieldPositionType.COORDINATE) {
            if (pageNo == null || pageNo <= 0) {
                throw new IllegalArgumentException("coordinate sign field pageNo must be positive");
            }
            x = ContractSigningDomainSupport.requireText(x, "x");
            y = ContractSigningDomainSupport.requireText(y, "y");
            keyword = ContractSigningDomainSupport.optionalText(keyword);
            if (keywordOccurrence != null) {
                throw new IllegalArgumentException("keywordOccurrence must be null for coordinate position");
            }
            coordinateOrigin = Objects.requireNonNull(coordinateOrigin, "coordinateOrigin must not be null");
        } else {
            keyword = ContractSigningDomainSupport.requireText(keyword, "keyword");
            x = ContractSigningDomainSupport.optionalText(x);
            y = ContractSigningDomainSupport.optionalText(y);
            if (keywordOccurrence == null || keywordOccurrence < 1) {
                throw new IllegalArgumentException("keywordOccurrence must be positive for keyword position");
            }
            if (coordinateOrigin != null) {
                throw new IllegalArgumentException("coordinateOrigin must be null for keyword position");
            }
        }
    }

    public enum CoordinateOrigin {
        PDF_BOTTOM_LEFT
    }
}
