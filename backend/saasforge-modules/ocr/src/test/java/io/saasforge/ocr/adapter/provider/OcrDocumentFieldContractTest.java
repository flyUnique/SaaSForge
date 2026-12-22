package io.saasforge.ocr.adapter.provider;

import com.aliyun.ocr_api20210707.Client;
import com.aliyun.ocr_api20210707.models.DataSubImagesKvInfoKvDetailsValue;
import com.aliyun.ocr_api20210707.models.RecognizeAllTextResponse;
import com.aliyun.ocr_api20210707.models.RecognizeAllTextResponseBody;
import com.aliyun.ocr_api20210707.models.RecognizeAllTextResponseBody.RecognizeAllTextResponseBodyData;
import com.aliyun.ocr_api20210707.models.RecognizeAllTextResponseBody.RecognizeAllTextResponseBodyDataSubImages;
import com.aliyun.ocr_api20210707.models.RecognizeAllTextResponseBody.RecognizeAllTextResponseBodyDataSubImagesKvInfo;
import com.tencentcloudapi.ocr.v20181119.OcrClient;
import com.tencentcloudapi.ocr.v20181119.models.IDCardOCRRequest;
import com.tencentcloudapi.ocr.v20181119.models.IDCardOCRResponse;
import com.tencentcloudapi.ocr.v20181119.models.MLIDPassportOCRResponse;
import io.saasforge.ocr.adapter.provider.aliyun.AliyunOcrProvider;
import io.saasforge.ocr.adapter.provider.tencent.TencentOcrProvider;
import io.saasforge.ocr.domain.OcrField;
import io.saasforge.ocr.domain.OcrProviderResult;
import io.saasforge.ocr.domain.OcrRecognitionType;
import io.saasforge.ocr.port.OcrProvider.OcrProviderRequest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;

import java.net.URI;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class OcrDocumentFieldContractTest {

    @Test
    void identityCardsExposeTheSameCanonicalFieldsAndExistingCorrectAliasesAcrossProviders() throws Exception {
        Map<String, String> original = Map.of("name", "Example", "idNumber", "test-id", "sex", "女",
                "ethnicity", "汉", "birthDate", "2000-01-02", "address", "Example address",
                "issueAuthority", "Example authority", "validPeriod", "2020-2040");
        var aliyun = aliyun(original, OcrRecognitionType.ID_CARD);
        var client = mock(OcrClient.class);
        var response = new IDCardOCRResponse();
        response.setName("Example");
        response.setIdNum("test-id");
        response.setSex("女");
        response.setNation("汉");
        response.setBirth("2000-01-02");
        response.setAddress("Example address");
        response.setAuthority("Example authority");
        response.setValidDate("2020-2040");
        when(client.IDCardOCR(any())).thenReturn(response);
        var tencent = new TencentOcrProvider(client).recognize(request(OcrRecognitionType.ID_CARD));

        Map<String, String> expected = new LinkedHashMap<>(original);
        expected.put("dateOfBirth", "2000-01-02");
        expected.put("issuingAuthority", "Example authority");
        expected.put("validDate", "2020-2040");
        assertThat(values(aliyun)).containsExactlyInAnyOrderEntriesOf(expected);
        assertThat(values(tencent)).containsExactlyInAnyOrderEntriesOf(expected).doesNotContainKey("nationality");
        assertThat(aliyun.fields()).allSatisfy(field -> assertThat(field.confidence()).isEqualTo(97.0));
        assertThat(tencent.fields()).allSatisfy(field -> assertThat(field.confidence()).isNull());
    }

    @Test
    void passportsPreserveNationalityAndExistingAliasesAcrossProviders() throws Exception {
        Map<String, String> original = Map.of("name", "Example Person", "surname", "Person", "givenName", "Example",
                "passportNumber", "test-passport", "sex", "F", "nationality", "CHN", "birthDate", "2000-01-02",
                "validToDate", "2030-01-02", "passportType", "P");
        var aliyun = aliyun(original, OcrRecognitionType.PASSPORT);
        var client = mock(OcrClient.class);
        var response = new MLIDPassportOCRResponse();
        response.setName("Example Person");
        response.setSurname("Person");
        response.setGivenName("Example");
        response.setID("test-passport");
        response.setSex("F");
        response.setNationality("CHN");
        response.setDateOfBirth("2000-01-02");
        response.setDateOfExpiration("2030-01-02");
        response.setType("P");
        when(client.MLIDPassportOCR(any())).thenReturn(response);
        var tencent = new TencentOcrProvider(client).recognize(request(OcrRecognitionType.PASSPORT));

        Map<String, String> expected = new LinkedHashMap<>(original);
        expected.put("dateOfBirth", "2000-01-02");
        expected.put("dateOfExpiration", "2030-01-02");
        expected.put("documentType", "P");
        assertThat(values(aliyun)).containsExactlyInAnyOrderEntriesOf(expected);
        assertThat(values(tencent)).containsExactlyInAnyOrderEntriesOf(expected);
        assertThat(aliyun.fields()).allSatisfy(field -> assertThat(field.confidence()).isEqualTo(97.0));
    }

    @Test
    void normalizationPreservesOriginalFieldsAndNeverOverwritesAnExistingAlias() throws Exception {
        var result = aliyun(Map.of("birthDate", "2000-01-02", "dateOfBirth", "2000年1月2日",
                "mrzLine1", "TEST-MRZ", "issuingCountry", "CHN", "country", "中国"), OcrRecognitionType.PASSPORT);

        assertThat(values(result)).containsExactlyInAnyOrderEntriesOf(Map.of("birthDate", "2000-01-02",
                "dateOfBirth", "2000年1月2日", "mrzLine1", "TEST-MRZ", "issuingCountry", "CHN", "country", "中国"));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void letsTencentDetectBothIdentityCardSides(boolean back) throws Exception {
        var client = mock(OcrClient.class);
        var response = new IDCardOCRResponse();
        if (back) {
            response.setAuthority("Example authority");
            response.setValidDate("2020-2040");
        } else {
            response.setName("Example Person");
            response.setIdNum("test-id");
        }
        when(client.IDCardOCR(any())).thenReturn(response);
        var result = new TencentOcrProvider(client).recognize(request(OcrRecognitionType.ID_CARD));

        var sent = ArgumentCaptor.forClass(IDCardOCRRequest.class);
        verify(client).IDCardOCR(sent.capture());
        assertThat(sent.getValue().getCardSide()).isNull();
        assertThat(values(result)).containsEntry(back ? "issueAuthority" : "name",
                back ? "Example authority" : "Example Person");
    }

    private static OcrProviderResult aliyun(Map<String, String> values, OcrRecognitionType type) throws Exception {
        var client = mock(Client.class);
        Map<String, DataSubImagesKvInfoKvDetailsValue> details = new LinkedHashMap<>();
        values.forEach((key, value) -> details.put(key,
                new DataSubImagesKvInfoKvDetailsValue().setKeyName(key).setValue(value).setValueConfidence(97)));
        var image = new RecognizeAllTextResponseBodyDataSubImages()
                .setKvInfo(new RecognizeAllTextResponseBodyDataSubImagesKvInfo().setKvDetails(details));
        var body = new RecognizeAllTextResponseBody().setRequestId("request-aliyun")
                .setData(new RecognizeAllTextResponseBodyData().setSubImages(List.of(image)));
        when(client.recognizeAllText(any())).thenReturn(new RecognizeAllTextResponse().setBody(body));
        return new AliyunOcrProvider(client).recognize(request(type));
    }

    private static Map<String, String> values(OcrProviderResult result) {
        Map<String, String> values = new LinkedHashMap<>();
        for (OcrField field : result.fields()) {
            assertThat(values).doesNotContainKey(field.key());
            values.put(field.key(), field.value());
        }
        return values;
    }

    private static OcrProviderRequest request(OcrRecognitionType type) {
        return new OcrProviderRequest(type, URI.create("https://files.example.test/input.png"), "input.png", "image/png");
    }
}
