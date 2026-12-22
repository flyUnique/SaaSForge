package io.saasforge.bi.adapter.retention;

import io.saasforge.bi.application.export.BiExportBindingRef;
import io.saasforge.file.application.DeleteInternalFilesCommand;
import io.saasforge.file.application.FileApplicationService;
import io.saasforge.file.domain.FileActorType;
import io.saasforge.file.domain.FileBinding;
import io.saasforge.file.domain.FileVisibility;
import io.saasforge.file.port.FileRepository;
import io.saasforge.retention.core.RetentionAction;
import io.saasforge.retention.core.RetentionCandidateBatch;
import io.saasforge.retention.core.RetentionCleanupContext;
import io.saasforge.retention.core.RetentionCursor;
import io.saasforge.retention.core.RetentionMutationResult;
import io.saasforge.security.PrincipalType;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class BiDashboardExportRetentionContributorTest {

    private static final Long TENANT_ID = 9L;
    private static final Instant NOW = Instant.parse("2026-08-13T10:00:00Z");
    private static final Instant CUTOFF = NOW.minus(Duration.ofHours(1));

    private final FileRepository repository = mock(FileRepository.class);
    private final FileApplicationService files = mock(FileApplicationService.class);
    private final BiDashboardExportRetentionContributor contributor =
            new BiDashboardExportRetentionContributor(
                    repository, files, appId -> new io.saasforge.security.AppContext(1L, "app-one", "App One", 0L));

    @Test
    void findsOneHourOldDashboardExportBindingsWithStableIdCursor() {
        FileBinding oldExport = binding(10L, 100L, CUTOFF.minusSeconds(1));
        when(repository.findActiveBindingsByBizTypeBefore(TENANT_ID, 1L, "BI_DASHBOARD_EXPORT", CUTOFF, 5L, 20))
                .thenReturn(List.of(oldExport));

        RetentionCandidateBatch batch = contributor.findCandidates(
                context(), new RetentionCursor(CUTOFF.minusSeconds(30), 5L), 20);

        assertThat(contributor.targetCode()).isEqualTo("bi-dashboard-export");
        assertThat(contributor.policy().action()).isEqualTo(RetentionAction.DELETE);
        assertThat(contributor.policy().defaultAge()).isEqualTo(Duration.ofHours(1));
        assertThat(contributor.policy().minimumAge()).isEqualTo(Duration.ofHours(1));
        assertThat(batch.candidates()).singleElement().satisfies(candidate -> {
            assertThat(candidate.resourceId()).isEqualTo(10L);
            assertThat(candidate.action()).isEqualTo(RetentionAction.DELETE);
            assertThat(candidate.eligibleAt()).isEqualTo(oldExport.boundAt());
        });
        assertThat(batch.nextCursor()).isEqualTo(new RetentionCursor(oldExport.boundAt(), 10L));
    }

    @Test
    void deletesMatchedExportBizRefsThroughFileApplicationServiceOnly() {
        FileBinding oldExport = binding(10L, 100L, CUTOFF.minusSeconds(1));
        when(repository.findBindingsByIds(TENANT_ID, 1L, Set.of(10L))).thenReturn(List.of(oldExport));

        RetentionMutationResult result = contributor.apply(
                context(), RetentionAction.DELETE, List.of(10L));

        assertThat(result.deletedCount()).isEqualTo(1);
        ArgumentCaptor<DeleteInternalFilesCommand> command =
                ArgumentCaptor.forClass(DeleteInternalFilesCommand.class);
        verify(files).deleteInternal(command.capture(), org.mockito.ArgumentMatchers.any());
        assertThat(command.getValue()).satisfies(value -> {
            assertThat(value.tenantId()).isEqualTo(TENANT_ID);
            assertThat(value.bizType()).isEqualTo("BI_DASHBOARD_EXPORT");
            assertThat(value.bizId()).isEqualTo(oldExport.bizId());
            assertThat(value.bizRoles()).containsExactly("csv");
            assertThat(value.reason()).isEqualTo("bi_dashboard_export_retention");
        });
    }

    private static RetentionCleanupContext context() {
        return new RetentionCleanupContext(TENANT_ID, 1L, 991L, NOW, CUTOFF, false, io.saasforge.retention.core.RetentionResourceScope.APP);
    }

    private static FileBinding binding(Long bindingId, Long fileId, Instant boundAt) {
        return new FileBinding(bindingId, TENANT_ID, 1L, fileId, "BI_DASHBOARD_EXPORT", new BiExportBindingRef(
                        100L, PrincipalType.SYS_USER, 17L, boundAt.plus(Duration.ofHours(1)))
                        .encode(), "csv", FileVisibility.INTERNAL, 0, FileActorType.SYS_USER, 17L, boundAt, null, null, null, null, null);
    }
}
