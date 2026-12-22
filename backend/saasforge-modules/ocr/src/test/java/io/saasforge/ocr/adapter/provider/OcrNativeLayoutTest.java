package io.saasforge.ocr.adapter.provider;

import com.aliyun.ocr_api20210707.Client;
import com.aliyun.ocr_api20210707.models.DataSubImagesKvInfoKvDetailsValue;
import com.aliyun.ocr_api20210707.models.DataSubImagesKvInfoKvDetailsValue.DataSubImagesKvInfoKvDetailsValueValuePoints;
import com.aliyun.ocr_api20210707.models.RecognizeAllTextResponse;
import com.aliyun.ocr_api20210707.models.RecognizeAllTextResponseBody;
import com.aliyun.ocr_api20210707.models.RecognizeAllTextResponseBody.RecognizeAllTextResponseBodyData;
import com.aliyun.ocr_api20210707.models.RecognizeAllTextResponseBody.RecognizeAllTextResponseBodyDataSubImages;
import com.aliyun.ocr_api20210707.models.RecognizeAllTextResponseBody.RecognizeAllTextResponseBodyDataSubImagesKvInfo;
import com.tencentcloudapi.ocr.v20181119.OcrClient;
import com.tencentcloudapi.ocr.v20181119.models.Coord;
import com.tencentcloudapi.ocr.v20181119.models.GeneralAccurateOCRResponse;
import com.tencentcloudapi.ocr.v20181119.models.IDCardOCRResponse;
import com.tencentcloudapi.ocr.v20181119.models.ItemCoord;
import com.tencentcloudapi.ocr.v20181119.models.RecognizeTableOCRResponse;
import com.tencentcloudapi.ocr.v20181119.models.TableCell;
import com.tencentcloudapi.ocr.v20181119.models.TableDetectInfo;
import com.tencentcloudapi.ocr.v20181119.models.TextDetection;
import io.saasforge.ocr.adapter.provider.aliyun.AliyunOcrProvider;
import io.saasforge.ocr.adapter.provider.tencent.TencentOcrProvider;
import io.saasforge.ocr.domain.OcrField;
import io.saasforge.ocr.domain.OcrProviderResult;
import io.saasforge.ocr.domain.OcrRecognitionType;
import io.saasforge.ocr.port.OcrProvider.OcrProviderRequest;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class OcrNativeLayoutTest {
    private static final JsonMapper JSON = new JsonMapper();

    @Test
    void legacyConstructionAndJsonKeepTheirExactShape() {
        var result = new OcrProviderResult("r", "ID_CARD", List.of(new OcrField("name", "Example", 95.0)),
                List.of(), List.of(), List.of());
        JsonNode tree = JSON.valueToTree(result);
        assertThat(tree.has("layout")).isFalse();
        assertThat(tree.size()).isEqualTo(6);
        assertThat(JSON.treeToValue(tree, OcrProviderResult.class)).isEqualTo(result);
    }

    @Test
    void aliyunKeyValueCoordinatesAndAliasesShareTheSameEvidence() throws Exception {
        Client client = mock(Client.class);
        var field = new DataSubImagesKvInfoKvDetailsValue().setKeyName("birthDate").setValue("2000-01-01")
                .setValueConfidence(95).setValuePoints(List.of(ap(20, 10), ap(80, 10), ap(80, 30), ap(20, 30)));
        var image = new RecognizeAllTextResponseBodyDataSubImages().setKvInfo(
                new RecognizeAllTextResponseBodyDataSubImagesKvInfo().setKvDetails(Map.of("birth", field)));
        var body = new RecognizeAllTextResponseBody().setRequestId("r").setData(
                new RecognizeAllTextResponseBodyData().setWidth(200).setHeight(100).setSubImages(List.of(image)));
        when(client.recognizeAllText(any())).thenReturn(new RecognizeAllTextResponse().setBody(body));

        var result = new AliyunOcrProvider(client).recognize(request(OcrRecognitionType.ID_CARD));
        JsonNode page = JSON.valueToTree(result).path("layout").path("pages").path(0);
        assertThat(page.path("width").asInt()).isEqualTo(200);
        JsonNode block = page.path("blocks").path(0);
        assertThat(block.path("region").path("frame").asText()).isEqualTo("INPUT_IMAGE");
        assertThat(block.path("region").path("normalizedPolygon").path(0).path("x").asDouble()).isEqualTo(0.1);
        assertThat(block.path("confidence").asDouble()).isEqualTo(0.95);
        assertThat(page.path("fields").size()).isEqualTo(2);
        JsonNode original = page.path("fields").path(0);
        JsonNode alias = page.path("fields").path(1);
        assertThat(alias.path("derivedFrom").asText()).isEqualTo(original.path("id").asText());
        assertThat(alias.path("sourceBlockIds")).isEqualTo(original.path("sourceBlockIds"));
        assertThat(block.path("providerPath").asText()).contains("/KvDetails/birth");
        assertThat(result.fields().getFirst().confidence()).isEqualTo(95.0);
        verify(client).recognizeAllText(org.mockito.ArgumentMatchers.argThat(r ->
                "points".equals(r.getOutputCoordinate()) && Boolean.TRUE.equals(r.getOutputOricoord())));
    }

    @Test
    void tencentPreservesOriginalPolygonAndDoesNotGuessMissingImageDimensions() throws Exception {
        OcrClient client = mock(OcrClient.class);
        TextDetection detection = new TextDetection();
        detection.setDetectedText("Example"); detection.setConfidence(97L);
        detection.setPolygon(new Coord[]{tp(20, 10), tp(80, 10), tp(80, 30), tp(20, 30)});
        ItemCoord rect = new ItemCoord(); rect.setX(999L); rect.setY(999L); rect.setWidth(10L); rect.setHeight(10L);
        detection.setItemPolygon(rect);
        var response = new GeneralAccurateOCRResponse(); response.setAngle(90F);
        response.setTextDetections(new TextDetection[]{detection});
        when(client.GeneralAccurateOCR(any())).thenReturn(response);

        var result = new TencentOcrProvider(client).recognize(request(OcrRecognitionType.GENERAL_TEXT));
        JsonNode page = JSON.valueToTree(result).path("layout").path("pages").path(0);
        JsonNode block = page.path("blocks").path(0);
        assertThat(block.path("region").path("pixelPolygon").path(0).path("x").asDouble()).isEqualTo(20);
        assertThat(block.path("region").path("frame").asText()).isEqualTo("INPUT_IMAGE");
        assertThat(block.path("region").path("normalizedPolygon").size()).isZero();
        assertThat(page.path("width").isNull()).isTrue();
        assertThat(page.path("rotationDegrees").asDouble()).isEqualTo(90);
        assertThat(block.path("confidence").asDouble()).isEqualTo(0.97);
        assertThat(result.textBlocks().getFirst().confidence()).isEqualTo(97.0);
    }

    @Test
    void tencentMergedCellKeepsSpansAndOriginalSourceWithoutChangingRows() throws Exception {
        OcrClient client = mock(OcrClient.class);
        TableCell cell = new TableCell(); cell.setRowTl(0L); cell.setRowBr(2L);
        cell.setColTl(0L); cell.setColBr(3L); cell.setText("Merged"); cell.setConfidence(98F);
        cell.setPolygon(new Coord[]{tp(0, 0), tp(60, 0), tp(60, 40), tp(0, 40)});
        var table = new TableDetectInfo(); table.setCells(new TableCell[]{cell});
        var response = new RecognizeTableOCRResponse(); response.setTableDetections(new TableDetectInfo[]{table});
        when(client.RecognizeTableOCR(any())).thenReturn(response);
        var result = new TencentOcrProvider(client).recognize(request(OcrRecognitionType.TABLE));
        assertThat(result.tables().getFirst().rows()).containsExactly(List.of("Merged", "", ""), List.of("", "", ""));
        JsonNode page = JSON.valueToTree(result).path("layout").path("pages").path(0);
        JsonNode mapped = page.path("tables").path(0).path("cells").path(0);
        assertThat(mapped.path("rowSpan").asInt()).isEqualTo(2);
        assertThat(mapped.path("columnSpan").asInt()).isEqualTo(3);
        assertThat(mapped.path("sourceBlockIds").path(0).asText()).isEqualTo(page.path("blocks").path(0).path("id").asText());
        assertThat(mapped.path("providerPath").asText()).isEqualTo("/Response/TableDetections/0/Cells/0");
    }

    @Test
    void documentFieldWithoutCoordinatesRetainsItsNativeFieldPath() throws Exception {
        OcrClient client = mock(OcrClient.class);
        var response = new IDCardOCRResponse(); response.setName("Example"); response.setBirth("2000-01-01");
        when(client.IDCardOCR(any())).thenReturn(response);
        JsonNode page = JSON.valueToTree(new TencentOcrProvider(client).recognize(request(OcrRecognitionType.ID_CARD)))
                .path("layout").path("pages").path(0);
        assertThat(page.path("fields").path(0).path("providerPath").asText()).isEqualTo("/Response/Name");
        assertThat(page.path("blocks").path(0).path("region").isNull()).isTrue();
        assertThat(page.path("fields").size()).isEqualTo(3);
    }

    private static DataSubImagesKvInfoKvDetailsValueValuePoints ap(int x, int y) {
        return new DataSubImagesKvInfoKvDetailsValueValuePoints().setX(x).setY(y);
    }

    @Test
    void tencentUsesActualDimensionsWithoutApplyingRotationTwiceAndRetainsDeskewedFallback() throws Exception {
        OcrClient client = mock(OcrClient.class);
        TextDetection original = new TextDetection(); original.setDetectedText("Original");
        original.setPolygon(new Coord[]{tp(20, 10), tp(80, 10), tp(80, 30), tp(20, 30)});
        TextDetection deskewed = new TextDetection(); deskewed.setDetectedText("Deskewed");
        ItemCoord rect = new ItemCoord(); rect.setX(30L); rect.setY(40L); rect.setWidth(10L); rect.setHeight(20L);
        deskewed.setItemPolygon(rect);
        var response = new GeneralAccurateOCRResponse(); response.setAngle(90F);
        response.setTextDetections(new TextDetection[]{original, deskewed});
        when(client.GeneralAccurateOCR(any())).thenReturn(response);
        var request = new OcrProviderRequest(OcrRecognitionType.GENERAL_TEXT,
                URI.create("https://files.example.test/input.png"), "input.png", "image/png", 200, 100);
        var page = new TencentOcrProvider(client).recognize(request).layout().pages().getFirst();
        assertThat(page.blocks().getFirst().region().normalizedPolygon().getFirst())
                .isEqualTo(new io.saasforge.ocr.domain.OcrLayout.Point(0.1, 0.1));
        assertThat(page.blocks().get(1).region().frame()).isEqualTo(io.saasforge.ocr.domain.OcrLayout.Frame.DESKEWED_IMAGE);
        assertThat(page.blocks().get(1).region().normalizedPolygon()).isEmpty();
        assertThat(page.blocks()).extracting(block -> block.readingOrder()).containsExactly(0, 1);
    }

    @Test
    void aliyunInclusiveSpansAndNativeBlockReferencesSurviveMultipleSubImages() throws Exception {
        Client client = mock(Client.class);
        var block = new com.aliyun.ocr_api20210707.models.RecognizeAllTextResponseBody.RecognizeAllTextResponseBodyDataSubImagesBlockInfoBlockDetails()
                .setBlockId(7).setBlockContent("Repeated").setBlockConfidence(99);
        var cell = new com.aliyun.ocr_api20210707.models.RecognizeAllTextResponseBody.RecognizeAllTextResponseBodyDataSubImagesTableInfoTableDetailsCellDetails()
                .setRowStart(0).setRowEnd(1).setColumnStart(0).setColumnEnd(2).setCellContent("Repeated").setBlockList(List.of(7));
        var table = new com.aliyun.ocr_api20210707.models.RecognizeAllTextResponseBody.RecognizeAllTextResponseBodyDataSubImagesTableInfoTableDetails()
                .setRowCount(2).setColumnCount(3).setCellDetails(List.of(cell));
        var image = new RecognizeAllTextResponseBodyDataSubImages()
                .setBlockInfo(new com.aliyun.ocr_api20210707.models.RecognizeAllTextResponseBody.RecognizeAllTextResponseBodyDataSubImagesBlockInfo().setBlockDetails(List.of(block)))
                .setTableInfo(new com.aliyun.ocr_api20210707.models.RecognizeAllTextResponseBody.RecognizeAllTextResponseBodyDataSubImagesTableInfo().setTableDetails(List.of(table)));
        var data = new RecognizeAllTextResponseBodyData().setWidth(200).setHeight(100).setSubImages(List.of(image, image));
        when(client.recognizeAllText(any())).thenReturn(new RecognizeAllTextResponse().setBody(new RecognizeAllTextResponseBody().setData(data)));
        var result = new AliyunOcrProvider(client).recognize(request(OcrRecognitionType.TABLE));
        var page = result.layout().pages().getFirst();
        assertThat(page.tables()).hasSize(2);
        assertThat(page.tables().getFirst().cells().getFirst().rowSpan()).isEqualTo(2);
        assertThat(page.tables().getFirst().cells().getFirst().columnSpan()).isEqualTo(3);
        assertThat(page.tables().getFirst().cells().getFirst().sourceBlockIds()).contains("b1");
        assertThat(page.tables().get(1).cells().getFirst().sourceBlockIds()).contains("b3").doesNotContain("b1");
        assertThat(result.tables().getFirst().rows()).containsExactly(List.of("Repeated", "", ""), List.of("", "", ""));
    }
    private static Coord tp(long x, long y) { var point = new Coord(); point.setX(x); point.setY(y); return point; }
    private static OcrProviderRequest request(OcrRecognitionType type) {
        return new OcrProviderRequest(type, URI.create("https://files.example.test/input.png"), "input.png", "image/png");
    }
}
