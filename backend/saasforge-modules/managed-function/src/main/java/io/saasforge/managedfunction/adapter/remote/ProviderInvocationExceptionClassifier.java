package io.saasforge.managedfunction.adapter.remote;

import com.aliyun.tea.TeaException;
import com.huaweicloud.sdk.core.exception.ServiceResponseException;
import io.saasforge.managedfunction.port.RemoteFunctionInvoker.ManagedFunctionInvocationOutcome;
import com.tencentcloudapi.common.exception.TencentCloudSDKException;

final class ProviderInvocationExceptionClassifier {

    private ProviderInvocationExceptionClassifier() {
    }

    static ManagedFunctionInvocationOutcome classifyAliyunFc(Throwable exception) {
        if (exception instanceof TeaException teaException && isExplicitClientError(teaException.getStatusCode())) {
            return new ManagedFunctionInvocationOutcome.Rejected(
                    "ALIYUN_FC_RESPONSE_REJECTED", "Alibaba Function Compute invocation was rejected");
        }
        return acceptanceUnknownAliyunFc();
    }

    static ManagedFunctionInvocationOutcome classifyAliyunFcStatus(Integer statusCode) {
        if (isExplicitClientError(statusCode)) {
            return new ManagedFunctionInvocationOutcome.Rejected(
                    "ALIYUN_FC_RESPONSE_REJECTED", "Alibaba Function Compute invocation was rejected");
        }
        return acceptanceUnknownAliyunFc();
    }

    static ManagedFunctionInvocationOutcome.AcceptanceUnknown acceptanceUnknownAliyunFc() {
        return new ManagedFunctionInvocationOutcome.AcceptanceUnknown(
                "Alibaba Function Compute invocation response was uncertain");
    }

    static ManagedFunctionInvocationOutcome classifyTencentScf(Throwable exception) {
        if (exception instanceof TencentCloudSDKException sdkException
                && isExplicitTencentClientError(sdkException.getErrorCode())) {
            return new ManagedFunctionInvocationOutcome.Rejected(
                    "TENCENT_SCF_RESPONSE_REJECTED", "Tencent SCF invocation was rejected");
        }
        return new ManagedFunctionInvocationOutcome.AcceptanceUnknown(
                "Tencent SCF invocation response was uncertain");
    }

    static ManagedFunctionInvocationOutcome classifyHuaweiFunctionGraph(Throwable exception) {
        if (exception instanceof ServiceResponseException serviceException
                && isExplicitClientError(serviceException.getHttpStatusCode())) {
            return new ManagedFunctionInvocationOutcome.Rejected(
                    "HUAWEI_FUNCTIONGRAPH_RESPONSE_REJECTED", "Huawei FunctionGraph invocation was rejected");
        }
        return new ManagedFunctionInvocationOutcome.AcceptanceUnknown(
                "Huawei FunctionGraph invocation response was uncertain");
    }

    static ManagedFunctionInvocationOutcome classifyHuaweiFunctionGraphStatus(Integer statusCode) {
        if (isExplicitClientError(statusCode)) {
            return new ManagedFunctionInvocationOutcome.Rejected(
                    "HUAWEI_FUNCTIONGRAPH_RESPONSE_REJECTED", "Huawei FunctionGraph invocation was rejected");
        }
        return new ManagedFunctionInvocationOutcome.AcceptanceUnknown(
                "Huawei FunctionGraph invocation response was uncertain");
    }

    private static boolean isExplicitClientError(Integer statusCode) {
        return statusCode != null && (statusCode == 400 || statusCode == 401 || statusCode == 403
                || statusCode == 404 || statusCode == 422);
    }

    private static boolean isExplicitTencentClientError(String errorCode) {
        return errorCode != null && (errorCode.startsWith("AuthFailure")
                || errorCode.startsWith("ResourceNotFound")
                || errorCode.startsWith("InvalidParameter")
                || errorCode.startsWith("UnsupportedOperation"));
    }
}
