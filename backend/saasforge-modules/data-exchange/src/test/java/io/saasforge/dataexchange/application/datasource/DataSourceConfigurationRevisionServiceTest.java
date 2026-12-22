package io.saasforge.dataexchange.application.datasource;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.dataexchange.adapter.crypto.AesGcmExchangeSecretCipher;
import io.saasforge.dataexchange.adapter.datasource.CurrentApplicationPostgresConnectionProperties;
import io.saasforge.dataexchange.adapter.datasource.jdbc.JdbcConnectionPropertiesResolver;
import io.saasforge.dataexchange.application.common.ExchangePermissionCodes;
import io.saasforge.dataexchange.application.port.DataSourceConfigurationRevision;
import io.saasforge.dataexchange.application.port.DataSourceConfigurationRevisionRepository;
import io.saasforge.dataexchange.application.port.SecretContext;
import io.saasforge.dataexchange.config.DataExchangeProperties;
import io.saasforge.dataexchange.domain.common.ExchangeConfigSource;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.dataexchange.domain.datasource.CredentialMode;
import io.saasforge.dataexchange.domain.datasource.ExchangeDataSource;
import io.saasforge.dataexchange.domain.datasource.ExchangeDataSourceVersion;
import io.saasforge.dataexchange.domain.datasource.TenantIsolationMode;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class DataSourceConfigurationRevisionServiceTest {

    private static final Instant NOW = Instant.parse("2026-09-22T05:00:00Z");

    private DataExchangeProperties properties;
    private AesGcmExchangeSecretCipher cipher;
    private InMemoryRevisionRepository revisions;
    private DataSourceConfigurationRevisionService service;
    private JdbcConnectionPropertiesResolver resolver;
    private CurrentApplicationPostgresConnectionProperties current;
    private io.saasforge.dataexchange.application.port.ExchangeDataSourceRepository dataSources;
    private io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort ownership;

    @BeforeEach
    void setUp() {
        properties = new DataExchangeProperties();
        properties.getSources().put("reporting-main", source("original"));
        current = mock(CurrentApplicationPostgresConnectionProperties.class);
        byte[] key = new byte[32];
        Arrays.fill(key, (byte) 17);
        cipher = new AesGcmExchangeSecretCipher(Map.of("key-1", key), "key-1", new SecureRandom());
        Arrays.fill(key, (byte) 0);
        revisions = new InMemoryRevisionRepository();
        dataSources = mock(io.saasforge.dataexchange.application.port.ExchangeDataSourceRepository.class);
        resolver = new JdbcConnectionPropertiesResolver(
                new tools.jackson.databind.json.JsonMapper(), properties, cipher, current
        );
        ownership = mock(io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort.class);
        when(ownership.requireAllowed(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.anyString())).thenAnswer(call -> {
                    var owner = call.<io.saasforge.metadata.installation.NativeMetadataOwner>getArgument(1);
                    return new io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort.Authorization(
                            owner, owner.tenantId() == null ? null : "tenant-" + owner.tenantId(), true);
                });
        service = new DataSourceConfigurationRevisionService(
                dataSources, revisions, resolver, Clock.fixed(NOW, ZoneOffset.UTC)
        , ownership);
    }

    @AfterEach
    void tearDown() {
        cipher.close();
        properties.close();
    }

    @Test
    void publishedPreparationReusesTheActualFrozenRevisionAndNeverRecapturesOverItsRevocation() {
        var version = published("saasforge.data-exchange.sources.reporting-main", 201L);
        stubVisible(version);
        when(dataSources.findVersionForManagement(11L, 7L, version.versionId())).thenReturn(Optional.of(version));
        var owner = new io.saasforge.metadata.installation.NativeMetadataOwner(io.saasforge.metadata.MetadataScope.TENANT, 11L, 7L);
        var first = service.preparePublishedConfiguration(otherOperationContext(), owner, version.versionId());
        assertThat(service.preparePublishedConfiguration(otherOperationContext(), owner, version.versionId())).isEqualTo(first);
        assertThat(revisions.values).hasSize(1);
        revisions.revoke(11L, first.id(), NOW.plusSeconds(1));
        assertThatThrownBy(() -> service.preparePublishedConfiguration(otherOperationContext(), owner, version.versionId()))
                .hasMessage("DATA_SOURCE_CONFIG_REVISION_REVOKED");
        assertThat(revisions.values).hasSize(1);
    }

    @Test
    void anAppSourceGrantIsCheckedAgainstTheChosenConsumerTenantRatherThanTheOperatorTenant() {
        var version = published("saasforge.data-exchange.sources.reporting-main", 210L);
        var source = ExchangeDataSource.create(101L, 11L, "reporting", MetadataScope.APP, null, NOW.minusSeconds(10));
        when(dataSources.findForAcquisition(11L, 101L)).thenReturn(Optional.of(source));
        when(dataSources.findVersion(11L, 7L, version.versionId())).thenReturn(Optional.of(version));
        when(dataSources.findAppSharedVersion(11L, version.versionId())).thenReturn(Optional.of(version));
        when(dataSources.hasActiveGrant(11L, 101L, 7L)).thenReturn(true);
        var revisionId = service.capture(context(11L), version.versionId());
        var owner = new io.saasforge.metadata.installation.NativeMetadataOwner(io.saasforge.metadata.MetadataScope.APP, 11L, null);
        var original = otherOperationContext();
        assertThat(service.verifyInstallationBinding(original, owner, revisionId, version.versionId(), 7L).id()).isEqualTo(revisionId);
        assertThat(original.tenantId()).isEqualTo(8L);
        assertThatThrownBy(() -> service.verifyInstallationBinding(original, owner, revisionId, version.versionId(), 8L))
                .hasMessage("DATA_SOURCE_CONFIG_SOURCE_NOT_VISIBLE");
        org.mockito.Mockito.verify(ownership, org.mockito.Mockito.atLeastOnce()).requireAllowed(
                org.mockito.ArgumentMatchers.same(original), org.mockito.ArgumentMatchers.eq(owner),
                org.mockito.ArgumentMatchers.eq(ExchangePermissionCodes.DATA_SOURCE_UPDATE));
    }

    @Test
    void installationBindingUsesTheAuthorizedResourceTenantAndRetainsTheOriginalCaller() {
        ExchangeDataSourceVersion version = published("saasforge.data-exchange.sources.reporting-main", 201L);
        stubVisible(version);
        Long revisionId = service.capture(context(11L), version.versionId());
        var original = context(11L);
        var otherOperation = new SecurityContext(new TenantContext(8L, "operator-tenant", "INTERNAL", "Operator", 1),
                original.appContext(), original.actor(), original.roleCodes(), original.permissionCodes(), original.dataScopes(), original.traceId());
        var owner = new io.saasforge.metadata.installation.NativeMetadataOwner(io.saasforge.metadata.MetadataScope.TENANT, 11L, 7L);
        service.verifyInstallationBinding(otherOperation, owner, revisionId, version.versionId(), 7L);
        assertThat(otherOperation.tenantId()).isEqualTo(8L);
        assertThatThrownBy(() -> service.verifyBound(otherOperation, revisionId, version.versionId()))
                .hasMessage("DATA_SOURCE_CONFIG_VERSION_NOT_VISIBLE");
        assertThatThrownBy(() -> service.verifyInstallationBinding(otherOperation,
                new io.saasforge.metadata.installation.NativeMetadataOwner(io.saasforge.metadata.MetadataScope.APP, 11L, null), revisionId, version.versionId(), 7L))
                .hasMessage("DATA_SOURCE_CONFIG_VERSION_NOT_VISIBLE");
    }

    @Test
    void preparesAndStoresSealedConfigurationForAnExplicitOtherOwnerWithoutRuntimeAdmission() {
        var original = otherOperationContext();
        var owner = new io.saasforge.metadata.installation.NativeMetadataOwner(io.saasforge.metadata.MetadataScope.TENANT, 11L, 7L);
        var source = ExchangeDataSource.create(101L, 11L, "reporting", MetadataScope.TENANT, 7L, NOW.minusSeconds(10))
                .disable(NOW.minusSeconds(9));
        var draft = ExchangeDataSourceVersion.draft(211L, 101L, 11, ExchangeConfigSource.ONLINE, "POSTGRESQL",
                CredentialMode.CONFIG_REF, "saasforge.data-exchange.sources.reporting-main", "{}", "{}",
                TenantIsolationMode.DATABASE_POLICY, 31L, NOW.minusSeconds(2));
        when(dataSources.findForAcquisition(11L, 101L)).thenReturn(Optional.of(source));
        var revision = service.prepareInstallationConfiguration(original, owner, draft);
        assertThat(revisions.find(11L, revision.id())).isEmpty();
        assertThat(revision.tenantId()).isEqualTo(7L);
        assertThat(revision.createdBy()).isEqualTo(original.actor().actorId());
        assertThat(original.tenantId()).isEqualTo(8L);
        var sealed = draft.seal();
        when(dataSources.findVersion(11L, 7L, sealed.versionId())).thenReturn(Optional.of(sealed));
        org.springframework.transaction.support.TransactionSynchronizationManager.setActualTransactionActive(true);
        try {
            service.storeInstallationConfiguration(original, owner, revision);
            service.lockCandidateInstallationBinding(original, owner, revision.id(), sealed.versionId(), sealed.contentDigest());
        } finally {
            org.springframework.transaction.support.TransactionSynchronizationManager.setActualTransactionActive(false);
        }
        service.verifyCandidateInstallationBinding(original, owner, revision.id(), sealed.versionId(), sealed.contentDigest());
        assertThatThrownBy(() -> service.verifyBound(context(11L), revision.id(), sealed.versionId()))
                .hasMessage("DATA_SOURCE_CONFIG_VERSION_NOT_EXECUTABLE");
        assertThatThrownBy(() -> service.verifyCandidateInstallationBinding(original, owner, revision.id(), sealed.versionId(), "a".repeat(64)))
                .hasMessage("DATA_SOURCE_CONFIG_REVISION_SCOPE_MISMATCH");
        assertThatThrownBy(() -> service.verifyCandidateInstallationBinding(original,
                new io.saasforge.metadata.installation.NativeMetadataOwner(io.saasforge.metadata.MetadataScope.TENANT, 11L, 8L),
                revision.id(), sealed.versionId(), sealed.contentDigest())).hasMessageContaining("NOT_VISIBLE");
        org.mockito.Mockito.verify(ownership, org.mockito.Mockito.atLeastOnce()).requireAllowed(
                org.mockito.ArgumentMatchers.same(original), org.mockito.ArgumentMatchers.eq(owner),
                org.mockito.ArgumentMatchers.eq(ExchangePermissionCodes.DATA_SOURCE_UPDATE));
    }

    @Test
    void rejectsCandidatePreparationInsideTransactionsAndRejectsNonCandidateOrigins() {
        var owner = new io.saasforge.metadata.installation.NativeMetadataOwner(io.saasforge.metadata.MetadataScope.TENANT, 11L, 7L);
        var version = published("saasforge.data-exchange.sources.reporting-main", 212L);
        stubVisible(version);
        assertThatThrownBy(() -> service.prepareInstallationConfiguration(context(11L), owner, version))
                .hasMessage("DATA_SOURCE_CONFIG_CANDIDATE_INVALID");
        org.springframework.transaction.support.TransactionSynchronizationManager.setActualTransactionActive(true);
        try {
            assertThatThrownBy(() -> service.prepareInstallationConfiguration(context(11L), owner, version))
                    .hasMessage("DATA_SOURCE_CONFIG_EXTERNAL_CHECK_IN_TRANSACTION");
        } finally {
            org.springframework.transaction.support.TransactionSynchronizationManager.setActualTransactionActive(false);
        }
    }

    private static SecurityContext otherOperationContext() {
        var original = context(11L);
        return new SecurityContext(new TenantContext(8L, "operator-tenant", "INTERNAL", "Operator", 1L),
                original.appContext(), original.actor(), original.roleCodes(), original.permissionCodes(), original.dataScopes(), original.traceId());
    }

    @Test
    void namedSnapshotVerificationChecksCurrentHardLimitsAndEncryptedIdentity() {
        var version = published("saasforge.data-exchange.sources.reporting-main", 207L);
        stubVisible(version);
        Long revisionId = service.capture(context(11L), version.versionId());
        var revision = revisions.find(11L, revisionId).orElseThrow();

        properties.getLimits().setMaxPoolSize(1);
        assertThatThrownBy(() -> service.verify(context(11L), revisionId))
                .hasMessage("DATA_SOURCE_CONFIG_REVISION_LIMIT_EXCEEDED");
        properties.getLimits().setMaxPoolSize(10);

        var wrongContext = new SecretContext(101L, 208L, io.saasforge.metadata.MetadataOwner.tenant(11L, 7L));
        try (var plaintext = new io.saasforge.dataexchange.application.port.SecretPlaintext(
                "config-user", "changed".toCharArray(), Map.of())) {
            revisions.save(new DataSourceConfigurationRevision(revision.id(), revision.appId(), revision.dataSourceId(),
                    revision.dataSourceVersionId(), revision.dataSourceVersionDigest(), revision.metadataScope(),
                    revision.tenantId(), revision.currentReference(), revision.connectionSnapshotJson(),
                    revision.configurationIdentityDigest(), cipher.encrypt(plaintext, wrongContext),
                    revision.createdBy(), revision.createdAt(), null));
        }
        assertThatThrownBy(() -> service.verify(context(11L), revisionId))
                .isInstanceOf(io.saasforge.dataexchange.application.port.ExchangeSecretCipherException.class);
    }

    @Test
    void rejectsConfigurationRevisionHashedFromUncanonicalFieldOrder() {
        ExchangeDataSourceVersion version = published("saasforge.data-exchange.sources.reporting-main", 201L);
        stubVisible(version);
        Long revisionId = service.capture(context(11L), version.versionId());
        DataSourceConfigurationRevision revision = revisions.find(11L, revisionId).orElseThrow();
        String snapshot = "{\"jdbcUrl\":\"jdbc:postgresql://localhost:5432/original?sslmode=disable\","
                + "\"maxPoolSize\":10,\"connectionTimeoutMillis\":30000,\"statementTimeoutMillis\":30000,"
                + "\"lockTimeoutMillis\":5000,\"fetchSize\":1000}";
        DataSourceConfigurationRevision uncanonical = new DataSourceConfigurationRevision(
                revision.id(), revision.appId(), revision.dataSourceId(), revision.dataSourceVersionId(),
                revision.dataSourceVersionDigest(), revision.metadataScope(), revision.tenantId(), false,
                snapshot, io.saasforge.dataexchange.domain.common.ExchangeContentDigest.sha256(snapshot, "config-user"),
                revision.secret(), revision.createdBy(), revision.createdAt(), null
        );

        assertThatThrownBy(() -> resolver.resolveBound(version,
                new SecretContext(101L, 201L, io.saasforge.metadata.MetadataOwner.tenant(11L, 7L)), uncanonical))
                .isInstanceOf(DataSourceConfigurationRevisionException.class)
                .hasMessage("DATA_SOURCE_CONFIG_REVISION_INVALID");
    }

    @Test
    void capturesNamedReferenceAsTargetEncryptedSnapshotAndKeepsItAfterConfigChanges() {
        ExchangeDataSourceVersion version = published("saasforge.data-exchange.sources.reporting-main", 201L);
        stubVisible(version);

        Long revisionId = service.capture(context(11L), version.versionId());
        DataSourceConfigurationRevision revision = revisions.find(11L, revisionId).orElseThrow();
        properties.getSources().get("reporting-main").setDatabase("another_database");

        service.verify(context(11L), revisionId);
        assertThat(revision.connectionSnapshotJson()).contains("original").doesNotContain("another_database");
        assertThat(revision.connectionSnapshotJson()).doesNotContain("config-user", "config-password");
        assertThat(revision.secret().toString()).doesNotContain("config-password");
        assertThat(revision.currentReference()).isFalse();
    }

    @Test
    void oldRevisionSurvivesKeyRotationButAadAndHardLimitChangesFailClosed() {
        ExchangeDataSourceVersion version = published("saasforge.data-exchange.sources.reporting-main", 204L);
        stubVisible(version);
        Long revisionId = service.capture(context(11L), version.versionId());
        DataSourceConfigurationRevision revision = revisions.find(11L, revisionId).orElseThrow();
        SecretContext secretContext = new SecretContext(101L, 204L, io.saasforge.metadata.MetadataOwner.tenant(11L, 7L));

        byte[] oldKey = new byte[32];
        byte[] newKey = new byte[32];
        Arrays.fill(oldKey, (byte) 17);
        Arrays.fill(newKey, (byte) 19);
        try (AesGcmExchangeSecretCipher rotated = new AesGcmExchangeSecretCipher(
                Map.of("key-1", oldKey, "key-2", newKey), "key-2", new SecureRandom()
        )) {
            JdbcConnectionPropertiesResolver rotatedResolver = new JdbcConnectionPropertiesResolver(
                    new tools.jackson.databind.json.JsonMapper(), properties, rotated
            );
            try (var resolved = rotatedResolver.resolveBound(version, secretContext, revision)) {
                assertThat(resolved.username()).isEqualTo("config-user");
            }
        } finally {
            Arrays.fill(oldKey, (byte) 0);
            Arrays.fill(newKey, (byte) 0);
        }

        DataSourceConfigurationRevision wrongAad = new DataSourceConfigurationRevision(
                revision.id(), revision.appId(), revision.dataSourceId(), 205L,
                version.contentDigest(), revision.metadataScope(), revision.tenantId(),
                revision.currentReference(), revision.connectionSnapshotJson(),
                revision.configurationIdentityDigest(), revision.secret(), revision.createdBy(),
                revision.createdAt(), null
        );
        ExchangeDataSourceVersion otherVersion = published(
                "saasforge.data-exchange.sources.reporting-main", 205L
        );
        DataSourceConfigurationRevision matchingWrongVersion = new DataSourceConfigurationRevision(
                wrongAad.id(), wrongAad.appId(), wrongAad.dataSourceId(), wrongAad.dataSourceVersionId(),
                otherVersion.contentDigest(), wrongAad.metadataScope(), wrongAad.tenantId(),
                wrongAad.currentReference(), wrongAad.connectionSnapshotJson(),
                wrongAad.configurationIdentityDigest(), wrongAad.secret(), wrongAad.createdBy(),
                wrongAad.createdAt(), null
        );
        assertThatThrownBy(() -> resolver.resolveBound(
                otherVersion,
                new SecretContext(101L, 205L, io.saasforge.metadata.MetadataOwner.tenant(11L, 7L)),
                matchingWrongVersion
        )).isInstanceOf(io.saasforge.dataexchange.application.port.ExchangeSecretCipherException.class);

        properties.getLimits().setMaxPoolSize(1);
        assertThatThrownBy(() -> resolver.resolveBound(version, secretContext, revision))
                .isInstanceOf(DataSourceConfigurationRevisionException.class)
                .hasMessageContaining("LIMIT_EXCEEDED");
    }

    @Test
    void currentReferenceDetectsIdentityDriftInsteadOfFollowingIt() {
        when(current.jdbcUrl()).thenReturn("jdbc:postgresql://db.internal:5432/current_db");
        when(current.username()).thenReturn("app-user");
        when(current.passwordCopy()).thenAnswer(call -> "test-only-password".toCharArray());
        ExchangeDataSourceVersion version = published("saasforge.data-exchange.sources.current", 202L);
        stubVisible(version);
        Long revisionId = service.capture(context(11L), version.versionId());

        when(current.jdbcUrl()).thenReturn("jdbc:postgresql://db.internal:5432/changed_current");

        assertThatThrownBy(() -> service.verify(context(11L), revisionId))
                .isInstanceOf(DataSourceConfigurationRevisionException.class)
                .hasMessageContaining("DRIFT");
    }

    @Test
    void rejectsCrossAppAccessRevocationAndMissingMaintenancePermission() {
        ExchangeDataSourceVersion version = published("saasforge.data-exchange.sources.reporting-main", 203L);
        stubVisible(version);
        Long revisionId = service.capture(context(11L), version.versionId());

        assertThatThrownBy(() -> service.capture(context(12L), version.versionId()))
                .isInstanceOf(DataSourceConfigurationRevisionException.class)
                .hasMessageContaining("NOT_VISIBLE");
        assertThatThrownBy(() -> service.verify(context(12L), revisionId))
                .isInstanceOf(DataSourceConfigurationRevisionException.class);
        assertThatThrownBy(() -> service.capture(contextWithoutPermission(), version.versionId()))
                .isInstanceOf(DataSourceConfigurationRevisionException.class);

        assertThat(revisions.revoke(11L, revisionId, NOW.plusSeconds(1))).isTrue();
        assertThatThrownBy(() -> service.verify(context(11L), revisionId))
                .isInstanceOf(DataSourceConfigurationRevisionException.class)
                .hasMessageContaining("REVOKED");
    }

    @Test
    void boundRuntimeVerificationDoesNotRequireMaintenancePermissionButRemainsExact() {
        ExchangeDataSourceVersion version = published(
                "saasforge.data-exchange.sources.reporting-main", 206L
        );
        stubVisible(version);
        Long revisionId = service.capture(context(11L), version.versionId());

        service.verifyBound(contextWithoutPermission(), revisionId, version.versionId());
        assertThatThrownBy(() -> service.verifyBound(
                contextWithoutPermission(), revisionId, 999L
        )).isInstanceOf(DataSourceConfigurationRevisionException.class)
                .hasMessage("DATA_SOURCE_CONFIG_REVISION_SCOPE_MISMATCH");

        revisions.revoke(11L, revisionId, NOW.plusSeconds(1));
        assertThatThrownBy(() -> service.verifyBound(
                contextWithoutPermission(), revisionId, version.versionId()
        )).isInstanceOf(DataSourceConfigurationRevisionException.class)
                .hasMessage("DATA_SOURCE_CONFIG_REVISION_REVOKED");
    }

    private void stubVisible(ExchangeDataSourceVersion version) {
        ExchangeDataSource source = ExchangeDataSource.create(101L, 11L, "reporting", MetadataScope.TENANT, 7L, NOW.minusSeconds(10)).publish(version.versionId(), NOW.minusSeconds(5));
        when(dataSources.findVersion(11L, 7L, version.versionId())).thenReturn(Optional.of(version));
        when(dataSources.findForAcquisition(11L, 101L)).thenReturn(Optional.of(source));
    }

    private static DataExchangeProperties.Source source(String database) {
        DataExchangeProperties.Source source = new DataExchangeProperties.Source();
        source.setHost("localhost");
        source.setPort(5432);
        source.setDatabase(database);
        source.setSslMode("DISABLE");
        source.setUsername("config-user");
        source.setPassword("config-password".toCharArray());
        return source;
    }

    private static ExchangeDataSourceVersion published(String configRef, Long versionId) {
        ExchangeDataSourceVersion draft = ExchangeDataSourceVersion.draft(
                versionId, 101L, Math.toIntExact(versionId - 200), ExchangeConfigSource.ONLINE,
                "POSTGRESQL", CredentialMode.CONFIG_REF, configRef, "{}", "{}",
                TenantIsolationMode.DATABASE_POLICY, 31L, NOW.minusSeconds(4)
        );
        return draft.submit(32L, NOW.minusSeconds(3)).approve(33L, NOW.minusSeconds(2));
    }

    private static SecurityContext context(Long appId) {
        return new SecurityContext(
                new TenantContext(7L, "tenant-7", "INTERNAL", "Tenant 7", 1L),
                new AppContext(appId, "app-" + appId, "App " + appId, 1L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 31L, "operator", "INTERNAL"),
                Set.of("platform-admin"), Set.of(ExchangePermissionCodes.DATA_SOURCE_UPDATE),
                List.of(), "trace-revision"
        );
    }

    private static SecurityContext contextWithoutPermission() {
        return new SecurityContext(
                new TenantContext(7L, "tenant-7", "INTERNAL", "Tenant 7", 1L),
                new AppContext(11L, "app-11", "App 11", 1L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 31L, "operator", "INTERNAL"),
                Set.of(), Set.of(), List.of(), "trace-revision"
        );
    }

    private static final class InMemoryRevisionRepository implements DataSourceConfigurationRevisionRepository {

        private final Map<String, DataSourceConfigurationRevision> values = new ConcurrentHashMap<>();

        @Override
        public Optional<DataSourceConfigurationRevision> findLatestOwned(
                io.saasforge.metadata.installation.NativeMetadataOwner owner, Long versionId) {
            return values.values().stream().filter(value -> value.appId().equals(owner.appId())
                    && java.util.Objects.equals(value.tenantId(), owner.tenantId()) && value.dataSourceVersionId().equals(versionId))
                    .max(java.util.Comparator.comparing(DataSourceConfigurationRevision::createdAt).thenComparing(DataSourceConfigurationRevision::id));
        }

        @Override
        public void save(DataSourceConfigurationRevision revision) {
            values.put(key(revision.appId(), revision.id()), revision);
        }

        @Override
        public Optional<DataSourceConfigurationRevision> find(Long appId, Long revisionId) {
            return Optional.ofNullable(values.get(key(appId, revisionId)));
        }

        @Override
        public Optional<DataSourceConfigurationRevision> lock(Long appId,Long operationTenantId,Long revisionId) {
            return find(appId,revisionId);
        }

        @Override
        public Optional<DataSourceConfigurationRevision> lockOwned(
                io.saasforge.metadata.installation.NativeMetadataOwner owner, Long revisionId) {
            return find(owner.appId(), revisionId).filter(value -> java.util.Objects.equals(value.tenantId(), owner.tenantId()));
        }

        @Override
        public boolean revoke(Long appId, Long revisionId, Instant revokedAt) {
            String key = key(appId, revisionId);
            return values.computeIfPresent(key, (ignored, revision) -> revision.revoke(revokedAt)) != null;
        }

        private static String key(Long appId, Long id) {
            return appId + ":" + id;
        }
    }
}
