package io.saasforge.metadata.json;

import tools.jackson.core.JsonGenerator;
import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.ValueDeserializer;
import tools.jackson.databind.ValueSerializer;
import tools.jackson.databind.SerializationContext;
import tools.jackson.databind.module.SimpleModule;
import io.saasforge.metadata.installation.NativeMetadataRevision;

/** Closed wire shape. Native counters remain canonical strings beyond JavaScript's integer range. */
public final class NativeMetadataRevisionJsonModule extends SimpleModule {
    public NativeMetadataRevisionJsonModule() {
        super("native-metadata-revision");
        addSerializer(NativeMetadataRevision.class, serializer());
        addSerializer(NativeMetadataRevision.Counter.class, serializer());
        addSerializer(NativeMetadataRevision.StateDigest.class, serializer());
        addDeserializer(NativeMetadataRevision.class, new ValueDeserializer<>() {
            @Override public NativeMetadataRevision deserialize(JsonParser parser, DeserializationContext context) {
                return read(parser, context);
            }
        });
        addDeserializer(NativeMetadataRevision.StateDigest.class, new ValueDeserializer<>() {
            @Override public NativeMetadataRevision.StateDigest deserialize(JsonParser parser, DeserializationContext context) {
                var value = read(parser, context);
                if (value instanceof NativeMetadataRevision.StateDigest digest) return digest;
                throw context.weirdStringException("invalid", NativeMetadataRevision.StateDigest.class, "Expected native state digest");
            }
        });
        addDeserializer(NativeMetadataRevision.Counter.class, new ValueDeserializer<>() {
            @Override public NativeMetadataRevision.Counter deserialize(JsonParser parser, DeserializationContext context) {
                var value = read(parser, context);
                if (value instanceof NativeMetadataRevision.Counter counter) return counter;
                throw context.weirdStringException("invalid", NativeMetadataRevision.Counter.class, "Expected native counter");
            }
        });
    }

    private static <T extends NativeMetadataRevision> ValueSerializer<T> serializer() {
        return new ValueSerializer<>() {
            @Override public void serialize(T value, JsonGenerator generator, SerializationContext provider) {
                generator.writeStartObject();
                if (value instanceof NativeMetadataRevision.Counter counter) {
                    generator.writeStringProperty("kind","COUNTER");
                    generator.writeStringProperty("value",Long.toString(counter.value()));
                } else if (value instanceof NativeMetadataRevision.StateDigest digest) {
                    generator.writeStringProperty("kind","STATE_DIGEST");
                    generator.writeStringProperty("value",digest.value());
                } else throw new IllegalArgumentException("NATIVE_METADATA_REVISION_UNSUPPORTED");
                generator.writeEndObject();
            }
        };
    }

    private static NativeMetadataRevision read(JsonParser parser, DeserializationContext context) {
        if (parser.currentToken() != JsonToken.START_OBJECT)
            throw context.weirdStringException("invalid", NativeMetadataRevision.class, "Invalid native revision shape");
        String kind = null;
        String value = null;
        JsonToken token;
        while ((token = parser.nextToken()) == JsonToken.PROPERTY_NAME) {
            String name = parser.currentName();
            if (parser.nextToken() != JsonToken.VALUE_STRING)
                throw context.weirdStringException("invalid", NativeMetadataRevision.class, "Invalid native revision shape");
            if ("kind".equals(name) && kind == null) kind = parser.getText();
            else if ("value".equals(name) && value == null) value = parser.getText();
            else throw context.weirdStringException("invalid", NativeMetadataRevision.class, "Invalid native revision shape");
        }
        if (token != JsonToken.END_OBJECT || kind == null || value == null)
            throw context.weirdStringException("invalid", NativeMetadataRevision.class, "Invalid native revision shape");
        try {
            return switch (kind) {
                case "COUNTER" -> {
                    if (!value.matches("0|[1-9][0-9]{0,18}")) throw new IllegalArgumentException();
                    yield new NativeMetadataRevision.Counter(Long.parseLong(value));
                }
                case "STATE_DIGEST" -> new NativeMetadataRevision.StateDigest(value);
                default -> throw new IllegalArgumentException();
            };
        } catch (IllegalArgumentException invalid) {
            throw context.weirdStringException("invalid", NativeMetadataRevision.class, "Invalid native revision value");
        }
    }
}
