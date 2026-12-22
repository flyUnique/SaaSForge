package io.saasforge.ocr.adapter.provider;

import com.aliyun.ocr_api20210707.Client;
import com.aliyun.tea.TeaException;
import com.tencentcloudapi.common.exception.TencentCloudSDKException;
import com.tencentcloudapi.ocr.v20181119.OcrClient;
import io.saasforge.ocr.adapter.provider.aliyun.AliyunOcrProvider;
import io.saasforge.ocr.adapter.provider.tencent.TencentOcrProvider;
import io.saasforge.ocr.domain.OcrRecognitionType;
import io.saasforge.ocr.port.OcrProvider;
import io.saasforge.ocr.port.OcrProvider.OcrProviderRequest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.io.IOException;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class OcrProviderFailureClassificationTest {

    private static final String SENSITIVE_MESSAGE = "provider included a signed file URL and credential";
    private static final OcrProviderRequest REQUEST = new OcrProviderRequest(OcrRecognitionType.GENERAL_TEXT,
            URI.create("https://files.example.test/input.png"), "input.png", "image/png");

    @ParameterizedTest
    @MethodSource("aliyunFailures")
    void classifiesAliyunFailuresWithoutExposingProviderMessages(Exception failure, String code, boolean retryable)
            throws Exception {
        var client = mock(Client.class);
        when(client.recognizeAllText(any())).thenThrow(failure);
        assertFailure(new AliyunOcrProvider(client), code, retryable);
    }

    @ParameterizedTest
    @MethodSource("tencentFailures")
    void classifiesTencentFailuresWithoutExposingProviderMessages(TencentCloudSDKException failure, String code,
            boolean retryable) throws Exception {
        var client = mock(OcrClient.class);
        when(client.GeneralAccurateOCR(any())).thenThrow(failure);
        assertFailure(new TencentOcrProvider(client), code, retryable);
    }

    @Test
    void restoresInterruptionForAliyunSdkFailures() throws Exception {
        var client = mock(Client.class);
        when(client.recognizeAllText(any())).thenThrow(new InterruptedException(SENSITIVE_MESSAGE));
        try {
            assertFailure(new AliyunOcrProvider(client), "ALIYUN_OCR_INTERRUPTED", true);
            assertThat(Thread.currentThread().isInterrupted()).isTrue();
        } finally {
            Thread.interrupted();
        }
    }

    @Test
    void restoresInterruptionWrappedByTencentSdk() throws Exception {
        var client = mock(OcrClient.class);
        when(client.GeneralAccurateOCR(any())).thenThrow(
                new TencentCloudSDKException(SENSITIVE_MESSAGE, new InterruptedException("cancelled")));
        try {
            assertFailure(new TencentOcrProvider(client), "TENCENT_OCR_INTERRUPTED", true);
            assertThat(Thread.currentThread().isInterrupted()).isTrue();
        } finally {
            Thread.interrupted();
        }
    }

    private static Stream<Arguments> aliyunFailures() {
        return Stream.of(
                Arguments.of(aliyunError("InvalidAccessKeyId.NotFound", 401), "ALIYUN_OCR_AUTH_FAILED", false),
                Arguments.of(aliyunError("Forbidden.NoPermission", 403), "ALIYUN_OCR_AUTH_FAILED", false),
                Arguments.of(aliyunError("InvalidParameter.Image", 400), "ALIYUN_OCR_INVALID_REQUEST", false),
                Arguments.of(aliyunError("Throttling.User", 429), "ALIYUN_OCR_RATE_LIMITED", true),
                Arguments.of(aliyunError("ServiceUnavailable", 503), "ALIYUN_OCR_UNAVAILABLE", true),
                Arguments.of(new IOException(SENSITIVE_MESSAGE), "ALIYUN_OCR_NETWORK_ERROR", true),
                Arguments.of(new SocketTimeoutException(SENSITIVE_MESSAGE), "ALIYUN_OCR_TIMEOUT", true)
        );
    }

    private static Stream<Arguments> tencentFailures() {
        return Stream.of(
                Arguments.of(tencentError("AuthFailure.SignatureFailure"), "TENCENT_OCR_AUTH_FAILED", false),
                Arguments.of(tencentError("UnauthorizedOperation"), "TENCENT_OCR_AUTH_FAILED", false),
                Arguments.of(tencentError("InvalidParameterValue"), "TENCENT_OCR_INVALID_REQUEST", false),
                Arguments.of(tencentError("FailedOperation.ImageDecodeFailed"), "TENCENT_OCR_INVALID_REQUEST", false),
                Arguments.of(tencentError("FailedOperation.UnOpenError"), "TENCENT_OCR_REJECTED", false),
                Arguments.of(tencentError("RequestLimitExceeded"), "TENCENT_OCR_RATE_LIMITED", true),
                Arguments.of(tencentError("InternalError"), "TENCENT_OCR_UNAVAILABLE", true),
                Arguments.of(new TencentCloudSDKException(SENSITIVE_MESSAGE, new IOException("reset")),
                        "TENCENT_OCR_NETWORK_ERROR", true),
                Arguments.of(new TencentCloudSDKException(SENSITIVE_MESSAGE, new SocketTimeoutException("timeout")),
                        "TENCENT_OCR_TIMEOUT", true)
        );
    }

    private static TeaException aliyunError(String code, int status) {
        TeaException error = new TeaException();
        error.setCode(code);
        error.setStatusCode(status);
        error.setMessage(SENSITIVE_MESSAGE);
        return error;
    }

    private static TencentCloudSDKException tencentError(String code) {
        return new TencentCloudSDKException(SENSITIVE_MESSAGE, "request-test", code);
    }

    private static void assertFailure(OcrProvider provider, String code, boolean retryable) {
        assertThatThrownBy(() -> provider.recognize(REQUEST)).isInstanceOfSatisfying(ProviderException.class, error -> {
            assertThat(error.errorCode()).isEqualTo(code);
            assertThat(error.retryable()).isEqualTo(retryable);
            assertThat(error.outcomeKnown()).isEqualTo(!code.endsWith("NETWORK_ERROR") && !code.endsWith("TIMEOUT") && !code.endsWith("INTERRUPTED"));
            assertThat(error.getMessage()).doesNotContain(SENSITIVE_MESSAGE);
        });
    }
}
