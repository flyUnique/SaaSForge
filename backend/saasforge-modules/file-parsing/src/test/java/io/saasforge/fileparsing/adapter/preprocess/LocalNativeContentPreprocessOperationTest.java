package io.saasforge.fileparsing.adapter.preprocess;

import io.saasforge.fileparsing.adapter.capability.FileParseInputRejectedException;
import io.saasforge.fileparsing.adapter.capability.FileParseNativeContent;
import io.saasforge.fileparsing.port.FileParsePreprocessOperation;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class LocalNativeContentPreprocessOperationTest {
    private final LocalNativeContentPreprocessOperation operation=new LocalNativeContentPreprocessOperation();

    @Test
    void retainsExactBytesMimeAndMeasuredTextLengthIncludingEmptyPlainText() {
        for (var fixture:List.of(new String[]{"text/plain","ASCII"},new String[]{"text/plain; charset=UTF-8","\ufeff中文 🧪"},
                new String[]{"application/json","{\"amount\":12.40}"},new String[]{"text/csv","name,value\nA,001\n"},
                new String[]{"text/plain",""},new String[]{"text/plain"," \n"})) {
            byte[] bytes=fixture[1].getBytes(StandardCharsets.UTF_8);
            var output=operation.execute(new FileParsePreprocessOperation.Input(bytes,fixture[0],0),Map.of());
            assertThat(output.bytes()).isEqualTo(bytes);
            assertThat(output.contentType()).isEqualTo(fixture[0]);
            assertThat(output.metadata()).containsEntry("nativeContentType",fixture[0])
                    .containsEntry("textLength",FileParseNativeContent.text(bytes).length()).containsEntry("groupable",true);
            assertThat(output.geometry()).isNull();
        }
    }

    @Test
    void retainsStrictUtf8JsonCsvAndParameterBoundaries() {
        for (String type:List.of("application/json","text/csv"))
            assertThatThrownBy(() -> operation.execute(new FileParsePreprocessOperation.Input(new byte[0],type,0),Map.of()))
                    .isInstanceOf(FileParseInputRejectedException.class);
        for (var fixture:List.of(new String[]{"application/json","{\"x\":1,\"x\":2}"},new String[]{"text/csv","a,a\n1,2"},
                new String[]{"text/csv","a,b\n1"},new String[]{"image/png","plain"},new String[]{"text/plain","a\u0000b"}))
            assertThatThrownBy(() -> operation.execute(new FileParsePreprocessOperation.Input(fixture[1].getBytes(StandardCharsets.UTF_8),fixture[0],0),Map.of()))
                    .isInstanceOf(FileParseInputRejectedException.class);
        assertThatThrownBy(() -> operation.execute(new FileParsePreprocessOperation.Input(new byte[]{(byte)0xc3,0x28},"text/plain",0),Map.of()))
                .isInstanceOf(FileParseInputRejectedException.class);
        assertThatThrownBy(() -> operation.execute(new FileParsePreprocessOperation.Input(new byte[]{65},"text/plain",0),Map.of("groupable",false)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(operation.identity()).isEqualTo(LocalNativeContentPreprocessOperation.descriptor());
        assertThat(operation.identity().code()).isEqualTo("local.native-content");
        assertThat(operation.identity().version()).isEqualTo("1");
    }
}
