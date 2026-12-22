package io.saasforge.contract.adapter.retention;

import io.saasforge.file.application.TemporaryFileBindingCandidate;
import io.saasforge.file.application.TemporaryFileLifecycleApplicationService;
import io.saasforge.file.port.FileRepository;
import io.saasforge.retention.core.RetentionAction;
import io.saasforge.retention.core.RetentionCandidate;
import io.saasforge.retention.core.RetentionCandidateBatch;
import io.saasforge.retention.core.RetentionCleanupContext;
import io.saasforge.retention.core.RetentionCursor;
import io.saasforge.retention.core.RetentionMutationResult;
import io.saasforge.retention.core.RetentionPolicyView;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class ContractTemplatePreviewFileRetentionContributorTest {

    private static final Instant NOW = Instant.parse("2026-08-11T08:00:00Z");
    private static final Instant CUTOFF = Instant.parse("2026-08-10T08:00:00Z");
    private static final Instant CURSOR_TIME = Instant.parse("2026-08-10T07:59:59Z");

    private final FileRepository files = mock(FileRepository.class);
    private final TemporaryFileLifecycleApplicationService lifecycle =
            mock(TemporaryFileLifecycleApplicationService.class);
    private final ContractTemplatePreviewFileRetentionContributor contributor =
            new ContractTemplatePreviewFileRetentionContributor(files, lifecycle);

    @Test
    void policyUsesOneDayDeleteTargetWithoutDeadlines() {
        RetentionPolicyView policy = contributor.policy();

        assertThat(contributor.targetCode()).isEqualTo("contract-template-preview-file");
        assertThat(contributor.order()).isEqualTo(250);
        assertThat(policy).isEqualTo(new RetentionPolicyView(
                "contract-template-preview-file",
                250,
                RetentionAction.DELETE,
                Duration.ofDays(1),
                Duration.ofDays(1),
                false
        ));
    }

    @Test
    void findCandidatesMapsExpiredPreviewBindingsWithStableCursorAndPreviewConstants() {
        when(files.findExpiredActiveBindings(101L, 1L, "CONTRACT_TEMPLATE_PREVIEW", "CONTRACT_TEMPLATE_PREVIEW", CUTOFF, CURSOR_TIME, 8001L, 2)).thenReturn(List.of(
                new TemporaryFileBindingCandidate(8002L, CURSOR_TIME),
                new TemporaryFileBindingCandidate(8003L, CUTOFF)
        ));

        RetentionCandidateBatch batch = contributor.findCandidates(
                context(),
                new RetentionCursor(CURSOR_TIME, 8001L),
                2
        );

        assertThat(batch.candidates()).containsExactly(
                new RetentionCandidate(8002L, RetentionAction.DELETE, CURSOR_TIME),
                new RetentionCandidate(8003L, RetentionAction.DELETE, CUTOFF)
        );
        assertThat(batch.nextCursor()).isEqualTo(new RetentionCursor(CUTOFF, 8003L));
        assertThat(batch.hasMore()).isTrue();
    }

    @Test
    void findCandidatesReturnsEmptyBatchWhenNoPreviewBindingsAreExpired() {
        when(files.findExpiredActiveBindings(101L, 1L, "CONTRACT_TEMPLATE_PREVIEW", "CONTRACT_TEMPLATE_PREVIEW", CUTOFF, null, null, 50)).thenReturn(List.of());

        RetentionCandidateBatch batch = contributor.findCandidates(context(), null, 50);

        assertThat(batch.candidates()).isEmpty();
        assertThat(batch.nextCursor()).isNull();
        assertThat(batch.hasMore()).isFalse();
    }

    @Test
    void applyDelegatesExactIdsCutoffAndNowToFileLifecycleAndReturnsUnboundCount() {
        when(lifecycle.expireActiveBindings(101L, 1L, "CONTRACT_TEMPLATE_PREVIEW", "CONTRACT_TEMPLATE_PREVIEW", CUTOFF, List.of(8002L, 8003L, 8002L), "async-job:9901", NOW)).thenReturn(2);

        RetentionMutationResult result = contributor.apply(
                context(),
                RetentionAction.DELETE,
                List.of(8002L, 8003L, 8002L)
        );

        assertThat(result).isEqualTo(RetentionMutationResult.deleted(2));
        ArgumentCaptor<List<Long>> ids = ArgumentCaptor.forClass(List.class);
        verify(lifecycle).expireActiveBindings(org.mockito.ArgumentMatchers.eq(101L), org.mockito.ArgumentMatchers.eq(1L), org.mockito.ArgumentMatchers.eq("CONTRACT_TEMPLATE_PREVIEW"), org.mockito.ArgumentMatchers.eq("CONTRACT_TEMPLATE_PREVIEW"), org.mockito.ArgumentMatchers.eq(CUTOFF), ids.capture(), org.mockito.ArgumentMatchers.eq("async-job:9901"), org.mockito.ArgumentMatchers.eq(NOW));
        assertThat(ids.getValue()).containsExactly(8002L, 8003L, 8002L);
    }

    @Test
    void rejectsInvalidLimitWrongActionAndEmptyApplyWithoutTouchingFileLifecycle() {
        assertThatThrownBy(() -> contributor.findCandidates(context(), null, 0))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> contributor.apply(context(), null, List.of(8002L)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> contributor.apply(context(), RetentionAction.DELETE, List.of()))
                .isInstanceOf(IllegalArgumentException.class);

        verifyNoInteractions(lifecycle);
    }

    private static RetentionCleanupContext context() {
        return new RetentionCleanupContext(101L, 1L, 9901L, NOW, CUTOFF, false, io.saasforge.retention.core.RetentionResourceScope.APP);
    }
}
