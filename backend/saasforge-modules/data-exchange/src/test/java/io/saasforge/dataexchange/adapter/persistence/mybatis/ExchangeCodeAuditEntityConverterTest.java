package io.saasforge.dataexchange.adapter.persistence.mybatis;

import io.saasforge.dataexchange.domain.common.CodeVersionExecution;
import io.saasforge.dataexchange.domain.query.ExchangeQueryVersion;
import io.saasforge.dataexchange.domain.query.QueryDataScope;
import io.saasforge.dataexchange.domain.template.ExchangeProcessingMode;
import io.saasforge.dataexchange.domain.template.ExchangeTemplateVersion;
import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

class ExchangeCodeAuditEntityConverterTest {
    @Test
    void queryCodeFactsRoundTripWithoutAnyHumanReviewOrSystemId() {
        var version = ExchangeQueryVersion.publishedCode(111L, 101L, 1, "select id from sample", QueryDataScope.PLATFORM,
                201L, 211L, "a".repeat(64), null, "{}", "[]", 100, 30, Instant.EPOCH,
                CodeVersionExecution.system("deployment:exchange:v1"));
        var retired = version.archive(CodeVersionExecution.administrative(704L, "trace:retire"), Instant.EPOCH.plusSeconds(1));
        var converter = new QueryEntityConverter();
        var entity = converter.toEntity(retired);
        assertThat(entity.getCreatedBy()).isNull();
        assertThat(entity.getSubmittedBy()).isNull();
        assertThat(entity.getApprovedBy()).isNull();
        assertThat(entity.getCodeRegistrationActorType()).isEqualTo("SYSTEM");
        assertThat(entity.getCodeRegistrationActorId()).isNull();
        assertThat(entity.getCodeRetirementActorId()).isEqualTo(704L);
        assertThat(converter.toDomain(entity)).isEqualTo(retired);
    }

    @Test
    void templateAdministrationAndSystemRetirementHaveSeparateFacts() {
        var version = ExchangeTemplateVersion.publishedCode(311L, 301L, 1, ExchangeProcessingMode.DIRECT_WRITE,
                null, 111L, null, null, null, "{}", 100, 30, Instant.EPOCH,
                CodeVersionExecution.administrative(704L, "trace:install"));
        var retired = version.archive(CodeVersionExecution.system("deployment:replace:v2"), Instant.EPOCH.plusSeconds(1));
        var converter = new TemplateEntityConverter();
        var entity = converter.toEntity(retired);
        assertThat(entity.getCreatedBy()).isEqualTo(704L);
        assertThat(entity.getApprovedBy()).isNull();
        assertThat(entity.getCodeRetirementActorType()).isEqualTo("SYSTEM");
        assertThat(entity.getCodeRetirementActorId()).isNull();
        assertThat(converter.toDomain(entity)).isEqualTo(retired);
    }
}
