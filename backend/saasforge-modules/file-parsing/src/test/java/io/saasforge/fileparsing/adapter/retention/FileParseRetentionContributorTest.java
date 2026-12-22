package io.saasforge.fileparsing.adapter.retention;

import io.saasforge.file.application.DeleteExclusiveInternalArtifactsCommand;
import io.saasforge.file.application.InternalArtifactApplicationService;
import io.saasforge.fileparsing.adapter.persistence.mybatis.FileParseStageReceiptMapper;
import io.saasforge.retention.core.RetentionAction;
import io.saasforge.retention.core.RetentionCandidate;
import io.saasforge.retention.core.RetentionCandidateBatch;
import io.saasforge.retention.core.RetentionCleanupContext;
import io.saasforge.retention.core.RetentionCursor;
import io.saasforge.retention.core.RetentionMutationResult;
import io.saasforge.retention.core.RetentionPolicyView;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class FileParseRetentionContributorTest {

    private static final Instant NOW = Instant.parse("2026-08-24T02:00:00Z");
    private static final Instant CUTOFF = Instant.parse("2026-07-25T02:00:00Z");
    private static final Instant CURSOR_TIME = Instant.parse("2026-07-24T02:00:00Z");

    private final FileParseStageReceiptMapper receiptMapper = mock(FileParseStageReceiptMapper.class);
    private final InternalArtifactApplicationService internalArtifacts =
            mock(InternalArtifactApplicationService.class);

    @Test
    void artifactPolicyUsesTheAcceptedProfileDeadlineForTerminalDerivedArtifacts() {
        FileParseArtifactRetentionContributor contributor = new FileParseArtifactRetentionContributor(
                receiptMapper,
                internalArtifacts
        );

        assertThat(contributor.targetCode()).isEqualTo("file-parse-artifact");
        assertThat(contributor.resourceTargetCode()).isEqualTo("file-parse-request");
        assertThat(contributor.order()).isEqualTo(270);
        assertThat(contributor.policy()).isEqualTo(new RetentionPolicyView(
                "file-parse-artifact",
                270,
                RetentionAction.DELETE,
                Duration.ofDays(7),
                Duration.ofDays(1),
                true
        ));
    }

    @Test
    void artifactFindCandidatesUsesOnlyTerminalRequestsWithDerivedOutputRefs() {
        when(receiptMapper.findArtifactRetentionCandidates(7L, 1L, CUTOFF, CURSOR_TIME, 101L, 2))
                .thenReturn(List.of(
                        new FileParseRetentionCandidateRow(102L, Instant.parse("2026-08-16T03:00:00Z")),
                        new FileParseRetentionCandidateRow(103L, Instant.parse("2026-08-16T04:00:00Z"))
                ));
        FileParseArtifactRetentionContributor contributor = new FileParseArtifactRetentionContributor(
                receiptMapper,
                internalArtifacts
        );

        RetentionCandidateBatch batch = contributor.findCandidates(
                context(CUTOFF, false),
                new RetentionCursor(CURSOR_TIME, 101L),
                2
        );

        assertThat(batch.candidates()).containsExactly(
                new RetentionCandidate(102L, RetentionAction.DELETE, Instant.parse("2026-08-16T03:00:00Z")),
                new RetentionCandidate(103L, RetentionAction.DELETE, Instant.parse("2026-08-16T04:00:00Z"))
        );
        assertThat(batch.nextCursor()).isEqualTo(new RetentionCursor(Instant.parse("2026-08-16T04:00:00Z"), 103L));
        assertThat(batch.hasMore()).isTrue();
    }

    @Test
    void artifactApplyDeletesOnlyDerivedInternalArtifactRolesThenClearsOutputRefs() {
        when(receiptMapper.lockArtifactRetentionRequests(7L, 1L, CUTOFF, List.of(101L))).thenReturn(List.of(101L));
        when(receiptMapper.clearOutputArtifactRefs(7L, 1L, CUTOFF, List.of(101L))).thenReturn(1);
        FileParseArtifactRetentionContributor contributor = new FileParseArtifactRetentionContributor(
                receiptMapper,
                internalArtifacts
        );

        RetentionMutationResult result = contributor.apply(
                context(CUTOFF, false),
                RetentionAction.DELETE,
                List.of(101L)
        );

        assertThat(result).isEqualTo(RetentionMutationResult.deleted(1));
        ArgumentCaptor<DeleteExclusiveInternalArtifactsCommand> command =
                ArgumentCaptor.forClass(DeleteExclusiveInternalArtifactsCommand.class);
        InOrder inOrder = inOrder(internalArtifacts, receiptMapper);
        inOrder.verify(receiptMapper).lockArtifactRetentionRequests(7L, 1L, CUTOFF, List.of(101L));
        inOrder.verify(internalArtifacts).deleteExclusive(command.capture());
        inOrder.verify(receiptMapper).clearOutputArtifactRefs(7L, 1L, CUTOFF, List.of(101L));
        inOrder.verify(receiptMapper).clearFailedDiagnosticRefs(7L,1L,List.of(101L));
        inOrder.verify(receiptMapper).clearDiagnosticRelations(7L,1L,List.of(101L));
        inOrder.verify(receiptMapper).clearDiagnosticArtifacts(7L,1L,List.of(101L));
        assertThat(command.getValue().tenantId()).isEqualTo(7L);
        assertThat(command.getValue().bizType()).isEqualTo("FILE_PARSE_REQUEST");
        assertThat(command.getValue().bizId()).isEqualTo("101");
        assertThat(command.getValue().artifactRoles()).containsExactlyInAnyOrderElementsOf(Set.of(
                "ARCHIVE_MEMBER",
                "PREPROCESS_PAGE",
                "NATIVE_TEXT",
                "OCR_RAW",
                "AI_RAW",
                "EXTRACTED_JSON",
                "EVIDENCE"
        ));
        assertThat(command.getValue().artifactRoles()).doesNotContain("INPUT");
    }

    @Test
    void artifactApplyHonorsDryRunAndRejectsWrongActionOrEmptyResourceIds() {
        FileParseArtifactRetentionContributor contributor = new FileParseArtifactRetentionContributor(
                receiptMapper,
                internalArtifacts
        );

        assertThat(contributor.apply(context(CUTOFF, true), RetentionAction.DELETE, List.of(101L)))
                .isEqualTo(RetentionMutationResult.deleted(0));
        assertThatThrownBy(() -> contributor.apply(context(CUTOFF, false), null, List.of(101L)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> contributor.apply(context(CUTOFF, false), RetentionAction.DELETE, List.of()))
                .isInstanceOf(IllegalArgumentException.class);

        verifyNoInteractions(internalArtifacts, receiptMapper);
    }

    private static RetentionCleanupContext context(Instant cutoff, boolean dryRun) {
        return new RetentionCleanupContext(7L, 1L, 9901L, NOW, cutoff, dryRun, io.saasforge.retention.core.RetentionResourceScope.APP);
    }
    @org.junit.jupiter.api.Test
    void flowRetentionUsesOwnerDeadlineWithoutAddingAnExtraAgeAndDryRunCannotDeleteFacts() {
        var store=org.mockito.Mockito.mock(io.saasforge.fileparsing.adapter.toolflow.retention.FileParseFlowRetentionContributor.Store.class);
        var contributor=new io.saasforge.fileparsing.adapter.toolflow.retention.FileParseFlowRetentionContributor(store);
        org.assertj.core.api.Assertions.assertThat(contributor.policy().defaultAge()).isEqualTo(java.time.Duration.ZERO);
        org.assertj.core.api.Assertions.assertThat(contributor.order()).isLessThan(270);
        var context=new io.saasforge.retention.core.RetentionCleanupContext(7L,10L,99L,java.time.Instant.EPOCH,java.time.Instant.EPOCH,true,io.saasforge.retention.core.RetentionResourceScope.APP);
        org.assertj.core.api.Assertions.assertThat(contributor.apply(context,io.saasforge.retention.core.RetentionAction.DELETE,java.util.List.of(100L)).deletedCount()).isZero();
        org.mockito.Mockito.verifyNoInteractions(store);
    }

}
