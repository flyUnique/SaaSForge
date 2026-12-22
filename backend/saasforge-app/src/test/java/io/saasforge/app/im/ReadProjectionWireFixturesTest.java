package io.saasforge.app.im;

import tools.jackson.core.JsonParser;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.ValueDeserializer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.module.SimpleModule;
import io.saasforge.app.web.config.WebDateTimeProperties;
import io.saasforge.app.web.config.WebJsonMapper;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.stream.Stream;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import static org.assertj.core.api.Assertions.assertThat;

/** The same literal fixtures feed the browser HTTP/parser tests. Every field must survive the
 * real response record and the actual web serializer, including numeric-vs-string types. */
class ReadProjectionWireFixturesTest {
    static Stream<Arguments> responses() {
        return Stream.of(
                Arguments.of("readState", io.saasforge.im.core.ImReadState.class),
                Arguments.of("history", io.saasforge.im.core.ImHistory.class));
    }

    @ParameterizedTest
    @MethodSource("responses")
    void actualResponseRecordSerializesExactlyLikeSharedBrowserFixture(String fixture, Class<?> responseType) throws Exception {
        // Only the fixture reader accepts the configured web display time, never the general app mapper.
        var time = new SimpleModule();
        time.addDeserializer(Instant.class, new ValueDeserializer<>() {
            @Override public Instant deserialize(JsonParser parser, DeserializationContext context) throws tools.jackson.core.JacksonException {
                return LocalDateTime.parse(parser.getText(), DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"))
                        .atZone(ZoneId.of("Asia/Shanghai")).toInstant();
            }
        });
        var reader = new tools.jackson.databind.json.JsonMapper().rebuild().findAndAddModules().addModule(time).build();
        JsonNode expected = reader.readTree(Path.of("../../packages/platform-console/src/shared/api/read-projection-fixtures.json").toFile()).at("/" + fixture);
        assertThat(expected.isMissingNode()).isFalse();
        Object response = reader.treeToValue(expected, responseType);
        var web = WebJsonMapper.copyOf(new tools.jackson.databind.json.JsonMapper().rebuild().findAndAddModules().build(), new WebDateTimeProperties());
        assertThat(reader.readTree(web.writeValueAsString(response))).isEqualTo(expected);
    }
}
