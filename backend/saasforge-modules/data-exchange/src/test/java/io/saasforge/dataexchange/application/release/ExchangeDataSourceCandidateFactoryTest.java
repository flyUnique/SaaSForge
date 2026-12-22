package io.saasforge.dataexchange.application.release;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.dataexchange.application.port.SecretContext;
import io.saasforge.dataexchange.domain.common.ExchangeConfigSource;
import io.saasforge.dataexchange.domain.common.ExchangeVersionStatus;
import io.saasforge.dataexchange.domain.datasource.CredentialMode;
import io.saasforge.dataexchange.domain.datasource.EncryptedCredentialEnvelope;
import io.saasforge.dataexchange.domain.datasource.ExchangeDataSource;
import io.saasforge.dataexchange.domain.datasource.ExchangeDataSourceVersion;
import io.saasforge.dataexchange.domain.datasource.TenantIsolationMode;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ExchangeDataSourceCandidateFactoryTest {
    private static final Instant NOW = Instant.parse("2026-10-04T08:40:00Z");

    @Test
    void externalCandidateKeepsPolicyAndCoordinatesWithoutCopyingHistoricalMaterial() {
        var donorContext = new SecretContext(101L, 201L, io.saasforge.metadata.MetadataOwner.app(11L));
        var donor = ExchangeDataSourceVersion.draft(201L, 101L, 1, ExchangeConfigSource.ONLINE, "POSTGRESQL",
                CredentialMode.ENCRYPTED_DB, null, new EncryptedCredentialEnvelope("historical-ciphertext", "historical-iv", "test"),
                "{\"host\":\"target.internal\",\"port\":5432,\"database\":\"target\",\"sslMode\":\"REQUIRE\"}", "{}",
                TenantIsolationMode.TENANT_DEDICATED, 31L, NOW).submit(32L, NOW).approve(33L, NOW);
        var target = ExchangeDataSource.create(102L, 11L, "SOURCE", MetadataScope.TENANT, 8L, NOW).disable(NOW);
        var content = new ExchangePortableContent.DataSource(new ExchangePortableContent.Parent("SOURCE", true), 5,
                ExchangeConfigSource.ONLINE, "POSTGRESQL", TenantIsolationMode.DATABASE_POLICY,
                "{\"maxPoolSize\":4,\"statementTimeout\":7000,\"lockTimeout\":2000,\"fetchSize\":83,\"connectionTimeout\":5000}");
        var draft = new ExchangeDataSourceCandidateFactory().createOnline(new NativeMetadataOwner(MetadataScope.TENANT, 11L, 8L),
                target, 202L, 2, content, donor, donorContext, 41L, NOW);
        assertThat(draft.status()).isEqualTo(ExchangeVersionStatus.DRAFT);
        assertThat(draft.resourcePolicyJson()).isEqualTo(content.resourcePolicyJson());
        assertThat(draft.tenantIsolationMode()).isEqualTo(content.tenantIsolationMode());
        assertThat(draft.connectionConfigJson()).isEqualTo(donor.connectionConfigJson());
        assertThat(draft.audit().createdBy()).isEqualTo(41L);
        assertThat(draft.credentialMode()).isEqualTo(CredentialMode.MANAGED);
        assertThat(draft.credentialEnvelope()).isNull();
        assertThat(draft.configRef()).isNull();
        assertThat(target.currentPublishedVersionId()).isNull();
    }

    @Test
    void preservesMainDatabaseReferenceAndRejectsOwnerCodeOrDonorIdentityMismatch() {
        var factory = new ExchangeDataSourceCandidateFactory();
        var target = ExchangeDataSource.create(101L, 11L, "SOURCE", MetadataScope.APP, null, NOW);
        var donor = ExchangeDataSourceVersion.draft(201L, 101L, 1, ExchangeConfigSource.ONLINE, "POSTGRESQL", CredentialMode.CONFIG_REF,
                "saasforge.data-exchange.sources.current", "{}", "{}", TenantIsolationMode.DATABASE_POLICY, 31L, NOW);
        var context = new SecretContext(101L, 201L, io.saasforge.metadata.MetadataOwner.app(11L));
        var content = new ExchangePortableContent.DataSource(new ExchangePortableContent.Parent("SOURCE", false), 5,
                ExchangeConfigSource.ONLINE, "POSTGRESQL", TenantIsolationMode.TENANT_DEDICATED, "{}");
        var owner = new NativeMetadataOwner(MetadataScope.APP, 11L, null);
        assertThat(factory.createOnline(owner, target, 202L, 2, content, donor, context, 41L, NOW).configRef())
                .isEqualTo(donor.configRef());
        assertThatThrownBy(() -> factory.createOnline(new NativeMetadataOwner(MetadataScope.TENANT, 11L, 7L), target, 202L, 2, content, donor, context, 41L, NOW))
                .hasMessage("EXCHANGE_INSTALLATION_BINDING_OWNER_INVALID");
        assertThatThrownBy(() -> factory.createOnline(owner, target, 202L, 2, content, donor,
                new SecretContext(101L, 299L, io.saasforge.metadata.MetadataOwner.app(11L)), 41L, NOW))
                .hasMessage("EXCHANGE_INSTALLATION_CONFIGURATION_IDENTITY_INVALID");
        var code = new ExchangePortableContent.DataSource(content.parent(), 5, ExchangeConfigSource.CODE,
                content.databaseType(), content.tenantIsolationMode(), content.resourcePolicyJson());
        assertThatThrownBy(() -> factory.createOnline(owner, target, 202L, 2, code, donor, context, 41L, NOW))
                .hasMessage("EXCHANGE_INSTALLATION_CODE_REQUIRES_REGISTERED_TARGET");
    }
}
