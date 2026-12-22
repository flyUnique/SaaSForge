package io.saasforge.sandbox.e2b;

import io.saasforge.sandbox.core.runtime.SandboxError;
import io.saasforge.sandbox.core.runtime.SandboxErrorCategory;
import io.saasforge.sandbox.provider.SandboxProviderOperationResult;

import java.util.Locale;

public final class E2bErrorMapper {

    public SandboxProviderOperationResult failure(RuntimeException exception, boolean mutating) {
        boolean acceptanceUnknown = exception instanceof E2bControlPlaneException control
                && control.acceptanceUnknown()
                || exception instanceof E2bDataPlaneException data
                && data.acceptanceUnknown();
        int statusCode = exception instanceof E2bControlPlaneException control
                ? control.statusCode()
                : exception instanceof E2bDataPlaneException data ? data.statusCode() : 0;
        String code = statusCode > 0
                ? "SANDBOX_E2B_HTTP_" + statusCode
                : exception instanceof E2bDataPlaneException data
                ? "SANDBOX_E2B_" + stableErrorSuffix(data.safeCode())
                : "SANDBOX_E2B_TRANSPORT";
        SandboxErrorCategory category = acceptanceUnknown && mutating
                ? SandboxErrorCategory.ACCEPTANCE_UNKNOWN
                : retryableHttpStatus(statusCode) || acceptanceUnknown
                ? SandboxErrorCategory.RETRYABLE_BEFORE_ACCEPT
                : SandboxErrorCategory.PERMANENT;
        SandboxError error = new SandboxError(
                code,
                category,
                category == SandboxErrorCategory.ACCEPTANCE_UNKNOWN
                        ? "E2B operation acceptance could not be confirmed"
                        : "E2B operation failed",
                category != SandboxErrorCategory.PERMANENT);
        return category == SandboxErrorCategory.ACCEPTANCE_UNKNOWN
                ? new SandboxProviderOperationResult.AcceptanceUnknown(error)
                : new SandboxProviderOperationResult.Rejected(error);
    }

    public SandboxProviderOperationResult httpFailure(int statusCode) {
        SandboxErrorCategory category = retryableHttpStatus(statusCode)
                ? SandboxErrorCategory.ACCEPTANCE_UNKNOWN
                : SandboxErrorCategory.PERMANENT;
        SandboxError error = new SandboxError(
                "SANDBOX_E2B_HTTP_" + statusCode,
                category,
                "E2B HTTP provider returned status " + statusCode,
                category == SandboxErrorCategory.ACCEPTANCE_UNKNOWN
        );
        if (category == SandboxErrorCategory.ACCEPTANCE_UNKNOWN) {
            return new SandboxProviderOperationResult.AcceptanceUnknown(error);
        }
        return new SandboxProviderOperationResult.Rejected(error);
    }

    public SandboxProviderOperationResult transportFailure(String code) {
        return new SandboxProviderOperationResult.AcceptanceUnknown(new SandboxError(
                "SANDBOX_E2B_HTTP_" + stableErrorSuffix(code),
                SandboxErrorCategory.ACCEPTANCE_UNKNOWN,
                "E2B HTTP request failed before acceptance could be confirmed",
                true));
    }

    public String stableSandboxErrorCode(String code) {
        if (code != null && code.matches("^SANDBOX_[A-Z0-9_]+$")) {
            return code;
        }
        return "SANDBOX_E2B_" + stableErrorSuffix(code);
    }

    private static boolean retryableHttpStatus(int statusCode) {
        return statusCode == 408 || statusCode == 409 || statusCode == 425 || statusCode == 429 || statusCode >= 500;
    }

    private static String stableErrorSuffix(String code) {
        String source = code == null || code.isBlank() ? "ERROR" : code.toUpperCase(Locale.ROOT);
        String suffix = source.replaceAll("[^A-Z0-9_]", "_");
        if (suffix.isBlank()) {
            return "ERROR";
        }
        return suffix;
    }
}
