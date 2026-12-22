package io.saasforge.fileparsing.core.payload;

import tools.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FileParsePayloadJsonCodecTest {
    private final ObjectMapper mapper = new tools.jackson.databind.json.JsonMapper();
    private final FileParsePayloadJsonCodec codec = new FileParsePayloadJsonCodec(mapper);

    @Test
    void storesActualJsonWithStableOrderingAndReadsPersistedJson() throws Exception {
        var payload = mapper.readTree("{\"z\":2,\"candidate\":{\"name\":\"Sample\"}}");
        assertThat(codec.encode(payload)).isEqualTo("{\"candidate\":{\"name\":\"Sample\"},\"z\":2}");
        assertThat(codec.decode("{\"candidate\":{\"name\":\"Sample\"},\"z\":2}")).isEqualTo(payload);
    }

    @Test
    void rejectsMissingMalformedAndTrailingJson() {
        for (String invalid : new String[]{null, "", "not-json", "{} {}"}) {
            assertThatThrownBy(() -> codec.decode(invalid)).isInstanceOf(IllegalArgumentException.class);
        }
    }
}
