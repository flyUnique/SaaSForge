package io.saasforge.dataexchange.application.port;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.metadata.installation.NativeExecutionFence;
import io.saasforge.security.SecurityContext;

import java.util.Objects;

/** Internal provenance from the Exchange operation that selected the exact JDBC version. */
public record JdbcCredentialExecution(
        SecurityContext context, Operation operation, Long queryVersionId, String queryDigest, Long releaseBindingId,
        boolean validationOnly, AsyncJob exportJob, String exportStampDigest,
        NativeExecutionFence preparationFence, Long consumingTenantId
) {
    public enum Operation { PROBE, INFER, PREVIEW, QUERY, EXPORT, PREPARATION }

    public JdbcCredentialExecution {
        Objects.requireNonNull(context);
        Objects.requireNonNull(operation);
        Objects.requireNonNull(consumingTenantId);
        if ((queryVersionId == null) != (queryDigest == null)) throw new IllegalArgumentException("JDBC query proof is incomplete");
        if (queryDigest != null) {
            io.saasforge.dataexchange.domain.common.ExchangeContentDigest.requireLowercaseSha256(queryDigest, "queryDigest");
        }
        if (operation != Operation.PREPARATION && !context.tenantId().equals(consumingTenantId)) {
            throw new IllegalArgumentException("JDBC execution tenant mismatch");
        }
    }

    public static JdbcCredentialExecution session(SecurityContext context, Operation operation) {
        return new JdbcCredentialExecution(context, operation, null, null, null, false, null, null, null, context.tenantId());
    }

    public static JdbcCredentialExecution preview(SecurityContext context, Long versionId, String digest) {
        return new JdbcCredentialExecution(context, Operation.PREVIEW, versionId, digest, null, false,
                null, null, null, context.tenantId());
    }

    public static JdbcCredentialExecution prepare(SecurityContext context, NativeExecutionFence fence, Long consumingTenantId) {
        return new JdbcCredentialExecution(context, Operation.PREPARATION, null, null, null, false, null, null,
                Objects.requireNonNull(fence), consumingTenantId);
    }
}
