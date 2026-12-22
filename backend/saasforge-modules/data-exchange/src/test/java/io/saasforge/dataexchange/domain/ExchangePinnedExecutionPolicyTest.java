package io.saasforge.dataexchange.domain;

import io.saasforge.dataexchange.domain.common.ExchangeArchiveReason;
import io.saasforge.dataexchange.domain.common.ExchangeConfigSource;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.dataexchange.domain.datasource.CredentialMode;
import io.saasforge.dataexchange.domain.datasource.ExchangeDataSource;
import io.saasforge.dataexchange.domain.datasource.ExchangeDataSourceVersion;
import io.saasforge.dataexchange.domain.datasource.TenantIsolationMode;
import io.saasforge.dataexchange.domain.query.ExchangeQuery;
import io.saasforge.dataexchange.domain.query.ExchangeQueryVersion;
import io.saasforge.dataexchange.domain.query.QueryDataScope;
import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ExchangePinnedExecutionPolicyTest {

    private static final Instant CREATED_AT = Instant.parse("2026-08-10T00:00:00Z");

    @Test
    void retirementPreservesPinnedExecutionButSecurityRevocationCannotBeRelaxed() {
        ExchangeQueryVersion published = publishedQueryVersion();

        ExchangeQueryVersion retired = published.archive(
                ExchangeArchiveReason.RETIRED,
                7L,
                CREATED_AT.plusSeconds(3)
        );

        assertThat(retired.pinnedExecutionAllowed()).isTrue();
        assertThat(retired.isExecutableWhenPinned()).isTrue();

        ExchangeQueryVersion revoked = retired.securityRevoke(8L, CREATED_AT.plusSeconds(4));

        assertThat(revoked.archiveReason()).isEqualTo(ExchangeArchiveReason.SECURITY_REVOKED);
        assertThat(revoked.pinnedExecutionAllowed()).isFalse();
        assertThat(revoked.isExecutableWhenPinned()).isFalse();
        assertThatThrownBy(() -> revoked.archive(
                ExchangeArchiveReason.RETIRED,
                9L,
                CREATED_AT.plusSeconds(5)
        )).hasMessage("security-revoked execution policy cannot be relaxed");
    }

    @Test
    void securityRevocationTightensADataSourceVersionThatWasPreviouslyRetired() {
        ExchangeDataSourceVersion retired = publishedDataSourceVersion().archive(
                ExchangeArchiveReason.RETIRED,
                7L,
                CREATED_AT.plusSeconds(3)
        );

        ExchangeDataSourceVersion revoked = retired.securityRevoke(8L, CREATED_AT.plusSeconds(4));

        assertThat(revoked.archiveReason()).isEqualTo(ExchangeArchiveReason.SECURITY_REVOKED);
        assertThat(revoked.pinnedExecutionAllowed()).isFalse();
        assertThat(revoked.isExecutableWhenPinned()).isFalse();
    }

    @Test
    void stableResourcesAdvanceStateVersionForPublishAndEnablementChanges() {
        ExchangeQuery query = ExchangeQuery.create(21L, 11L, "record-export", MetadataScope.TENANT, 31L, CREATED_AT);
        ExchangeDataSource dataSource = ExchangeDataSource.create(22L, 11L, "reporting", MetadataScope.TENANT, 31L, CREATED_AT);

        assertThat(query.stateVersion()).isZero();
        assertThat(query.publish(101L, CREATED_AT.plusSeconds(1)).stateVersion()).isEqualTo(1L);
        assertThat(query.disable(CREATED_AT.plusSeconds(1)).stateVersion()).isEqualTo(1L);
        assertThat(dataSource.stateVersion()).isZero();
        assertThat(dataSource.publish(102L, CREATED_AT.plusSeconds(1)).stateVersion()).isEqualTo(1L);
        assertThat(dataSource.disable(CREATED_AT.plusSeconds(1)).stateVersion()).isEqualTo(1L);
    }

    @Test
    void rejectedVersionsCannotBecomeExecutableArchivedHistory() {
        ExchangeQueryVersion rejected = ExchangeQueryVersion.draft(103L, 21L, 1, ExchangeConfigSource.ONLINE, "select record_no from record where tenant_id = :__tenantId", QueryDataScope.TENANT, 22L, 102L, publishedDataSourceVersion().contentDigest(), new io.saasforge.dataexchange.domain.query.QuerySecurityScopeContract("test:records", 1, io.saasforge.dataexchange.domain.query.QueryScopeEnforcementMode.SQL_GUARD, java.util.Set.of(io.saasforge.security.DataScopeType.ALL), java.util.List.of("public.records"), "a".repeat(64), java.util.Set.of(), "first-phase-v1", null), "{\"type\":\"object\"}", "[]", 100, 30, 5L, CREATED_AT).submit(6L, CREATED_AT.plusSeconds(1)).reject(7L, CREATED_AT.plusSeconds(2));

        assertThatThrownBy(() -> rejected.archive(ExchangeArchiveReason.SUPERSEDED, 8L, CREATED_AT.plusSeconds(3)))
                .isInstanceOf(IllegalStateException.class);

        ExchangeDataSourceVersion rejectedDataSource = ExchangeDataSourceVersion.draft(
                104L, 22L, 1, ExchangeConfigSource.ONLINE, "POSTGRESQL", CredentialMode.CONFIG_REF,
                "reporting-ref", "{\"database\":\"reporting\",\"host\":\"db.internal\",\"port\":5432}",
                "{}", TenantIsolationMode.SQL_GUARD, 5L, CREATED_AT
        ).submit(6L, CREATED_AT.plusSeconds(1)).reject(7L, CREATED_AT.plusSeconds(2));

        assertThatThrownBy(() -> rejectedDataSource.archive(
                ExchangeArchiveReason.SUPERSEDED, 8L, CREATED_AT.plusSeconds(3)
        )).isInstanceOf(IllegalStateException.class);
    }

    private static ExchangeQueryVersion publishedQueryVersion() {
        return ExchangeQueryVersion.draft(101L, 21L, 1, ExchangeConfigSource.ONLINE, "select record_no from record where tenant_id = :__tenantId", QueryDataScope.TENANT, 22L, 102L, publishedDataSourceVersion().contentDigest(), new io.saasforge.dataexchange.domain.query.QuerySecurityScopeContract("test:records", 1, io.saasforge.dataexchange.domain.query.QueryScopeEnforcementMode.SQL_GUARD, java.util.Set.of(io.saasforge.security.DataScopeType.ALL), java.util.List.of("public.records"), "a".repeat(64), java.util.Set.of(), "first-phase-v1", null), "{\"type\":\"object\"}", "[{\"name\":\"record_no\",\"type\":\"string\"}]", 100, 30, 5L, CREATED_AT).submit(6L, CREATED_AT.plusSeconds(1)).approve(7L, CREATED_AT.plusSeconds(2));
    }

    private static ExchangeDataSourceVersion publishedDataSourceVersion() {
        return ExchangeDataSourceVersion.draft(
                102L,
                22L,
                1,
                ExchangeConfigSource.ONLINE,
                "POSTGRESQL",
                CredentialMode.CONFIG_REF,
                "reporting-ref",
                "{}",
                "{\"tables\":[\"record\"]}",
                TenantIsolationMode.SQL_GUARD,
                5L,
                CREATED_AT
        ).submit(6L, CREATED_AT.plusSeconds(1)).approve(7L, CREATED_AT.plusSeconds(2));
    }
}
