package io.saasforge.dataexchange.domain;

import io.saasforge.dataexchange.domain.common.ExchangeArchiveReason;
import io.saasforge.dataexchange.domain.common.ExchangeConfigSource;
import io.saasforge.dataexchange.domain.common.ExchangeVersionStatus;
import io.saasforge.dataexchange.domain.common.ExchangeVersionSupersession;
import io.saasforge.dataexchange.domain.datasource.CredentialMode;
import io.saasforge.dataexchange.domain.datasource.ExchangeDataSourceVersion;
import io.saasforge.dataexchange.domain.datasource.TenantIsolationMode;
import io.saasforge.dataexchange.domain.template.ExchangeProcessingMode;
import io.saasforge.dataexchange.domain.template.ExchangeTemplateVersion;
import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ExchangeQualifiedRestorationTest {
    private static final Instant NOW = Instant.parse("2026-10-04T12:40:00Z");

    @Test
    void sourceRestorationRetainsTheActualApprovalAndRejectsRetiredOrRevokedVersions() {
        var source = ExchangeDataSourceVersion.draft(201L, 101L, 1, ExchangeConfigSource.ONLINE, "POSTGRESQL",
                CredentialMode.CONFIG_REF, "saasforge.data-exchange.sources.target", "{}", "{}", TenantIsolationMode.DATABASE_POLICY,
                701L, NOW).submit(702L, NOW).approve(703L, NOW);
        var restored = source.archive(704L, NOW).restoreSuperseded();
        assertThat(restored.status()).isEqualTo(ExchangeVersionStatus.PUBLISHED);
        assertThat(restored.versionId()).isEqualTo(source.versionId());
        assertThat(restored.audit()).isEqualTo(source.audit());
        assertThatThrownBy(() -> source.archive(ExchangeArchiveReason.RETIRED, 704L, NOW).restoreSuperseded())
                .hasMessage("DATA_SOURCE_NATIVE_RESTORE_UNAVAILABLE");
        assertThatThrownBy(() -> source.securityRevoke(704L, NOW).restoreSuperseded())
                .hasMessage("DATA_SOURCE_NATIVE_RESTORE_UNAVAILABLE");
    }

    @Test
    void templateRestorationRequiresTheExactActualSupersessionAndRetainsReviewAndWorkbookIdentity() {
        var template = ExchangeTemplateVersion.draft(203L, 103L, 1, ExchangeConfigSource.ONLINE,
                ExchangeProcessingMode.DIRECT_WRITE, null, 202L, null, null, null, "{}", 100, 7, 701L, NOW)
                .submit(702L, NOW).approve(703L, NOW).archive(704L, NOW);
        var restored = template.restoreSuperseded(new ExchangeVersionSupersession(103L, 203L, 204L, NOW));
        assertThat(restored.status()).isEqualTo(ExchangeVersionStatus.PUBLISHED);
        assertThat(restored.versionId()).isEqualTo(template.versionId());
        assertThat(restored.audit()).isEqualTo(template.audit());
        assertThat(restored.templateFileCode()).isEqualTo(template.templateFileCode());
        assertThatThrownBy(() -> template.restoreSuperseded(new ExchangeVersionSupersession(104L, 203L, 204L, NOW)))
                .hasMessage("TEMPLATE_NATIVE_RESTORE_UNAVAILABLE");
        assertThatThrownBy(() -> template.restoreSuperseded(new ExchangeVersionSupersession(103L, 205L, 204L, NOW)))
                .hasMessage("TEMPLATE_NATIVE_RESTORE_UNAVAILABLE");
    }
}
