package io.saasforge.credential.adapter.persistence.mybatis.oauth;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.credential.port.oauth.OAuthPlatformRecoveryScanPort;

import java.time.Instant;
import java.util.List;

public final class MybatisOAuthPlatformRecoveryScan implements OAuthPlatformRecoveryScanPort {
    private final OAuthTokenOperationMapper operations;
    public MybatisOAuthPlatformRecoveryScan(OAuthTokenOperationMapper operations) { this.operations = java.util.Objects.requireNonNull(operations); }
    @Override public List<Candidate> scanPlatformRecoverable(Instant now, Cursor after, int limit) {
        if (limit < 1 || limit > 100) throw new IllegalArgumentException("OAUTH_RECOVERY_LIMIT_INVALID");
        java.util.Objects.requireNonNull(now);
        var query = Wrappers.<OAuthTokenOperationEntity>query().select("id", "app_id", "tenant_id", "credential_id", "updated_at")
                .and(q -> q.eq("status", "RETURNED").or(r -> r.in("status", "PREPARED", "DISPATCHED").apply("COALESCE(execution_deadline, deadline) <= {0}", now)));
        if (after != null) query.and(q -> q.gt("updated_at", after.updatedAt())
                .or(r -> r.eq("updated_at", after.updatedAt()).gt("id", after.operationId())));
        return operations.selectList(query.orderByAsc("updated_at", "id").last("LIMIT " + limit)).stream()
                .map(row -> new Candidate(new CredentialScope(row.getAppId(), row.getTenantId()), row.getCredentialId(), row.getId(), row.getUpdatedAt())).toList();
    }
}
