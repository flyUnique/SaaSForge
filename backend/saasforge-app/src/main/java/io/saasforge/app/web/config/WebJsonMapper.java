package io.saasforge.app.web.config;

import io.saasforge.app.bi.web.BiScalarJsonModule;
import tools.jackson.core.JsonGenerator;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ValueSerializer;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.SerializationContext;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.module.SimpleModule;
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;

/** Copies the general mapper for web output without changing persistence or provider contracts. */
public final class WebJsonMapper {
    private WebJsonMapper() { }

    public static JsonMapper copyOf(ObjectMapper objectMapper, WebDateTimeProperties properties) {
        if (!(objectMapper instanceof JsonMapper jsonMapper)) {
            throw new IllegalArgumentException("Web JSON requires a native JsonMapper");
        }
        SimpleModule module = new SimpleModule();
        module.addSerializer(Instant.class, new InstantStringSerializer(properties.dateTimeFormatter()));
        module.addSerializer(LocalDate.class, new LocalDateStringSerializer());
        module.addSerializer(Long.class, new LongStringSerializer());
        module.addSerializer(Long.TYPE, new LongStringSerializer());
        return jsonMapper.rebuild()
                .addModule(new io.saasforge.metadata.json.NativeMetadataRevisionJsonModule())
                .addModule(new BiScalarJsonModule(properties.dateTimeFormatter()))
                .addModule(module)
                .build();
    }

    private static final class InstantStringSerializer extends ValueSerializer<Instant> {

        private final DateTimeFormatter formatter;

        private InstantStringSerializer(DateTimeFormatter formatter) {
            this.formatter = formatter;
        }

        @Override
        public void serialize(Instant value, JsonGenerator gen, SerializationContext serializers) throws JacksonException {
            gen.writeString(formatter.format(value));
        }
    }

    private static final class LocalDateStringSerializer extends ValueSerializer<LocalDate> {

        @Override
        public void serialize(LocalDate value, JsonGenerator gen, SerializationContext serializers) throws JacksonException {
            gen.writeString(DateTimeFormatter.ISO_LOCAL_DATE.format(value));
        }
    }

    private static final class LongStringSerializer extends ValueSerializer<Long> {

        @Override
        public void serialize(Long value, JsonGenerator gen, SerializationContext serializers) throws JacksonException {
            gen.writeString(value.toString());
        }
    }
}
