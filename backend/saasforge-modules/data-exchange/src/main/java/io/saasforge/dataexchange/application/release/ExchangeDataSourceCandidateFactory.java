package io.saasforge.dataexchange.application.release;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.dataexchange.application.port.SecretContext;
import io.saasforge.dataexchange.domain.common.ExchangeConfigSource;
import io.saasforge.dataexchange.domain.datasource.CredentialMode;
import io.saasforge.dataexchange.domain.datasource.ExchangeDataSource;
import io.saasforge.dataexchange.domain.datasource.ExchangeDataSourceVersion;
import io.saasforge.metadata.installation.NativeMetadataOwner;

import java.time.Instant;
import java.util.Objects;

/** Builds complete native content from separately authorized target configuration; it performs no publication. */
public final class ExchangeDataSourceCandidateFactory {
    public ExchangeDataSourceVersion createOnline(NativeMetadataOwner owner, ExchangeDataSource target, Long versionId,
            int versionNo, ExchangePortableContent.DataSource content, ExchangeDataSourceVersion targetConfiguration,
            SecretContext targetSecretContext, Long creator, Instant now) {
        Objects.requireNonNull(owner); Objects.requireNonNull(target); Objects.requireNonNull(content);
        Objects.requireNonNull(targetConfiguration); Objects.requireNonNull(targetSecretContext);
        if (!Objects.equals(owner.appId(), target.appId()) || owner.scope().equals(MetadataScope.GLOBAL) || owner.scope().equals(MetadataScope.APP) && target.scope() != MetadataScope.APP
                || owner.scope().equals(MetadataScope.TENANT) && (target.scope() != MetadataScope.TENANT
                    || !Objects.equals(owner.tenantId(), target.tenantId())))
            throw new IllegalArgumentException("EXCHANGE_INSTALLATION_BINDING_OWNER_INVALID");
        if (!content.parent().resourceCode().equals(target.dataSourceCode()))
            throw new IllegalArgumentException("EXCHANGE_INSTALLATION_RESOURCE_CODE_INVALID");
        if (content.source() != ExchangeConfigSource.ONLINE || targetConfiguration.source() == ExchangeConfigSource.CODE
                && targetConfiguration.dataSourceId().equals(target.dataSourceId()))
            throw new IllegalArgumentException("EXCHANGE_INSTALLATION_CODE_REQUIRES_REGISTERED_TARGET");
        if (!targetSecretContext.dataSourceId().equals(targetConfiguration.dataSourceId())
                || !targetSecretContext.versionId().equals(targetConfiguration.versionId())
                || !content.databaseType().equals(targetConfiguration.databaseType()))
            throw new IllegalArgumentException("EXCHANGE_INSTALLATION_CONFIGURATION_IDENTITY_INVALID");
        boolean current = targetConfiguration.isCurrentApplicationReference();
        return ExchangeDataSourceVersion.draft(versionId, target.dataSourceId(), versionNo, ExchangeConfigSource.ONLINE,
                content.databaseType(), current ? CredentialMode.CONFIG_REF : CredentialMode.MANAGED,
                current ? targetConfiguration.configRef() : null, null,
                targetConfiguration.connectionConfigJson(), content.resourcePolicyJson(), content.tenantIsolationMode(), creator, now);
    }
}
