package io.saasforge.ocr.adapter.provider;

import com.aliyun.sdk.gateway.pop.exception.PopClientException;
import com.aliyun.sdk.gateway.pop.exception.PopServerException;
import com.aliyun.tea.TeaException;
import com.tencentcloudapi.common.exception.TencentCloudSDKException;

import java.io.IOException;
import java.net.SocketTimeoutException;
import java.net.http.HttpTimeoutException;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.TimeoutException;

/** Classifies supplier failures without propagating upstream messages or signed file URLs. */
public final class OcrProviderFailures {

    private static final Set<String> TENCENT_INVALID_IMAGE_CODES = Set.of(
            "failedoperation.cardsideerror", "failedoperation.emptyimageerror", "failedoperation.idcardinfoillegal",
            "failedoperation.idcardtoosmall", "failedoperation.imageblur", "failedoperation.imagedecodefailed",
            "failedoperation.imagenoidcard", "failedoperation.imagesizetoolarge", "failedoperation.multicarderror",
            "limitexceeded.toolargefileerror");

    private OcrProviderFailures() { }

    public static ProviderException aliyun(Exception exception) {
        ProviderException transport = transport("ALIYUN", exception);
        if (transport != null) return transport;
        TeaException sdk = cause(exception, TeaException.class);
        if (sdk != null) return aliyunResponse(sdk.getCode(), sdk.getStatusCode());
        PopClientException client = cause(exception, PopClientException.class);
        if (client != null) return aliyunResponse(client.getErrCode(), client.getStatusCode());
        PopServerException server = cause(exception, PopServerException.class);
        if (server != null) return aliyunResponse(server.getErrCode(), server.getStatusCode());
        return failure("ALIYUN", "FAILED", true);
    }

    private static ProviderException aliyunResponse(String errorCode, Integer httpStatus) {
        String code = normalized(errorCode);
        int status = httpStatus == null ? 0 : httpStatus;
        if (status == 429 || code.startsWith("throttling")) return knownFailure("ALIYUN", "RATE_LIMITED", true);
        if (status == 401 || status == 403 || code.startsWith("invalidaccesskeyid")
                || code.startsWith("invalidsecuritytoken") || code.startsWith("signature") || code.startsWith("forbidden")) {
            return knownFailure("ALIYUN", "AUTH_FAILED", false);
        }
        if (status == 408 || code.contains("timeout")) return failure("ALIYUN", "TIMEOUT", true);
        if (status >= 500 || code.startsWith("internalerror") || code.startsWith("serviceunavailable")) {
            return knownFailure("ALIYUN", "UNAVAILABLE", true);
        }
        if (code.startsWith("invalidparameter") || code.startsWith("invalidimage")) {
            return knownFailure("ALIYUN", "INVALID_REQUEST", false);
        }
        if (status >= 400 && status < 500) return knownFailure("ALIYUN", "REJECTED", false);
        return failure("ALIYUN", "FAILED", true);
    }

    public static ProviderException tencent(Exception exception) {
        ProviderException transport = transport("TENCENT", exception);
        if (transport != null) return transport;
        TencentCloudSDKException sdk = cause(exception, TencentCloudSDKException.class);
        if (sdk != null) {
            String code = normalized(sdk.getErrorCode());
            if (code.startsWith("requestlimitexceeded")) return knownFailure("TENCENT", "RATE_LIMITED", true);
            if (code.startsWith("authfailure") || code.startsWith("unauthorizedoperation")) {
                return knownFailure("TENCENT", "AUTH_FAILED", false);
            }
            if (code.startsWith("invalidparameter") || code.startsWith("missingparameter")
                    || TENCENT_INVALID_IMAGE_CODES.contains(code)) return knownFailure("TENCENT", "INVALID_REQUEST", false);
            if (code.equals("requesttimeout")) return failure("TENCENT", "TIMEOUT", true);
            if (code.startsWith("internalerror") || code.equals("serversideerror") || code.equals("failedoperation.unknownerror")) {
                return knownFailure("TENCENT", "UNAVAILABLE", true);
            }
            if (code.equals("failedoperation.downloaderror") || code.equals("clientnetworkerror")) {
                return failure("TENCENT", "NETWORK_ERROR", true);
            }
            if (code.equals("failedoperation.unopenerror") || code.startsWith("resourceunavailable.inarrears")
                    || code.startsWith("resourceunavailable.resourcepackagerunout")
                    || code.startsWith("resourcessoldout.chargestatusexception") || code.startsWith("unsupportedoperation")) {
                return knownFailure("TENCENT", "REJECTED", false);
            }
        }
        return failure("TENCENT", "FAILED", true);
    }

    private static ProviderException transport(String provider, Exception exception) {
        if (cause(exception, InterruptedException.class) != null) {
            Thread.currentThread().interrupt();
            return failure(provider, "INTERRUPTED", true);
        }
        if (cause(exception, SocketTimeoutException.class) != null || cause(exception, HttpTimeoutException.class) != null
                || cause(exception, TimeoutException.class) != null) return failure(provider, "TIMEOUT", true);
        if (cause(exception, IOException.class) != null) return failure(provider, "NETWORK_ERROR", true);
        return null;
    }

    private static <T extends Throwable> T cause(Throwable failure, Class<T> type) {
        Throwable current = failure;
        for (int depth = 0; current != null && depth < 16; depth++) {
            if (type.isInstance(current)) return type.cast(current);
            current = current.getCause();
        }
        return null;
    }

    private static String normalized(String value) {
        return value == null ? "" : value.toLowerCase(Locale.ROOT);
    }

    private static ProviderException knownFailure(String provider,String category,boolean retryable) {
        return new ProviderException(provider+"_OCR_"+category,"OCR provider request failed",retryable,true);
    }

    private static ProviderException failure(String provider, String category, boolean retryable) {
        return new ProviderException(provider + "_OCR_" + category, "OCR provider request failed", retryable);
    }
}
