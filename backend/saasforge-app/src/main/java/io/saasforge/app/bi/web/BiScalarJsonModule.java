package io.saasforge.app.bi.web;

import io.saasforge.bi.application.common.BiException;
import io.saasforge.bi.application.port.BiScalar;
import io.saasforge.bi.application.port.BiScalarType;
import io.saasforge.bi.application.port.BiDatasetQueryResult;
import io.saasforge.bi.application.port.BiDatasetRow;
import io.saasforge.common.json.StrictJsonNodeDeserializer;
import tools.jackson.core.JsonGenerator;
import tools.jackson.core.JsonParser;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.SerializationContext;
import tools.jackson.databind.ValueDeserializer;
import tools.jackson.databind.ValueSerializer;
import tools.jackson.databind.module.SimpleModule;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;

/** Web-only typed scalar transport; numeric strings survive browser JSON parsing without rounding. */
public final class BiScalarJsonModule extends SimpleModule {
    public BiScalarJsonModule(DateTimeFormatter dateTimeFormatter) {
        super("bi-web-scalars");
        addSerializer(BiScalar.class, new ValueSerializer<>() {
            @Override
            public void serialize(BiScalar scalar, JsonGenerator generator, SerializationContext context) {
                generator.writeStartObject();
                generator.writeStringProperty("type", scalar.type().name());
                generator.writeName("value");
                switch (scalar.type()) {
                    case NULL -> generator.writeNull();
                    case BOOLEAN -> generator.writeBoolean((Boolean) scalar.value());
                    case DECIMAL -> generator.writeString(((BigDecimal) scalar.value()).toString());
                    case INSTANT -> {
                        Instant instant = (Instant) scalar.value();
                        generator.writeString(instant.getNano() == 0
                                ? dateTimeFormatter.format(instant) : instant.toString());
                    }
                    default -> generator.writeString(scalar.value().toString());
                }
                generator.writeEndObject();
            }
        });
        addDeserializer(BiScalar.class, new ValueDeserializer<>() {
            @Override
            public BiScalar deserialize(JsonParser parser, DeserializationContext context) {
                return scalar(new StrictJsonNodeDeserializer().deserialize(parser, context), dateTimeFormatter);
            }
        });
        addDeserializer(BiDatasetQueryResult.class, new ValueDeserializer<>() {
            @Override
            public BiDatasetQueryResult deserialize(JsonParser parser, DeserializationContext context) {
                JsonNode node = new StrictJsonNodeDeserializer().deserialize(parser, context);
                try {
                    if (!node.isObject() || node.size() != 3 || !node.path("columns").isArray()
                            || !node.path("rows").isArray() || !node.has("refreshedAt")) throw new IllegalArgumentException();
                    List<String> columns = new ArrayList<>();
                    node.path("columns").forEach(column -> columns.add(text(column)));
                    List<BiDatasetRow> rows = new ArrayList<>();
                    for (JsonNode row : node.path("rows")) {
                        if (!row.isObject() || row.size() != 1 || !row.path("values").isObject()) throw new IllegalArgumentException();
                        var values = new LinkedHashMap<String, BiScalar>();
                        row.path("values").properties().forEach(entry -> values.put(entry.getKey(), scalar(entry.getValue(), dateTimeFormatter)));
                        rows.add(new BiDatasetRow(values));
                    }
                    return new BiDatasetQueryResult(columns, rows, instant(text(node.path("refreshedAt")), dateTimeFormatter));
                } catch (RuntimeException invalid) {
                    throw BiException.invalidRequest("Invalid BI dataset result fields or value");
                }
            }
        });
    }

    private static BiScalar scalar(JsonNode node, DateTimeFormatter dateTimeFormatter) {
        try {
            if (!node.isObject() || node.size() != 2 || !node.has("type") || !node.has("value")
                    || !node.path("type").isTextual()) throw new IllegalArgumentException();
            BiScalarType type = BiScalarType.valueOf(node.path("type").textValue());
            JsonNode value = node.path("value");
            Object carrier = switch (type) {
                case NULL -> {
                    if (!value.isNull()) throw new IllegalArgumentException();
                    yield null;
                }
                case STRING -> text(value);
                case BOOLEAN -> {
                    if (!value.isBoolean()) throw new IllegalArgumentException();
                    yield value.booleanValue();
                }
                case INTEGER -> value.isIntegralNumber() ? value.bigIntegerValue().longValueExact()
                        : Long.valueOf(text(value));
                case DECIMAL -> value.isNumber() ? value.decimalValue() : new BigDecimal(text(value));
                case DATE -> LocalDate.parse(text(value));
                case INSTANT -> instant(text(value), dateTimeFormatter);
            };
            return new BiScalar(type, carrier);
        } catch (RuntimeException invalid) {
            throw BiException.invalidRequest("Invalid BI scalar fields or value");
        }
    }

    private static String text(JsonNode node) {
        if (!node.isTextual()) throw new IllegalArgumentException();
        return node.textValue();
    }

    private static Instant instant(String value, DateTimeFormatter formatter) {
        try {
            return Instant.parse(value);
        } catch (DateTimeParseException notIso) {
            Instant parsed = Instant.from(formatter.parse(value));
            if (!formatter.format(parsed).equals(value)) throw new IllegalArgumentException();
            return parsed;
        }
    }
}
