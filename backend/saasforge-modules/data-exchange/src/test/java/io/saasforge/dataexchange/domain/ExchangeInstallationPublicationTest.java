package io.saasforge.dataexchange.domain;

import io.saasforge.dataexchange.domain.common.ExchangeConfigSource;
import io.saasforge.dataexchange.domain.common.ExchangeVersionStatus;
import io.saasforge.dataexchange.domain.common.VersionAudit;
import io.saasforge.dataexchange.domain.datasource.CredentialMode;
import io.saasforge.dataexchange.domain.datasource.ExchangeDataSourceVersion;
import io.saasforge.dataexchange.domain.datasource.TenantIsolationMode;
import io.saasforge.dataexchange.domain.query.ExchangeQueryVersion;
import io.saasforge.dataexchange.domain.query.QueryDataScope;
import io.saasforge.dataexchange.domain.template.ExchangeProcessingMode;
import io.saasforge.dataexchange.domain.template.ExchangeTemplateVersion;
import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ExchangeInstallationPublicationTest {
    private final Instant now = Instant.parse("2026-10-04T10:00:00Z");
    private final ExchangeDataSourceVersion source = ExchangeDataSourceVersion.draft(11L, 1L, 3, ExchangeConfigSource.ONLINE,
            "POSTGRESQL", CredentialMode.CONFIG_REF, "saasforge.data-exchange.sources.current", "{}", "{}",
            TenantIsolationMode.DATABASE_POLICY, 701L, now).seal();
    private final ExchangeQueryVersion query = ExchangeQueryVersion.draft(12L, 2L, 5, ExchangeConfigSource.ONLINE,
            "select 1 as count", QueryDataScope.PLATFORM, 1L, 11L, source.contentDigest(), null, "{}", "[]", 31, 23, 701L, now).seal();
    private final ExchangeTemplateVersion template = ExchangeTemplateVersion.draft(13L, 3L, 7, ExchangeConfigSource.ONLINE,
            ExchangeProcessingMode.DIRECT_WRITE, null, 12L, null, null, null, "{}", 37, 41, 701L, now).seal();

    @Test
    void everyTypePublishesTheSameSealedVersionAndRetainsTheActualReviewedAudit() {
        var audit = source.audit().submit(703L, now.plusSeconds(1)).approve(704L, now.plusSeconds(2));
        var publishedSource = source.publishReviewed(audit);
        var publishedQuery = query.publishReviewed(audit);
        var publishedTemplate = template.publishReviewed(audit);
        assertThat(publishedSource.versionId()).isEqualTo(source.versionId());
        assertThat(publishedQuery.versionId()).isEqualTo(query.versionId());
        assertThat(publishedTemplate.versionId()).isEqualTo(template.versionId());
        assertThat(publishedSource.versionNo()).isEqualTo(3);
        assertThat(publishedQuery.versionNo()).isEqualTo(5);
        assertThat(publishedTemplate.versionNo()).isEqualTo(7);
        assertThat(publishedSource.contentDigest()).isEqualTo(source.contentDigest());
        assertThat(publishedQuery.contentDigest()).isEqualTo(query.contentDigest());
        assertThat(publishedTemplate.contentDigest()).isEqualTo(template.contentDigest());
        assertThat(publishedSource.audit()).isEqualTo(audit);
        assertThat(publishedQuery.audit()).isEqualTo(audit);
        assertThat(publishedTemplate.audit()).isEqualTo(audit);
        assertThat(publishedSource.status()).isEqualTo(ExchangeVersionStatus.PUBLISHED);
        assertThat(publishedQuery.status()).isEqualTo(ExchangeVersionStatus.PUBLISHED);
        assertThat(publishedTemplate.status()).isEqualTo(ExchangeVersionStatus.PUBLISHED);
        assertThatThrownBy(() -> publishedSource.publishReviewed(audit)).hasMessage("EXCHANGE_INSTALLATION_VERSION_NOT_SEALED");
    }

    @Test
    void everyTypeRejectsAReviewThatChangesTheNativeCreatorEditorOrCreationTime() {
        var wrong = VersionAudit.created(702L, now).submit(703L, now.plusSeconds(1)).approve(704L, now.plusSeconds(2));
        assertThatThrownBy(() -> source.publishReviewed(wrong)).hasMessage("EXCHANGE_INSTALLATION_REVIEW_ORIGIN_CHANGED");
        assertThatThrownBy(() -> query.publishReviewed(wrong)).hasMessage("EXCHANGE_INSTALLATION_REVIEW_ORIGIN_CHANGED");
        assertThatThrownBy(() -> template.publishReviewed(wrong)).hasMessage("EXCHANGE_INSTALLATION_REVIEW_ORIGIN_CHANGED");
        assertThatThrownBy(() -> source.publishReviewed(source.audit())).isInstanceOf(IllegalArgumentException.class);
        var changedEditor = source.audit().edit(702L).submit(703L, now.plusSeconds(1)).approve(704L, now.plusSeconds(2));
        assertThatThrownBy(() -> source.publishReviewed(changedEditor)).hasMessage("EXCHANGE_INSTALLATION_REVIEW_ORIGIN_CHANGED");
    }
}
