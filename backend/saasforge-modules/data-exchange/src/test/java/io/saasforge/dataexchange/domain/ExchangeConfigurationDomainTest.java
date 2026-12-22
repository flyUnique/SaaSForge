package io.saasforge.dataexchange.domain;

import io.saasforge.dataexchange.domain.common.ExchangeConfigSource;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.dataexchange.domain.common.ExchangeVersionStatus;
import io.saasforge.dataexchange.domain.common.VersionAudit;
import io.saasforge.dataexchange.domain.datasource.CredentialMode;
import io.saasforge.dataexchange.domain.datasource.ExchangeDataSource;
import io.saasforge.dataexchange.domain.datasource.ExchangeDataSourceTenantGrant;
import io.saasforge.dataexchange.domain.datasource.ExchangeDataSourceVersion;
import io.saasforge.dataexchange.domain.datasource.TenantIsolationMode;
import io.saasforge.dataexchange.domain.query.ExchangeQuery;
import io.saasforge.dataexchange.domain.query.ExchangeQueryVersion;
import io.saasforge.dataexchange.domain.query.QueryDataScope;
import io.saasforge.dataexchange.domain.template.ExchangeDirection;
import io.saasforge.dataexchange.domain.template.ExchangeProcessingMode;
import io.saasforge.dataexchange.domain.template.ExchangeTemplate;
import io.saasforge.dataexchange.domain.template.ExchangeTemplateVersion;
import io.saasforge.dataexchange.domain.template.ImportCommitMode;
import io.saasforge.dataexchange.domain.template.ImportExecutionMode;
import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ExchangeConfigurationDomainTest {

    private static final Instant NOW = Instant.parse("2026-07-15T06:00:00Z");
    private static final String DATA_SOURCE_DIGEST =
            "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";

    @Test
    void submittedVersionIsFrozenAndCreatorCannotApproveIt() {
        ExchangeQueryVersion pending = draftQuery(7001L).submit(7002L, NOW.plusSeconds(1));

        assertThat(pending.status()).isEqualTo(ExchangeVersionStatus.PENDING_REVIEW);
        assertThatThrownBy(() -> pending.editSql("select 2 as value", 7003L, NOW.plusSeconds(2)))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> pending.approve(7001L, NOW.plusSeconds(2)))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void platformResourceHasNoTenantAndTenantResourceRequiresTenant() {
        assertThatThrownBy(() -> ExchangeDataSource.create(1L, 11L, "reporting", MetadataScope.APP, 100L, NOW)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> ExchangeDataSource.create(1L, 11L, "reporting", MetadataScope.TENANT, null, NOW)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void lastEditorAndSubmitterCannotDecideVersion() {
        ExchangeQueryVersion pending = draftQuery(7001L)
                .editSql("select 2 as value", 7003L, NOW.plusSeconds(1))
                .submit(7002L, NOW.plusSeconds(2));

        assertThatThrownBy(() -> pending.approve(7003L, NOW.plusSeconds(3)))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> pending.reject(7002L, NOW.plusSeconds(3)))
                .isInstanceOf(IllegalStateException.class);

        ExchangeQueryVersion published = pending.approve(7004L, NOW.plusSeconds(3));
        assertThat(published.status()).isEqualTo(ExchangeVersionStatus.PUBLISHED);
        assertThat(published.audit().approvedBy()).isEqualTo(7004L);
        assertThat(published.contentDigest()).matches("[0-9a-f]{64}");
    }

    @Test
    void rejectionRecordsNoApproverAndRemainsTerminal() {
        ExchangeQueryVersion rejected = draftQuery(7001L)
                .submit(7002L, NOW.plusSeconds(1))
                .reject(7004L, NOW.plusSeconds(2));

        assertThat(rejected.status()).isEqualTo(ExchangeVersionStatus.REJECTED);
        assertThat(rejected.audit().approvedBy()).isNull();
        assertThat(rejected.audit().decidedAt()).isEqualTo(NOW.plusSeconds(2));
        assertThatThrownBy(() -> rejected.editSql("select 2 as value", 7005L, NOW.plusSeconds(3)))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> rejected.approve(7005L, NOW.plusSeconds(3)))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> rejected.archive(7005L, NOW.plusSeconds(3)))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void publishedContentIsImmutableAndPublishedVersionCanBeArchived() {
        ExchangeQueryVersion published = draftQuery(7001L)
                .submit(7002L, NOW.plusSeconds(1))
                .approve(7004L, NOW.plusSeconds(2));

        assertThatThrownBy(() -> published.editSql("select 2 as value", 7005L, NOW.plusSeconds(3)))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> published.reject(7005L, NOW.plusSeconds(3)))
                .isInstanceOf(IllegalStateException.class);
        assertThat(published.archive(7005L, NOW.plusSeconds(3)).status())
                .isEqualTo(ExchangeVersionStatus.ARCHIVED);
    }

    @Test
    void allConfigurationVersionTypesCarryImmutableDigestAuditAndCreationTime() {
        ExchangeDataSourceVersion dataSourceVersion = ExchangeDataSourceVersion.draft(
                21L,
                1L,
                1,
                ExchangeConfigSource.ONLINE,
                "POSTGRESQL",
                CredentialMode.CONFIG_REF,
                "saasforge.data-exchange.sources.reporting-hk",
                "{\"database\":\"reporting\"}",
                "{\"schemas\":[\"reporting\"]}",
                TenantIsolationMode.DATABASE_POLICY,
                7001L,
                NOW
        );
        ExchangeTemplateVersion templateVersion = ExchangeTemplateVersion.draft(
                41L,
                4L,
                1,
                ExchangeConfigSource.ONLINE,
                ExchangeProcessingMode.STRICT_TEMPLATE,
                "FILE-TEMPLATE-1",
                null,
                "record-import",
                ImportCommitMode.ATOMIC,
                ImportExecutionMode.REQUIRE_CONFIRMATION,
                "{\"sheet\":\"Records\"}",
                100_000,
                300,
                7001L,
                NOW
        );

        assertThat(dataSourceVersion.contentDigest()).matches("[0-9a-f]{64}");
        assertThat(dataSourceVersion.audit().createdBy()).isEqualTo(7001L);
        assertThat(dataSourceVersion.createdAt()).isEqualTo(NOW);
        assertThat(dataSourceVersion.submit(7002L, NOW.plusSeconds(1))
                .approve(7004L, NOW.plusSeconds(2)).status())
                .isEqualTo(ExchangeVersionStatus.PUBLISHED);

        ExchangeTemplateVersion rejectedTemplate = templateVersion
                .submit(7002L, NOW.plusSeconds(1))
                .reject(7004L, NOW.plusSeconds(2));
        assertThatThrownBy(() -> rejectedTemplate.archive(7005L, NOW.plusSeconds(3)))
                .isInstanceOf(IllegalStateException.class);
        assertThat(rejectedTemplate.contentDigest()).matches("[0-9a-f]{64}");
        assertThat(rejectedTemplate.audit().approvedBy()).isNull();
        assertThat(rejectedTemplate.createdAt()).isEqualTo(NOW);
    }

    @Test
    void draftEditsReturnNewVersionsAndRefreshDigestAndLastEditor() {
        ExchangeQueryVersion original = draftQuery(7001L);
        ExchangeQueryVersion edited = original.editSql(
                "select 2 as value",
                7003L,
                NOW.plusSeconds(1)
        );

        assertThat(edited).isNotSameAs(original);
        assertThat(original.sql()).isEqualTo("select 1 as value");
        assertThat(edited.sql()).isEqualTo("select 2 as value");
        assertThat(edited.contentDigest()).isNotEqualTo(original.contentDigest());
        assertThat(edited.audit().lastEditedBy()).isEqualTo(7003L);
    }

    @Test
    void allStableResourcesKeepCodeScopeAndCurrentVersionImmutable() {
        ExchangeDataSource dataSource = ExchangeDataSource.create(1L, 11L, "reporting", MetadataScope.APP, null, NOW);
        ExchangeQuery query = ExchangeQuery.create(2L, 11L, "record-export", MetadataScope.TENANT, 100L, NOW);
        ExchangeTemplate template = ExchangeTemplate.create(3L, 11L, "record-import", ExchangeDirection.IMPORT, MetadataScope.TENANT, 100L, NOW);

        assertThat(dataSource.dataSourceCode()).isEqualTo("reporting");
        assertThat(dataSource.scope()).isEqualTo(MetadataScope.APP);
        assertThat(query.queryCode()).isEqualTo("record-export");
        assertThat(query.tenantId()).isEqualTo(100L);
        assertThat(template.templateCode()).isEqualTo("record-import");
        assertThat(template.direction()).isEqualTo(ExchangeDirection.IMPORT);

        ExchangeQuery published = query.publish(31L, NOW.plusSeconds(1));
        assertThat(query.currentPublishedVersionId()).isNull();
        assertThat(published.currentPublishedVersionId()).isEqualTo(31L);
        assertThat(published.queryCode()).isEqualTo(query.queryCode());

        assertThatThrownBy(() -> ExchangeQuery.create(2L, 11L, " ", MetadataScope.APP, null, NOW)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> ExchangeTemplate.create(3L, 11L, " record-import ", ExchangeDirection.IMPORT, MetadataScope.APP, null, NOW)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void tenantGrantRequiresStableInternalReferences() {
        ExchangeDataSourceTenantGrant grant = ExchangeDataSourceTenantGrant.create(
                51L, 1L, 100L, 7001L, NOW
        );

        assertThat(grant.dataSourceId()).isEqualTo(1L);
        assertThat(grant.tenantId()).isEqualTo(100L);
        assertThatThrownBy(() -> ExchangeDataSourceTenantGrant.create(
                51L, 1L, null, 7001L, NOW
        )).isInstanceOf(NullPointerException.class);
    }

    @Test
    void versionAuditRejectsInconsistentDecisionTimestamps() {
        assertThatThrownBy(() -> new VersionAudit(
                7001L,
                7001L,
                null,
                null,
                NOW,
                null,
                NOW.plusSeconds(1)
        )).isInstanceOf(IllegalArgumentException.class);
    }

    private ExchangeQueryVersion draftQuery(Long creatorId) {
        return ExchangeQueryVersion.draft(31L, 2L, 1, ExchangeConfigSource.ONLINE, "select 1 as value", QueryDataScope.TENANT, 1L, 21L, DATA_SOURCE_DIGEST, new io.saasforge.dataexchange.domain.query.QuerySecurityScopeContract("test:records", 1, io.saasforge.dataexchange.domain.query.QueryScopeEnforcementMode.SQL_GUARD, java.util.Set.of(io.saasforge.security.DataScopeType.ALL), java.util.List.of("public.records"), "a".repeat(64), java.util.Set.of(), "first-phase-v1", null), "{\"type\":\"object\"}", "{\"columns\":[\"value\"]}", 10_000, 60, creatorId, NOW);
    }
}
