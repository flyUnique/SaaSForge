package io.saasforge.ocr.adapter.provider.tencent;

import io.saasforge.ocr.domain.OcrRecognitionType;
import io.saasforge.ocr.port.OcrProvider.OcrProviderRequest;
import com.tencentcloudapi.ocr.v20181119.OcrClient;
import com.tencentcloudapi.ocr.v20181119.models.GeneralAccurateOCRResponse;
import com.tencentcloudapi.ocr.v20181119.models.IDCardOCRResponse;
import com.tencentcloudapi.ocr.v20181119.models.RecognizeTableOCRResponse;
import com.tencentcloudapi.ocr.v20181119.models.TableCell;
import com.tencentcloudapi.ocr.v20181119.models.TableDetectInfo;
import com.tencentcloudapi.ocr.v20181119.models.TextDetection;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class TencentOcrProviderTest {

    @Test
    void preservesDocumentFieldsInsteadOfTreatingAllResponsesAsText() throws Exception {
        OcrClient client = mock(OcrClient.class);
        IDCardOCRResponse response = new IDCardOCRResponse();
        response.setRequestId("request-document");
        response.setName("Example Person");
        response.setIdNum("test-document-reference");
        when(client.IDCardOCR(any())).thenReturn(response);

        var result = new TencentOcrProvider(client).recognize(request(OcrRecognitionType.ID_CARD));

        assertThat(result.nativeEvidence()).isNotNull();
        assertThat(result.nativeEvidence().adapterCode()).isEqualTo("tencent");
        assertThat(result.nativeEvidence().resolve("/Response/Name").asText()).isEqualTo("Example Person");
        assertThat(result.providerRequestId()).isEqualTo("request-document");
        assertThat(result.fields()).anySatisfy(field -> {
            assertThat(field.key()).isEqualTo("name");
            assertThat(field.value()).isEqualTo("Example Person");
        }).anySatisfy(field -> {
            assertThat(field.key()).isEqualTo("idNumber");
            assertThat(field.value()).isEqualTo("test-document-reference");
        });
    }

    @Test
    void preservesTextConfidenceWithoutCollectingProviderMetadata() throws Exception {
        OcrClient client = mock(OcrClient.class);
        TextDetection detection = new TextDetection();
        detection.setDetectedText("Recognized line");
        detection.setConfidence(95L);
        GeneralAccurateOCRResponse response = new GeneralAccurateOCRResponse();
        response.setRequestId("request-text");
        response.setTextDetections(new TextDetection[] {detection});
        when(client.GeneralAccurateOCR(any())).thenReturn(response);

        var result = new TencentOcrProvider(client).recognize(request(OcrRecognitionType.GENERAL_TEXT));

        assertThat(result.textBlocks()).singleElement().satisfies(block -> {
            assertThat(block.text()).isEqualTo("Recognized line");
            assertThat(block.confidence()).isEqualTo(95.0);
        });
    }

    @Test
    void tableRecognitionUsesTableApiAndRetainsCellCoordinates() throws Exception {
        OcrClient client = mock(OcrClient.class);
        TableCell first = cell(0L, 0L, "Header");
        TableCell second = cell(1L, 1L, "Value");
        TableDetectInfo table = new TableDetectInfo();
        table.setCells(new TableCell[] {second, first});
        RecognizeTableOCRResponse response = new RecognizeTableOCRResponse();
        response.setRequestId("request-table");
        response.setTableDetections(new TableDetectInfo[] {table});
        when(client.RecognizeTableOCR(any())).thenReturn(response);

        var result = new TencentOcrProvider(client).recognize(request(OcrRecognitionType.TABLE));

        assertThat(result.tables()).singleElement().satisfies(value ->
                assertThat(value.rows()).containsExactly(List.of("Header", ""), List.of("", "Value")));
    }

    private static TableCell cell(long row, long column, String text) {
        TableCell cell = new TableCell();
        cell.setRowTl(row);
        cell.setRowBr(row + 1);
        cell.setColTl(column);
        cell.setColBr(column + 1);
        cell.setText(text);
        return cell;
    }

    private static OcrProviderRequest request(OcrRecognitionType type) {
        return new OcrProviderRequest(type, URI.create("https://files.example.test/input.png"), "input.png", "image/png");
    }
}
