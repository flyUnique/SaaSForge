package io.saasforge.dataexchange.application.common;

import io.saasforge.dataexchange.domain.template.ExchangeDirection;
import io.saasforge.dataexchange.domain.template.ExchangeProcessingMode;
import io.saasforge.dataexchange.domain.template.ImportCommitMode;
import io.saasforge.dataexchange.domain.template.ImportExecutionMode;

import java.util.Objects;

public record CodeTemplateDefinition(
        String templateCode,
        ExchangeDirection direction,
        ExchangeProcessingMode processingMode,
        String templateFileCode,
        String queryCode,
        String importHandlerCode,
        ImportCommitMode importCommitMode,
        ImportExecutionMode importExecutionMode,
        String definitionJson,
        int maxRows,
        int timeoutSeconds
) {

    public CodeTemplateDefinition {
        requireText(templateCode, "templateCode");
        Objects.requireNonNull(direction, "direction");
        Objects.requireNonNull(processingMode, "processingMode");
        requireText(definitionJson, "definitionJson");
        if (maxRows <= 0 || timeoutSeconds <= 0) {
            throw new IllegalArgumentException("template limits must be positive");
        }
        if (direction == ExchangeDirection.EXPORT) {
            requireText(queryCode, "queryCode");
            if (processingMode == ExchangeProcessingMode.STRICT_TEMPLATE
                    || importHandlerCode != null
                    || importCommitMode != null
                    || importExecutionMode != null) {
                throw new IllegalArgumentException("export template has invalid import configuration");
            }
            if (processingMode == ExchangeProcessingMode.DIRECT_WRITE && templateFileCode != null) {
                throw new IllegalArgumentException("DIRECT_WRITE cannot have templateFileCode");
            }
            if (processingMode == ExchangeProcessingMode.TEMPLATE_FILL) {
                requireText(templateFileCode, "templateFileCode");
            }
        } else {
            if (processingMode != ExchangeProcessingMode.STRICT_TEMPLATE || queryCode != null) {
                throw new IllegalArgumentException("import template must use STRICT_TEMPLATE");
            }
            requireText(templateFileCode, "templateFileCode");
            requireText(importHandlerCode, "importHandlerCode");
            Objects.requireNonNull(importCommitMode, "importCommitMode");
            Objects.requireNonNull(importExecutionMode, "importExecutionMode");
        }
    }

    private static void requireText(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
    }
}
