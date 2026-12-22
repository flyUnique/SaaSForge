package io.saasforge.bi.domain;

import io.saasforge.bi.domain.BiMaintenanceAuditFixtures.Kind;
import io.saasforge.bi.domain.version.BiValidationResult;
import io.saasforge.bi.domain.version.BiVersionAudit;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.time.Instant;
import java.util.List;

import static io.saasforge.bi.domain.BiMaintenanceAuditFixtures.NOW;
import static io.saasforge.bi.domain.BiMaintenanceAuditFixtures.audit;
import static io.saasforge.bi.domain.BiMaintenanceAuditFixtures.digest;
import static io.saasforge.bi.domain.BiMaintenanceAuditFixtures.invoke;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class BiVersionMaintenanceAuditTest {
    @ParameterizedTest
    @EnumSource(Kind.class)
    void eachNativeVersionKeepsCreatorPublisherAndLastMaintainerIndependent(Kind kind) {
        Object draft = kind.draft();
        assertMaintainer(draft, 701L, NOW);
        Object edited = kind.edited();
        assertMaintainer(edited, 702L, NOW.plusSeconds(1));
        assertThat(audit(edited).createdBy()).isEqualTo(701L);
        assertThat(digest(edited)).isEqualTo(digest(draft));

        var validation = new BiValidationResult(true, digest(edited), List.of(), NOW.plusSeconds(2));
        Object validated = invoke(edited, "withValidation",
                new Class<?>[]{BiValidationResult.class, Long.class, Instant.class}, validation, 703L, NOW.plusSeconds(2));
        assertMaintainer(validated, 703L, NOW.plusSeconds(2));
        Object published = invoke(validated, "publish", new Class<?>[]{Long.class, Instant.class}, 704L, NOW.plusSeconds(3));
        assertMaintainer(published, 704L, NOW.plusSeconds(3));
        assertThat(audit(published).publishedBy()).isEqualTo(704L);
        Instant publishedAt = audit(published).publishedAt();

        Object archived = invoke(published, "archive", new Class<?>[]{Long.class, Instant.class}, 705L, NOW.plusSeconds(4));
        assertMaintainer(archived, 705L, NOW.plusSeconds(4));
        Object restored = invoke(archived, "restorePublished", new Class<?>[]{Long.class, Instant.class}, 706L, NOW.plusSeconds(5));
        assertMaintainer(restored, 706L, NOW.plusSeconds(5));
        Object rearchived = invoke(restored, "archive", new Class<?>[]{Long.class, Instant.class}, 707L, NOW.plusSeconds(6));
        Object withdrawn = invoke(rearchived, "withdraw", new Class<?>[]{Long.class, Instant.class}, 708L, NOW.plusSeconds(7));
        assertMaintainer(withdrawn, 708L, NOW.plusSeconds(7));
        assertThat(audit(withdrawn).createdBy()).isEqualTo(701L);
        assertThat(audit(withdrawn).publishedBy()).isEqualTo(704L);
        assertThat(audit(withdrawn).publishedAt()).isEqualTo(publishedAt);
        assertThat(digest(withdrawn)).isEqualTo(digest(draft));
    }

    @ParameterizedTest
    @EnumSource(Kind.class)
    void validationCannotReuseCreatorAsAnImplicitExecutionActor(Kind kind) {
        Object draft = kind.draft();
        var validation = new BiValidationResult(true, digest(draft), List.of(), NOW.plusSeconds(1));
        assertThatThrownBy(() -> invoke(draft, "withValidation",
                new Class<?>[]{BiValidationResult.class, Long.class, Instant.class}, validation, null, NOW.plusSeconds(1)))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("actorId");
        assertThatThrownBy(() -> invoke(draft, "withValidation",
                new Class<?>[]{BiValidationResult.class, Long.class, Instant.class}, validation, 0L, NOW.plusSeconds(1)))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("actorId");
    }

    private static void assertMaintainer(Object version, long actor, Instant time) {
        BiVersionAudit audit = audit(version);
        assertThat(invoke(audit, "updatedBy", new Class<?>[0])).isEqualTo(actor);
        assertThat(invoke(audit, "updatedByType", new Class<?>[0]).toString()).isEqualTo("SYS_USER");
        assertThat(audit.updatedAt()).isEqualTo(time);
    }
}
