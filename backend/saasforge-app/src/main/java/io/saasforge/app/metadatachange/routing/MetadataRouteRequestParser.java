package io.saasforge.app.metadatachange.routing;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.cfg.CoercionAction;
import tools.jackson.databind.cfg.CoercionInputShape;
import io.saasforge.metadatarelease.core.routing.RouteChecks;

/** Strict DTO boundary rejects arbitrary attributes/actors, as well as misspelled nested config fields. */
final class MetadataRouteRequestParser {
    private final ObjectMapper mapper;
    MetadataRouteRequestParser(ObjectMapper mapper) {
        var longs = new tools.jackson.databind.module.SimpleModule();
        var canonicalLong = new tools.jackson.databind.ValueDeserializer<Long>() {
            @Override public Long deserialize(tools.jackson.core.JsonParser input, tools.jackson.databind.DeserializationContext context) throws JacksonException {
                try {
                    if (!input.hasToken(tools.jackson.core.JsonToken.VALUE_STRING)) throw new IllegalArgumentException("Long must be a canonical decimal string");
                    return io.saasforge.common.json.LongValueContract.nonNegativeString(input.getText(),"Long");
                } catch (IllegalArgumentException invalid) {
                    throw tools.jackson.databind.DatabindException.from(input,invalid.getMessage(),invalid);
                }
            }
        };
        longs.addDeserializer(Long.class,canonicalLong); longs.addDeserializer(Long.TYPE,canonicalLong);
        this.mapper = mapper.rebuild()
                .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                .enable(tools.jackson.databind.cfg.EnumFeature.FAIL_ON_NUMBERS_FOR_ENUMS)
                .enable(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES)
                .disable(DeserializationFeature.ACCEPT_FLOAT_AS_INT)
                .addModule(new io.saasforge.metadata.json.NativeMetadataRevisionJsonModule())
                .addModule(longs)
                .withCoercionConfig(Integer.TYPE, config -> config.setCoercion(CoercionInputShape.String, CoercionAction.Fail))
                .withCoercionConfig(Integer.class, config -> config.setCoercion(CoercionInputShape.String, CoercionAction.Fail))
                .build();
        // basisPoints is an explicit JSON integer; Long ID/revision strings remain supported.
    }
    <T> T parse(JsonNode body, Class<T> type) {
        if (body == null || !body.isObject() || body.toString().length() > 65536) throw RouteChecks.bad("Invalid or oversized routing request");
        try { return mapper.treeToValue(body, type); }
        catch (JacksonException exception) { throw RouteChecks.bad("Invalid routing request fields"); }
    }
    static long expected(Long value) {
        if (value == null || value < 0) throw RouteChecks.bad("expectedVersion is required and must not be negative");
        return value;
    }
}
