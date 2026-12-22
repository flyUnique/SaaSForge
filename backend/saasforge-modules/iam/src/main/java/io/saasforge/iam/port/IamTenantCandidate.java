package io.saasforge.iam.port;

public record IamTenantCandidate(Long tenantId, String tenantCode, String tenantName, boolean available) {
}
