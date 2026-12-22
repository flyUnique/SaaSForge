package io.saasforge.scheduledtask.adapter.scheduler.xxl;

import java.util.Optional;

public record XxlJobAdminResult(boolean success, Optional<String> jobId, String message) {

    public static XxlJobAdminResult success(String jobId) {
        return new XxlJobAdminResult(true, Optional.ofNullable(jobId), "");
    }

    public static XxlJobAdminResult succeeded() {
        return new XxlJobAdminResult(true, Optional.empty(), "");
    }

    public static XxlJobAdminResult failure(String message) {
        return new XxlJobAdminResult(false, Optional.empty(), sanitize(message));
    }

    private static String sanitize(String message) {
        if (message == null || message.isBlank()) {
            return "xxl-job admin request failed";
        }
        String sanitized = message
                .replace('\n', ' ')
                .replace('\r', ' ')
                .replaceAll("(?i)(password|accessToken|cookie|token)(?:=|\\s+)\\S+", "$1=***")
                .trim();
        return sanitized.length() <= 512 ? sanitized : sanitized.substring(0, 512);
    }
}
