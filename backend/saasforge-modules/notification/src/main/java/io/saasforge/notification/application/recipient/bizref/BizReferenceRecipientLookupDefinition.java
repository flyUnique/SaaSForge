package io.saasforge.notification.application.recipient.bizref;

import java.util.List;

public record BizReferenceRecipientLookupDefinition(
        String lookupKey,
        String displayName,
        String description,
        String sourceModule,
        List<String> supportedBizTypes,
        List<BizReferenceRecipientFieldDefinition> fields
) {

    public BizReferenceRecipientLookupDefinition {
        if (lookupKey == null || lookupKey.isBlank()) {
            throw new IllegalArgumentException("lookupKey must not be blank");
        }
        if (displayName == null || displayName.isBlank()) {
            throw new IllegalArgumentException("displayName must not be blank");
        }
        if (sourceModule == null || sourceModule.isBlank()) {
            throw new IllegalArgumentException("sourceModule must not be blank");
        }
        supportedBizTypes = supportedBizTypes == null ? List.of() : List.copyOf(supportedBizTypes);
        fields = fields == null ? List.of() : List.copyOf(fields);
        if (fields.isEmpty()) {
            throw new IllegalArgumentException("fields must not be empty");
        }
    }

    public boolean supportsBizType(String bizType) {
        return supportedBizTypes.isEmpty() || supportedBizTypes.contains(bizType);
    }
}
