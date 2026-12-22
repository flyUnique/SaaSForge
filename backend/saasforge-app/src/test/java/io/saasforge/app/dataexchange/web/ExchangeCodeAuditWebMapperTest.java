package io.saasforge.app.dataexchange.web;

import io.saasforge.dataexchange.domain.common.CodeVersionExecution;
import io.saasforge.dataexchange.domain.common.VersionAudit;
import io.saasforge.security.PrincipalType;
import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

class ExchangeCodeAuditWebMapperTest {
    @Test
    void systemDtoRetainsNullIdentityAndItsExactExecutionSource() {
        var facts = VersionAudit.publishedCode(CodeVersionExecution.system("deployment:exchange:42"), Instant.EPOCH).codeAudit();
        var view = DataExchangeWebMapper.codeAudit(facts);
        assertThat(view.registration().actorType()).isEqualTo(PrincipalType.SYSTEM);
        assertThat(view.registration().actorId()).isNull();
        assertThat(view.publication().executionRef()).isEqualTo("deployment:exchange:42");
        assertThat(view.retirement()).isNull();
    }

    @Test
    void administrativeDtoKeepsIdsAsStringsAndIndependentRetirementFacts() {
        var audit = VersionAudit.publishedCode(CodeVersionExecution.administrative(9007199254740993L, "trace:install"), Instant.EPOCH)
                .retireCode(CodeVersionExecution.administrative(704L, "trace:retire"), Instant.EPOCH.plusSeconds(1));
        var view = DataExchangeWebMapper.codeAudit(audit.codeAudit());
        assertThat(view.registration().actorId()).isEqualTo("9007199254740993");
        assertThat(view.retirement().actorId()).isEqualTo("704");
        assertThat(view.retirement().executionRef()).isEqualTo("trace:retire");
        assertThat(view.retirement().occurredAt()).isEqualTo(Instant.EPOCH.plusSeconds(1));
    }
}
