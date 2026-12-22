package io.saasforge.dataexchange.application.release;

import io.saasforge.dataexchange.domain.common.ExchangeConfigSource;
import io.saasforge.dataexchange.domain.common.ExchangeVersionStatus;
import io.saasforge.dataexchange.domain.datasource.CredentialMode;
import io.saasforge.dataexchange.domain.datasource.ExchangeDataSourceVersion;
import io.saasforge.dataexchange.domain.datasource.TenantIsolationMode;
import io.saasforge.dataexchange.domain.template.ExchangeProcessingMode;
import io.saasforge.dataexchange.domain.template.ExchangeTemplateVersion;
import io.saasforge.dataexchange.domain.template.ImportCommitMode;
import io.saasforge.dataexchange.domain.template.ImportExecutionMode;
import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ExchangeInstallationSealTest {
    private final Instant now = Instant.parse("2026-10-04T04:00:00Z");

    @Test
    void dataSourceCandidateIsImmutableAndDoesNotAcquireSubmissionApprovalOrExecutionFacts() {
        var draft = ExchangeDataSourceVersion.draft(111L, 101L, 7, ExchangeConfigSource.CODE, "POSTGRESQL", CredentialMode.CONFIG_REF,
                "saasforge.data-exchange.sources.target-only", "{}", "{\"maxPoolSize\":17}", TenantIsolationMode.TENANT_DEDICATED, 701L, now);
        var candidate = draft.seal();
        assertThat(candidate.status()).isEqualTo(ExchangeVersionStatus.SEALED);
        assertThat(candidate.source()).isEqualTo(ExchangeConfigSource.CODE);
        assertThat(candidate.contentDigest()).isEqualTo(draft.contentDigest());
        assertThat(candidate.resourcePolicyJson()).isEqualTo(draft.resourcePolicyJson());
        assertThat(candidate.audit()).isEqualTo(draft.audit());
        assertThat(candidate.audit().submittedBy()).isNull();
        assertThat(candidate.audit().approvedBy()).isNull();
        assertThat(candidate.isExecutableWhenPinned()).isFalse();
        assertThatThrownBy(() -> candidate.submit(702L, now)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(candidate::seal).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> candidate.approve(703L, now)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void templateCandidatePreservesTargetStampedFileAndAllHandlerPoliciesButCannotUseAuthorApproval() {
        var draft = ExchangeTemplateVersion.draft(311L, 301L, 9, ExchangeConfigSource.ONLINE, ExchangeProcessingMode.STRICT_TEMPLATE,
                "target-stamped-file", null, "REGISTERED_HANDLER", ImportCommitMode.PARTIAL, ImportExecutionMode.REQUIRE_CONFIRMATION,
                "{\"sheetName\":\"Rows\",\"headers\":[\"amount\"]}", 13579, 83, 701L, now);
        var candidate = draft.seal();
        assertThat(candidate.status()).isEqualTo(ExchangeVersionStatus.SEALED);
        assertThat(candidate.contentDigest()).isEqualTo(draft.contentDigest());
        assertThat(candidate.templateFileCode()).isEqualTo("target-stamped-file");
        assertThat(candidate.importCommitMode()).isEqualTo(ImportCommitMode.PARTIAL);
        assertThat(candidate.importExecutionMode()).isEqualTo(ImportExecutionMode.REQUIRE_CONFIRMATION);
        assertThat(candidate.audit()).isEqualTo(draft.audit());
        assertThat(candidate.audit().submittedBy()).isNull();
        assertThat(candidate.audit().approvedBy()).isNull();
        assertThatThrownBy(() -> candidate.submit(702L, now)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(candidate::seal).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> candidate.approveByPrivilegedReviewer(703L, now)).isInstanceOf(IllegalStateException.class);
    }
}
