package io.saasforge.dataexchange.application.template;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.dataexchange.application.common.ExchangeConfigurationException;

import tools.jackson.core.JacksonException;
import java.util.ArrayList;
import java.util.List;

/** The workbook layout shared by sealing, validation and runtime import. */
public record TemplateWorkbookDefinition(String sheetName, List<String> headers, int headerRowNumber, int maxColumns) {
    private static final int DEFAULT_MAX_COLUMNS = 256;

    public TemplateWorkbookDefinition {
        headers = List.copyOf(headers);
    }

    public static TemplateWorkbookDefinition parse(ObjectMapper objectMapper, String definitionJson) {
        try {
            JsonNode root = objectMapper.readTree(definitionJson);
            String sheetName = text(root, "sheetName");
            if (sheetName == null && root.path("sheet").isTextual()) {
                sheetName = root.path("sheet").asText();
            }
            if (sheetName == null && root.path("sheet").isObject()) {
                sheetName = text(root.path("sheet"), "name");
            }
            if (sheetName == null || sheetName.isBlank()) {
                throw ExchangeConfigurationException.invalidDefinition("template definition requires sheetName");
            }
            List<String> headers = headers(root);
            if (headers.isEmpty()) {
                throw ExchangeConfigurationException.invalidDefinition("template definition requires headers");
            }
            int headerRowNumber = positiveInt(root, "headerRowNumber", 1);
            int maxColumns = positiveInt(root, "maxColumns", Math.max(headers.size(), DEFAULT_MAX_COLUMNS));
            return new TemplateWorkbookDefinition(sheetName, headers, headerRowNumber, maxColumns);
        } catch (JacksonException exception) {
            throw ExchangeConfigurationException.invalidDefinition("template definition JSON is invalid");
        }
    }

    private static List<String> headers(JsonNode root) {
        JsonNode node = root.has("headers") ? root.path("headers") : root.path("columns");
        List<String> headers = new ArrayList<>();
        if (!node.isArray()) {
            return headers;
        }
        for (JsonNode value : node) {
            String header = null;
            if (value.isTextual()) {
                header = value.asText();
            } else if (value.isObject()) {
                header = text(value, "header");
                if (header == null) {
                    header = text(value, "label");
                }
                if (header == null) {
                    header = text(value, "name");
                }
            }
            if (header != null && !header.isBlank()) {
                headers.add(header);
            }
        }
        return headers;
    }

    private static String text(JsonNode node, String fieldName) {
        JsonNode value = node.path(fieldName);
        if (value.isTextual() && !value.asText().isBlank()) {
            return value.asText();
        }
        return null;
    }

    private static int positiveInt(JsonNode node, String fieldName, int defaultValue) {
        JsonNode value = node.path(fieldName);
        if (value.isMissingNode() || value.isNull()) {
            return defaultValue;
        }
        if (!value.canConvertToInt() || value.asInt() < 1) {
            throw ExchangeConfigurationException.invalidDefinition(fieldName + " must be positive");
        }
        return value.asInt();
    }

}
