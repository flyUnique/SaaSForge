package io.saasforge.fileparsing.adapter.capability;

import org.junit.jupiter.api.Test;
import java.nio.charset.StandardCharsets;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FileParseNativeContentTest {
    @Test
    void parsesQuotedCsvAndPreservesStringsAndMultilineCells() {
        var parsed = FileParseNativeContent.candidate("text/csv", bytes("name,note\r\n\"A,B\",\"line1\nline2\"\r\n\"quote\"\"x\",001\r\n"));
        assertThat(parsed.path("tables").get(0).path("rows").get(0).get(0).asText()).isEqualTo("A,B");
        assertThat(parsed.path("tables").get(0).path("rows").get(0).get(1).asText()).isEqualTo("line1\nline2");
        assertThat(parsed.path("tables").get(0).path("rows").get(1).get(1).asText()).isEqualTo("001");
    }

    @Test
    void rejectsAmbiguousCsvMalformedUtf8AndUnboundedJson() {
        assertThatThrownBy(() -> FileParseNativeContent.candidate("text/csv", bytes("a,a\n1,2"))).isInstanceOf(FileParseInputRejectedException.class);
        assertThatThrownBy(() -> FileParseNativeContent.candidate("text/csv", bytes("a,b\n1"))).isInstanceOf(FileParseInputRejectedException.class);
        assertThatThrownBy(() -> FileParseNativeContent.candidate("text/plain", new byte[]{(byte) 0xc3, 0x28})).isInstanceOf(FileParseInputRejectedException.class);
        assertThatThrownBy(() -> FileParseNativeContent.candidate("application/json", bytes("[".repeat(70) + "0" + "]".repeat(70)))).isInstanceOf(FileParseInputRejectedException.class);
        assertThatThrownBy(() -> FileParseNativeContent.candidate("application/json", bytes("{\"x\":1,\"x\":2}"))).isInstanceOf(FileParseInputRejectedException.class);
        assertThatThrownBy(() -> FileParseNativeContent.candidate("application/json", bytes("{\"x\":1e10000000}"))).isInstanceOf(FileParseInputRejectedException.class);
    }

    @Test
    void keepsJsonDecimalFieldsAndTextWithoutRasterization() {
        assertThat(FileParseNativeContent.candidate("application/json", bytes("{\"amount\":12.40}")).path("fields").path("amount").decimalValue()).isEqualByComparingTo("12.40");
        assertThat(FileParseNativeContent.candidate("text/plain", bytes("hello\nworld")).path("text").asText()).isEqualTo("hello\nworld");
    }

    private static byte[] bytes(String value) { return value.getBytes(StandardCharsets.UTF_8); }
}
