package io.saasforge.ocr.adapter.provider.aliyun;

import com.aliyun.ocr_api20210707.Client;
import com.aliyun.ocr_api20210707.models.DataSubImagesKvInfoKvDetailsValue;
import com.aliyun.ocr_api20210707.models.RecognizeAllTextResponse;
import com.aliyun.ocr_api20210707.models.RecognizeAllTextResponseBody;
import com.aliyun.ocr_api20210707.models.RecognizeAllTextResponseBody.RecognizeAllTextResponseBodyData;
import com.aliyun.ocr_api20210707.models.RecognizeAllTextResponseBody.RecognizeAllTextResponseBodyDataSubImages;
import com.aliyun.ocr_api20210707.models.RecognizeAllTextResponseBody.RecognizeAllTextResponseBodyDataSubImagesKvInfo;
import com.aliyun.ocr_api20210707.models.RecognizeAllTextResponseBody.RecognizeAllTextResponseBodyDataSubImagesTableInfo;
import com.aliyun.ocr_api20210707.models.RecognizeAllTextResponseBody.RecognizeAllTextResponseBodyDataSubImagesTableInfoTableDetails;
import com.aliyun.ocr_api20210707.models.RecognizeAllTextResponseBody.RecognizeAllTextResponseBodyDataSubImagesTableInfoTableDetailsCellDetails;
import io.saasforge.ocr.domain.OcrRecognitionType;
import io.saasforge.ocr.port.OcrProvider.OcrProviderRequest;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AliyunOcrProviderTest {

    @Test
    void replaysRealKvDetailsWithBusinessKeysNamedLikeCredentials() throws Exception {
        Client client = mock(Client.class);
        var image = new RecognizeAllTextResponseBodyDataSubImages().setKvInfo(
                new RecognizeAllTextResponseBodyDataSubImagesKvInfo().setKvDetails(Map.of(
                        "access_token", new DataSubImagesKvInfoKvDetailsValue().setValue("Synthetic value"),
                        "authorization", new DataSubImagesKvInfoKvDetailsValue().setValue("Synthetic authorization"))));
        var body = new RecognizeAllTextResponseBody().setRequestId("synthetic-request")
                .setData(new RecognizeAllTextResponseBodyData().setSubImages(List.of(image)));
        when(client.recognizeAllText(any())).thenReturn(new RecognizeAllTextResponse().setBody(body));
        var result = new AliyunOcrProvider(client).recognize(new OcrProviderRequest(
                OcrRecognitionType.GENERAL_TEXT, URI.create("https://files.example.test/input.png"), "input.png", "image/png"));
        assertThat(result.layout().pages().getFirst().fields()).hasSize(2).allSatisfy(field -> {
            assertThat(result.nativeEvidence().resolve(field.providerPath()).isMissingNode()).isFalse();
            assertThat(result.nativeEvidence().resolve(field.providerPath()).path("Value").asText()).isEqualTo(field.value());
        });
        assertThat(result.nativeEvidence().resolve("/Data/SubImages/0/KvInfo/KvDetails/access_token/Value").asText())
                .isEqualTo("Synthetic value");
    }

    @Test
    void preservesKeyValuesAndTableRowsFromTypedProviderResponse() throws Exception {
        Client client = mock(Client.class);
        var field = new DataSubImagesKvInfoKvDetailsValue().setKeyName("name").setValue("Example Person")
                .setValueConfidence(97);
        var cell = new RecognizeAllTextResponseBodyDataSubImagesTableInfoTableDetailsCellDetails()
                .setRowStart(0).setRowEnd(0).setColumnStart(0).setColumnEnd(0).setCellContent("Value");
        var table = new RecognizeAllTextResponseBodyDataSubImagesTableInfoTableDetails()
                .setRowCount(1).setColumnCount(1).setCellDetails(List.of(cell));
        var image = new RecognizeAllTextResponseBodyDataSubImages()
                .setKvInfo(new RecognizeAllTextResponseBodyDataSubImagesKvInfo().setKvDetails(Map.of("name", field)))
                .setTableInfo(new RecognizeAllTextResponseBodyDataSubImagesTableInfo().setTableDetails(List.of(table)));
        var body = new RecognizeAllTextResponseBody().setRequestId("request-aliyun")
                .setData(new RecognizeAllTextResponseBodyData().setContent("Recognized line").setSubImages(List.of(image)));
        when(client.recognizeAllText(any())).thenReturn(new RecognizeAllTextResponse().setBody(body));

        var result = new AliyunOcrProvider(client).recognize(new OcrProviderRequest(
                OcrRecognitionType.TABLE, URI.create("https://files.example.test/input.png"), "input.png", "image/png"));

        assertThat(result.nativeEvidence()).isNotNull();
        assertThat(result.nativeEvidence().adapterCode()).isEqualTo("aliyun");
        assertThat(result.nativeEvidence().resolve("/Data/SubImages/0/KvInfo/KvDetails/name/Value").asText()).isEqualTo("Example Person");
        assertThat(result.fields()).singleElement().satisfies(value -> {
            assertThat(value.key()).isEqualTo("name");
            assertThat(value.value()).isEqualTo("Example Person");
            assertThat(value.confidence()).isEqualTo(97.0);
        });
        assertThat(result.tables()).singleElement().satisfies(value ->
                assertThat(value.rows()).containsExactly(List.of("Value")));
        assertThat(result.providerRequestId()).isEqualTo("request-aliyun");
    }
}
