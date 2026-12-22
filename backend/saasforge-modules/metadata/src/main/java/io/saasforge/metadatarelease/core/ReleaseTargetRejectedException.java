package io.saasforge.metadatarelease.core;

import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;

import java.util.LinkedHashMap;
import java.util.Map;

public final class ReleaseTargetRejectedException extends ApplicationException {

    private static final Map<String, String> REASONS = Map.ofEntries(
            Map.entry("METADATA_RELEASE_ORIGIN_DOMAIN_AMBIGUOUS", "发布包包含多个来源域，请检查源资源的来源域配置"),
            Map.entry("METADATA_RELEASE_TARGET_APP_MISMATCH", "发布包与目标服务的 App 不一致，请检查目标配置"),
            Map.entry("RELEASE_APP_SCOPE_MISMATCH", "发布包与目标服务的 App 不一致，请检查目标配置"),
            Map.entry("RELEASE_BUNDLE_DIGEST_MISMATCH", "目标服务拒绝发布包：发布包摘要不一致，请检查发布包完整性"),
            Map.entry("RELEASE_ARTIFACT_DIGEST_MISMATCH", "目标服务拒绝发布包：资源摘要不一致，请检查发布包完整性"),
            Map.entry("RELEASE_BUNDLE_SCHEMA_UNSUPPORTED", "目标服务不支持该发布包格式，请检查源端与目标端的服务版本"),
            Map.entry("METADATA_RELEASE_IDEMPOTENCY_CONFLICT", "该推送请求与目标已有记录冲突，请检查原推送记录"),
            Map.entry("METADATA_RELEASE_PERMISSION_DENIED", "目标 API Key 缺少元数据接收权限，请检查目标环境授权"),
            Map.entry("METADATA_RELEASE_RECEIVER_AUTH_REQUIRED", "目标服务要求使用有效的 API Key，请检查目标凭据"),
            Map.entry("METADATA_RELEASE_RECEIVER_DESTINATION_MISMATCH", "接收端环境或 App 与发布目标不一致"));

    private ReleaseTargetRejectedException(int status, String code, String traceId) {
        super(ErrorType.BUSINESS, "METADATA_RELEASE_TARGET_REJECTED",
                REASONS.getOrDefault(code, fallbackMessage(status)), details(status, code, traceId));
    }

    public static ReleaseTargetRejectedException fromResponse(
            int status, String code, String message, String traceId
    ) {
        String knownCode = REASONS.containsKey(code == null ? "" : code) ? code : "";
        if (knownCode.isEmpty() && "BAD_REQUEST".equals(code)
                && REASONS.containsKey(message == null ? "" : message)) {
            knownCode = message;
        }
        return new ReleaseTargetRejectedException(status, knownCode, traceId);
    }

    private static String fallbackMessage(int status) {
        return switch (status) {
            case 401 -> "目标 API Key 无效或已失效，请更新目标凭据";
            case 403 -> "目标 API Key 缺少元数据接收权限，请检查目标环境授权";
            default -> "目标服务拒绝本次请求（HTTP " + status + "），请检查目标服务配置或日志";
        };
    }

    private static Map<String, Object> details(int status, String code, String traceId) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("targetHttpStatus", status);
        if (!code.isEmpty()) {
            result.put("targetErrorCode", code);
        }
        if (traceId != null && traceId.matches("[a-fA-F0-9]{32}")) {
            result.put("targetTraceId", traceId);
        }
        return result;
    }
}
