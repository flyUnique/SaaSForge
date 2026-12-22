package io.saasforge.dataexchange.domain;

import io.saasforge.dataexchange.domain.common.ExchangeVersionStatus;
import io.saasforge.dataexchange.domain.ConfigurationVersionTestScenario.ConfigurationVersionBehavior;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;

import static io.saasforge.dataexchange.domain.ConfigurationVersionTestScenario.draftVersionBehaviors;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ExchangeConfigurationVersionLifecycleTest {

    private static final Instant NOW = Instant.parse("2026-07-15T06:00:00Z");

    @Test
    void everyVersionTypeRefreshesDigestOnDraftEditAndFreezesSubmittedContent() {
        for (ConfigurationVersionBehavior draft : draftVersionBehaviors()) {
            ConfigurationVersionBehavior edited = draft.edit().apply(
                    7002L,
                    NOW.plusSeconds(1)
            );
            assertThat(edited.contentDigest())
                    .as("%s digest after edit", draft.type())
                    .isNotEqualTo(draft.contentDigest());
            assertThat(edited.audit().lastEditedBy())
                    .as("%s last editor", draft.type())
                    .isEqualTo(7002L);

            ConfigurationVersionBehavior pending = edited.submit().apply(
                    7003L,
                    NOW.plusSeconds(2)
            );
            assertThatThrownBy(() -> pending.edit().apply(7005L, NOW.plusSeconds(3)))
                    .as("%s frozen pending edit", draft.type())
                    .isInstanceOf(IllegalStateException.class);
        }
    }

    @Test
    void everyVersionTypeDeniesAllParticipantsFromApprovalAndRejection() {
        for (ConfigurationVersionBehavior draft : draftVersionBehaviors()) {
            ConfigurationVersionBehavior pending = draft.edit().apply(
                    7002L,
                    NOW.plusSeconds(1)
            ).submit().apply(7003L, NOW.plusSeconds(2));

            for (long participantId : List.of(7001L, 7002L, 7003L)) {
                assertThatThrownBy(() -> pending.approve().apply(
                        participantId,
                        NOW.plusSeconds(3)
                )).as("%s participant %s approval", draft.type(), participantId)
                        .isInstanceOf(IllegalStateException.class);
                assertThatThrownBy(() -> pending.reject().apply(
                        participantId,
                        NOW.plusSeconds(3)
                )).as("%s participant %s rejection", draft.type(), participantId)
                        .isInstanceOf(IllegalStateException.class);
            }

            ConfigurationVersionBehavior published = pending.approve().apply(
                    7004L,
                    NOW.plusSeconds(3)
            );
            assertThat(published.status()).isEqualTo(ExchangeVersionStatus.PUBLISHED);
            assertThat(published.audit().approvedBy()).isEqualTo(7004L);

            ConfigurationVersionBehavior rejected = pending.reject().apply(
                    7004L,
                    NOW.plusSeconds(3)
            );
            assertThat(rejected.status()).isEqualTo(ExchangeVersionStatus.REJECTED);
            assertThat(rejected.audit().approvedBy()).isNull();
            assertThat(rejected.audit().decidedAt()).isEqualTo(NOW.plusSeconds(3));
        }
    }

    @Test
    void everyVersionTypeRejectsInvalidStateTransitionsAndKeepsRejectionsTerminal() {
        for (ConfigurationVersionBehavior draft : draftVersionBehaviors()) {
            assertThatThrownBy(() -> draft.approve().apply(7004L, NOW.plusSeconds(1)))
                    .as("%s draft approval", draft.type())
                    .isInstanceOf(IllegalStateException.class);
            assertThatThrownBy(() -> draft.reject().apply(7004L, NOW.plusSeconds(1)))
                    .as("%s draft rejection", draft.type())
                    .isInstanceOf(IllegalStateException.class);
            assertThatThrownBy(() -> draft.archive().apply(7004L, NOW.plusSeconds(1)))
                    .as("%s draft archive", draft.type())
                    .isInstanceOf(IllegalStateException.class);

            ConfigurationVersionBehavior pending = draft.submit().apply(
                    7002L,
                    NOW.plusSeconds(1)
            );
            assertThatThrownBy(() -> pending.submit().apply(7003L, NOW.plusSeconds(2)))
                    .as("%s repeated submit", draft.type())
                    .isInstanceOf(IllegalStateException.class);
            assertThatThrownBy(() -> pending.archive().apply(7004L, NOW.plusSeconds(2)))
                    .as("%s pending archive", draft.type())
                    .isInstanceOf(IllegalStateException.class);

            ConfigurationVersionBehavior published = pending.approve().apply(
                    7004L,
                    NOW.plusSeconds(2)
            );
            assertDecidedVersionIsFrozen(published);
            assertArchiveBeforeDecisionIsRejected(published);
            ConfigurationVersionBehavior publishedArchive = published.archive().apply(
                    7005L,
                    NOW.plusSeconds(3)
            );
            assertThat(publishedArchive.status()).isEqualTo(ExchangeVersionStatus.ARCHIVED);
            assertThatThrownBy(() -> publishedArchive.archive().apply(
                    7006L,
                    NOW.plusSeconds(4)
            )).isInstanceOf(IllegalStateException.class);

            ConfigurationVersionBehavior rejected = pending.reject().apply(
                7004L,
                NOW.plusSeconds(2)
            );
            assertDecidedVersionIsFrozen(rejected);
            assertThatThrownBy(() -> rejected.archive().apply(7005L, NOW.plusSeconds(3)))
                    .as("%s rejected archive", rejected.type())
                    .isInstanceOf(IllegalStateException.class);
        }
    }

    @Test
    void everyVersionTypeReconstructionEnforcesLifecycleInvariants() {
        for (ConfigurationVersionBehavior draft : draftVersionBehaviors()) {
            ConfigurationVersionBehavior reconstructed = draft.reconstruct().apply(
                    draft.contentDigest(),
                    draft.status(),
                    draft.audit(),
                    draft.audit().createdAt()
            );
            assertThat(reconstructed.contentDigest()).isEqualTo(draft.contentDigest());

            assertThatThrownBy(() -> draft.reconstruct().apply(
                    draft.contentDigest(),
                    ExchangeVersionStatus.PUBLISHED,
                    draft.audit(),
                    draft.audit().createdAt()
            )).as("%s status/audit reconstruction", draft.type())
                    .isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> draft.reconstruct().apply(
                    draft.contentDigest(),
                    draft.status(),
                    draft.audit(),
                    draft.audit().createdAt().plusSeconds(1)
            )).as("%s createdAt reconstruction", draft.type())
                    .isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> draft.reconstruct().apply(
                    "0".repeat(64),
                    draft.status(),
                    draft.audit(),
                    draft.audit().createdAt()
            )).as("%s content digest reconstruction", draft.type())
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }

    private void assertDecidedVersionIsFrozen(ConfigurationVersionBehavior decided) {
        assertThatThrownBy(() -> decided.edit().apply(7005L, NOW.plusSeconds(3)))
                .as("%s %s edit", decided.type(), decided.status())
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> decided.submit().apply(7005L, NOW.plusSeconds(3)))
                .as("%s %s submit", decided.type(), decided.status())
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> decided.approve().apply(7005L, NOW.plusSeconds(3)))
                .as("%s %s approval", decided.type(), decided.status())
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> decided.reject().apply(7005L, NOW.plusSeconds(3)))
                .as("%s %s rejection", decided.type(), decided.status())
                .isInstanceOf(IllegalStateException.class);
    }

    private void assertArchiveBeforeDecisionIsRejected(ConfigurationVersionBehavior decided) {
        assertThatThrownBy(() -> decided.archive().apply(
                7005L,
                decided.audit().decidedAt().minusNanos(1)
        )).as("%s %s archive before decision", decided.type(), decided.status())
                .isInstanceOf(IllegalArgumentException.class);
    }
}
