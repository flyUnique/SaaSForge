package io.saasforge.dataexchange.application.query;

import io.saasforge.dataexchange.domain.common.ExchangeArchiveReason;
import io.saasforge.dataexchange.domain.common.ExchangeVersionStatus;
import io.saasforge.metadata.MetadataScope;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PublishedQueryExecutionStampTest {

    @Test
    void rejectsGlobalResourceOwnershipEvenWhenDataSourceGrantIsValid() {
        assertThatThrownBy(() -> scoped(MetadataScope.GLOBAL, null, MetadataScope.APP, null, 301L, 4L))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void acceptsPublishedAndEveryDomainArchivedExecutionPolicyForBothResources() {
        assertThatCode(() -> stamp(
                ExchangeVersionStatus.PUBLISHED, null, true,
                ExchangeVersionStatus.PUBLISHED, null, true
        )).doesNotThrowAnyException();

        for (ExchangeArchiveReason queryReason : ExchangeArchiveReason.values()) {
            for (ExchangeArchiveReason dataSourceReason : ExchangeArchiveReason.values()) {
                assertThatCode(() -> stamp(
                        ExchangeVersionStatus.ARCHIVED,
                        queryReason,
                        queryReason.pinnedExecutionAllowed(),
                        ExchangeVersionStatus.ARCHIVED,
                        dataSourceReason,
                        dataSourceReason.pinnedExecutionAllowed()
                )).doesNotThrowAnyException();
            }
        }
    }

    @Test
    void rejectsEveryInvalidQueryExecutionPolicyCombination() {
        assertInvalidQuery(ExchangeVersionStatus.PUBLISHED, ExchangeArchiveReason.RETIRED, true);
        assertInvalidQuery(ExchangeVersionStatus.PUBLISHED, null, false);
        assertInvalidQuery(ExchangeVersionStatus.ARCHIVED, null, true);
        assertInvalidQuery(ExchangeVersionStatus.ARCHIVED, ExchangeArchiveReason.RETIRED, false);
        assertInvalidQuery(ExchangeVersionStatus.ARCHIVED, ExchangeArchiveReason.SECURITY_REVOKED, true);
        assertInvalidQuery(ExchangeVersionStatus.DRAFT, null, true);
        assertInvalidQuery(ExchangeVersionStatus.PENDING_REVIEW, null, true);
        assertInvalidQuery(ExchangeVersionStatus.REJECTED, null, true);
    }

    @Test
    void rejectsEveryInvalidDataSourceExecutionPolicyCombination() {
        assertInvalidDataSource(ExchangeVersionStatus.PUBLISHED, ExchangeArchiveReason.RETIRED, true);
        assertInvalidDataSource(ExchangeVersionStatus.PUBLISHED, null, false);
        assertInvalidDataSource(ExchangeVersionStatus.ARCHIVED, null, true);
        assertInvalidDataSource(ExchangeVersionStatus.ARCHIVED, ExchangeArchiveReason.RETIRED, false);
        assertInvalidDataSource(ExchangeVersionStatus.ARCHIVED, ExchangeArchiveReason.SECURITY_REVOKED, true);
        assertInvalidDataSource(ExchangeVersionStatus.DRAFT, null, true);
        assertInvalidDataSource(ExchangeVersionStatus.PENDING_REVIEW, null, true);
        assertInvalidDataSource(ExchangeVersionStatus.REJECTED, null, true);
    }

    @Test void tenantOwnershipHasNoGrantSentinelsAndIsPartOfTheDigest() {
        var own=scoped(MetadataScope.TENANT,41L,MetadataScope.TENANT,41L,null,null);
        org.assertj.core.api.Assertions.assertThat(own.grantId()).isNull();org.assertj.core.api.Assertions.assertThat(own.grantVersion()).isNull();
        var granted=scoped(MetadataScope.TENANT,41L,MetadataScope.APP,null,301L,4L);
        org.assertj.core.api.Assertions.assertThat(own.digest()).isNotEqualTo(granted.digest());
        org.assertj.core.api.Assertions.assertThat(own.queryOwnerTenantId()).isEqualTo(41L);
        org.assertj.core.api.Assertions.assertThat(own.dataSourceOwnerTenantId()).isEqualTo(41L);
    }
    @Test void rejectsOwnerDriftAndInventedTenantGrants() {
        assertThatThrownBy(()->scoped(MetadataScope.TENANT,42L,MetadataScope.TENANT,41L,null,null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(()->scoped(MetadataScope.APP,41L,MetadataScope.APP,null,301L,4L)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(()->scoped(MetadataScope.TENANT,41L,MetadataScope.TENANT,41L,301L,0L)).hasMessage("tenant owned data source must not have grant facts");
        assertThatThrownBy(()->scoped(MetadataScope.TENANT,41L,MetadataScope.TENANT,41L,null,0L)).hasMessage("tenant owned data source must not have grant facts");
        assertThatThrownBy(()->scoped(MetadataScope.APP,null,MetadataScope.TENANT,41L,null,null)).hasMessage("App shared query cannot use a tenant private data source");
        assertThatThrownBy(()->scoped(MetadataScope.TENANT,41L,MetadataScope.APP,null,null,null)).isInstanceOf(NullPointerException.class);
    }
    private static PublishedQueryExecutionStamp scoped(MetadataScope queryScope,Long queryOwner,MetadataScope sourceScope,Long sourceOwner,Long grant,Long grantVersion) {
        return PublishedQueryExecutionStamp.create(2L,41L,101L,111L,"a".repeat(64),3L,ExchangeVersionStatus.PUBLISHED,null,true,
                201L,211L,"b".repeat(64),2L,ExchangeVersionStatus.PUBLISHED,null,true,queryScope,queryOwner,sourceScope,sourceOwner,
                grant,grantVersion,"c".repeat(64),"d".repeat(64));
    }

    private static void assertInvalidQuery(
            ExchangeVersionStatus status,
            ExchangeArchiveReason reason,
            boolean pinnedExecutionAllowed
    ) {
        assertThatThrownBy(() -> stamp(
                status, reason, pinnedExecutionAllowed,
                ExchangeVersionStatus.PUBLISHED, null, true
        )).isInstanceOf(IllegalArgumentException.class)
                .hasMessage("query execution policy is invalid");
    }

    private static void assertInvalidDataSource(
            ExchangeVersionStatus status,
            ExchangeArchiveReason reason,
            boolean pinnedExecutionAllowed
    ) {
        assertThatThrownBy(() -> stamp(
                ExchangeVersionStatus.PUBLISHED, null, true,
                status, reason, pinnedExecutionAllowed
        )).isInstanceOf(IllegalArgumentException.class)
                .hasMessage("dataSource execution policy is invalid");
    }

    private static PublishedQueryExecutionStamp stamp(
            ExchangeVersionStatus queryStatus,
            ExchangeArchiveReason queryReason,
            boolean queryPinned,
            ExchangeVersionStatus dataSourceStatus,
            ExchangeArchiveReason dataSourceReason,
            boolean dataSourcePinned
    ) {
        return PublishedQueryExecutionStamp.create(
                1L,
                41L,
                101L,
                111L,
                "a".repeat(64),
                3L,
                queryStatus,
                queryReason,
                queryPinned,
                201L,
                211L,
                "b".repeat(64),
                2L,
                dataSourceStatus,
                dataSourceReason,
                dataSourcePinned,
                io.saasforge.metadata.MetadataScope.APP,null,
                io.saasforge.metadata.MetadataScope.APP,null,
                301L,
                4L,
                "c".repeat(64),
                "d".repeat(64)
        );
    }
}
