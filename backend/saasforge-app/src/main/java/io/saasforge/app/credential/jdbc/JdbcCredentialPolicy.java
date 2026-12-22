package io.saasforge.app.credential.jdbc;

import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.credential.core.model.CredentialAuthenticationScheme;
import io.saasforge.credential.core.model.CredentialConsumerPolicy;
import io.saasforge.credential.core.model.CredentialConsumerRef;
import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.credential.core.model.CredentialTarget;
import io.saasforge.dataexchange.application.port.DataSourceConfigurationRevision;
import io.saasforge.dataexchange.application.port.JdbcManagedCredentialPort.Target;

public final class JdbcCredentialPolicy {
    public static final String TYPE = JdbcCredentialSlots.BATCH;
    public static final String PURPOSE = "DATABASE_CONNECTION";
    public static final CredentialAuthenticationScheme SCHEME = CredentialAuthenticationScheme.USERNAME_PASSWORD;

    private JdbcCredentialPolicy() { }

    public static CredentialScope owner(DataSourceConfigurationRevision revision) {
        return new CredentialScope(revision.metadataScope(), revision.appId(), revision.tenantId());
    }

    public static CredentialConsumerRef consumer(DataSourceConfigurationRevision revision) {
        return new CredentialConsumerRef(TYPE, revision.id());
    }

    public static CredentialConsumerPolicy policy(DataSourceConfigurationRevision revision, Target target) {
        String identity = Sha256Digests.framed("exchange-jdbc-target-v1", target.databaseType(), target.host(),
                Integer.toString(target.port()), target.database(), target.tlsIdentity());
        String configuration = Sha256Digests.framed("exchange-jdbc-policy-v1", identity,
                revision.dataSourceId().toString(), revision.dataSourceVersionId().toString(), revision.dataSourceVersionDigest(),
                revision.configurationIdentityDigest());
        return new CredentialConsumerPolicy(new CredentialTarget(CredentialTarget.Kind.JDBC, identity),
                revision.id(), configuration);
    }
}
