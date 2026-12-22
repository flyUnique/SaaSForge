package io.saasforge.dataexchange.domain;

import io.saasforge.dataexchange.domain.common.ExchangeConfigSource;
import io.saasforge.dataexchange.domain.common.VersionAudit;
import io.saasforge.dataexchange.domain.common.CodeVersionExecution;
import io.saasforge.security.PrincipalType;
import io.saasforge.dataexchange.domain.query.ExchangeQueryVersion;
import io.saasforge.dataexchange.domain.query.QueryDataScope;
import io.saasforge.dataexchange.domain.template.ExchangeProcessingMode;
import io.saasforge.dataexchange.domain.template.ExchangeTemplateVersion;
import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Behavior RED against the current CODE factories, before introducing the explicit owned execution contract. */
class ExchangeCodeVersionAuditTest {
    private static final Instant NOW = Instant.parse("2026-10-07T14:00:00Z");

    @Test
    void systemCodePublicationDoesNotPretendToHaveHumanAuthorsSubmittersOrReviewers() {
        var audit = VersionAudit.publishedCode(CodeVersionExecution.system("deployment:code-registry:20261007"), NOW);
        assertThat(audit.createdBy()).isNull();
        assertThat(audit.lastEditedBy()).isNull();
        assertThat(audit.submittedBy()).isNull();
        assertThat(audit.approvedBy()).isNull();
    }

    @Test
    void bothNativeCodeFactoriesKeepSystemIdsEmpty() {
        var query = ExchangeQueryVersion.publishedCode(111L, 101L, 1, "select id from sample", QueryDataScope.PLATFORM,
                201L, 211L, "a".repeat(64), null, "{}", "[]", 100, 30, NOW, CodeVersionExecution.system("deployment:code-registry:20261007"));
        var template = ExchangeTemplateVersion.publishedCode(311L, 301L, 1, ExchangeProcessingMode.DIRECT_WRITE,
                null, 111L, null, null, null, "{}", 100, 30, NOW, CodeVersionExecution.system("deployment:code-registry:20261007"));
        assertThat(query.source()).isEqualTo(ExchangeConfigSource.CODE);
        assertThat(query.audit().createdBy()).isNull();
        assertThat(template.audit().createdBy()).isNull();
    }

    @Test
    void administrativeCodePublicationKeepsTheRealOperatorWithoutInventingAnIndependentReview() {
        var query = ExchangeQueryVersion.publishedCode(111L, 101L, 1, "select id from sample", QueryDataScope.PLATFORM,
                201L, 211L, "a".repeat(64), null, "{}", "[]", 100, 30, NOW, CodeVersionExecution.administrative(704L, "trace:operator:704"));
        assertThat(query.audit().createdBy()).isEqualTo(704L);
        assertThat(query.audit().lastEditedBy()).isEqualTo(704L);
        assertThat(query.audit().submittedBy()).isNull();
        assertThat(query.audit().approvedBy()).isNull();
    }
    @Test
    void systemExecutionCannotUseAnyActorIdAndAlwaysRequiresAnExplicitSource() {
        assertThatThrownBy(() -> new CodeVersionExecution(PrincipalType.SYSTEM, Long.MAX_VALUE, "startup:exchange"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> CodeVersionExecution.system(" ")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new CodeVersionExecution(PrincipalType.CUSTOMER, 704L, "trace:704"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void codeRetirementKeepsRegistrationAndPublicationAndRecordsTheActualExecutor() {
        var execution = CodeVersionExecution.system("deployment:exchange-v2");
        var audit = VersionAudit.publishedCode(execution, NOW);
        var retired = audit.retireCode(CodeVersionExecution.administrative(704L, "trace:retire"), NOW.plusSeconds(1));
        assertThat(retired.codeAudit().registration()).isEqualTo(audit.codeAudit().registration());
        assertThat(retired.codeAudit().publication()).isEqualTo(audit.codeAudit().publication());
        assertThat(retired.codeAudit().retirement().execution().actorId()).isEqualTo(704L);
        assertThat(retired.codeAudit().retirement().execution().executionRef()).isEqualTo("trace:retire");
        assertThat(retired.codeAudit().registration().execution().actorType()).isEqualTo(PrincipalType.SYSTEM);
        assertThat(retired.codeAudit().registration().execution().actorId()).isNull();
        assertThatThrownBy(() -> retired.retireCode(execution, NOW.plusSeconds(2))).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> audit.submit(704L, NOW)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> audit.requireSource(ExchangeConfigSource.ONLINE)).isInstanceOf(IllegalArgumentException.class);
    }

}
