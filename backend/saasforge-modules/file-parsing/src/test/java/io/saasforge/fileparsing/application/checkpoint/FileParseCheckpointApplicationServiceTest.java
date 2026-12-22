package io.saasforge.fileparsing.application.checkpoint;

import io.saasforge.fileparsing.AsyncJobSnapshots;
import io.saasforge.fileparsing.application.flow.FileParseDocumentRouter;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobControlService;
import io.saasforge.asynctask.core.AsyncJobPage;
import io.saasforge.asynctask.core.AsyncJobPageQuery;
import io.saasforge.asynctask.core.AsyncJobRequester;
import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.fileparsing.core.business.FileParseBusinessAction;
import io.saasforge.fileparsing.core.business.FileParseBusinessHandler;
import io.saasforge.fileparsing.core.business.FileParseBusinessHandlerRegistry;
import io.saasforge.fileparsing.core.business.FileParseBusinessReference;
import io.saasforge.fileparsing.core.request.FileParseRequestStatus;
import io.saasforge.fileparsing.core.request.FileParseSubmissionMode;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.stage.FileParseStageReceiptStatus;
import io.saasforge.fileparsing.core.workspace.FileParseArtifact;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;
import io.saasforge.fileparsing.core.workspace.FileParseCheckpoint;
import io.saasforge.fileparsing.core.workspace.FileParseCheckpointState;
import io.saasforge.fileparsing.core.workspace.FileParseCheckpointType;
import io.saasforge.fileparsing.core.workspace.FileParseGroup;
import io.saasforge.fileparsing.core.workspace.FileParseGroupItem;
import io.saasforge.fileparsing.core.workspace.FileParseGroupState;
import io.saasforge.fileparsing.port.FileParseArtifactRepository;
import io.saasforge.fileparsing.port.FileParseCheckpointRepository;
import io.saasforge.fileparsing.port.FileParseGroupRepository;
import io.saasforge.fileparsing.port.FileParseRequestRepository;
import io.saasforge.fileparsing.port.FileParseRequestSnapshot;
import io.saasforge.fileparsing.port.FileParseStageReceiptRepository;
import io.saasforge.security.AppContext;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityDataScope;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class FileParseCheckpointApplicationServiceTest {

    private static final ObjectMapper OBJECT_MAPPER = new tools.jackson.databind.json.JsonMapper();
    private static final Instant NOW = Instant.parse("2026-09-01T02:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);
    private static final String DIGEST = "abcdefabcdefabcdefabcdefabcdefabcdefabcdefabcdefabcdefabcdefabcd";

    @Test
    void confirmsRouteWithoutSucceedingParkedRouteAttempt() {
        Fixture fixture = fixtureWithCheckpoint(routeCheckpoint());
        FileParseCheckpointView view = fixture.service().confirmRoute(
                routeCommand(context(), 3L, Map.of(701L, "format-2")));

        assertThat(view.checkpointType()).isEqualTo(FileParseCheckpointType.ROUTE_CONFIRMATION);
        assertThat(view.state()).isEqualTo(FileParseCheckpointState.CONFIRMED);
        assertThat(view.safeSummary()).containsEntry("releaseDigest", DIGEST)
                .containsEntry("evidenceDigests", Map.of("701", DIGEST));
        assertThat(resolutionSummary(fixture)).containsEntry("selectedRoutes", Map.of("701", "format-2"))
                .containsEntry("reason", "Compared with the published sample")
                .containsEntry("actorId", "501");
        assertThat(fixture.requests().request.status()).isEqualTo(FileParseRequestStatus.PROCESSING);
        assertThat(fixture.requests().request.currentStageCode()).isEqualTo(FileParseStageCode.ROUTE);
        assertThat(fixture.requests().request.activeCheckpointId()).isNull();
        assertThat(fixture.jobs().job.status()).isEqualTo(AsyncJobStatus.PENDING);
        verify(fixture.receipts()).resolveWaitingConfirmation(
                7L, 1L, 301L, 401L, FileParseStageCode.ROUTE, 3, 1,
                FileParseStageReceiptStatus.CANCELLED, NOW);
        verify(fixture.receipts(), never()).resolveWaitingConfirmation(
                7L, 1L, 301L, 401L, FileParseStageCode.ROUTE, 3, 1,
                FileParseStageReceiptStatus.SUCCEEDED, NOW);
    }

    @Test
    void deniedTargetLeavesCheckpointAndJobWaiting() {
        Fixture fixture = fixtureWithCheckpoint(routeCheckpoint());
        var router = mock(FileParseDocumentRouter.class);
        fixture.service().withDocumentRouter(() -> router);
        doThrow(new SecurityException("target denied"))
                .when(router).requireConfirmationAccess(any(), any(), any(), eq(Set.of("format-2")), any());
        assertThatThrownBy(() -> fixture.service().confirmRoute(
                routeCommand(context(), 3L, Map.of(701L, "format-2"))))
                .isInstanceOf(SecurityException.class).hasMessage("target denied");
        assertThat(fixture.checkpoints().checkpoint.state()).isEqualTo(FileParseCheckpointState.OPEN);
        assertThat(fixture.jobs().job.status()).isEqualTo(AsyncJobStatus.WAITING_INPUT);
        assertThat(fixture.trigger().triggeredJobIds).isEmpty();
    }

    @Test
    void refusesGenericConfirmationForRouteCheckpoint() {
        Fixture fixture = fixtureWithCheckpoint(routeCheckpoint());
        assertThatThrownBy(() -> fixture.service().confirm(new ConfirmFileParseCheckpointCommand(
                context(), 301L, 601L, 3L, List.of(), List.of(), List.of(), null)))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("route confirmation");
        assertThat(fixture.checkpoints().checkpoint.state()).isEqualTo(FileParseCheckpointState.OPEN);
        assertThat(fixture.trigger().triggeredJobIds).isEmpty();
    }

    @Test
    void rejectsASelectionOutsideTheCheckpointOptionsBeforeRequeueing() {
        Fixture fixture = fixtureWithCheckpoint(routeCheckpoint());
        assertThatThrownBy(() -> fixture.service().confirmRoute(
                routeCommand(context(), 3L, Map.of(701L, "unpublished-format"))))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("available route choices");
        assertThatThrownBy(() -> fixture.service().confirmRoute(
                routeCommand(context(), 3L, Map.of(702L, "format-1"))))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("exactly");
        assertThat(fixture.checkpoints().checkpoint.state()).isEqualTo(FileParseCheckpointState.OPEN);
        assertThat(fixture.trigger().triggeredJobIds).isEmpty();
    }

    @Test
    void rejectsStaleAndOutOfScopeRouteConfirmation() {
        Fixture fixture = fixtureWithCheckpoint(routeCheckpoint());
        assertThatThrownBy(() -> fixture.service().confirmRoute(
                routeCommand(context(), 2L, Map.of(701L, "format-1"))))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("version changed");
        assertThatThrownBy(() -> fixture.service().confirmRoute(
                routeCommand(context(7L, 2L), 3L, Map.of(701L, "format-1"))))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("not found");
        assertThatThrownBy(() -> fixture.service().confirmRoute(
                routeCommand(context(8L, 1L), 3L, Map.of(701L, "format-1"))))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("not found");
        assertThat(fixture.checkpoints().checkpoint.state()).isEqualTo(FileParseCheckpointState.OPEN);
        assertThat(fixture.trigger().triggeredJobIds).isEmpty();
    }

    private static ConfirmFileParseRouteCommand routeCommand(
            SecurityContext context, long version, Map<Long, String> selectedRoutes
    ) {
        return new ConfirmFileParseRouteCommand(
                context, 301L, 601L, version, selectedRoutes, "Compared with the published sample");
    }

    @Test
    void confirmsNewSplitGroupsAndRetiresOriginalGroup() {
        Fixture f = fixtureWithCheckpoint(preprocessCheckpoint());
        f.service().continueAfterPreprocess(new ConfirmFileParseCheckpointCommand(context(), 301L, 601L, 3L,
                List.of(new ConfirmFileParseCheckpointCommand.ConfirmedGroup("split-1", List.of(102L)),
                        new ConfirmFileParseCheckpointCommand.ConfirmedGroup("split-2", List.of(101L))),
                List.of(102L, 101L), List.of(), null));
        assertThat(f.groups().findByGroupCode(7L, 1L, 301L, "group-1").orElseThrow().state())
                .isEqualTo(FileParseGroupState.REJECTED);
        assertThat(f.groups().findByRequestId(7L, 1L, 301L).stream()
                .filter(g -> g.state() == FileParseGroupState.CONFIRMED).toList())
                .extracting(FileParseGroup::groupCode).containsExactly("split-1", "split-2");
        assertThat(f.groups().items).extracting(FileParseGroupItem::artifactId).containsExactly(102L, 101L);
    }

    @Test
    void rejectsPageAssignedToMultipleGroupsBeforeMutatingCheckpoint() {
        Fixture f = fixtureWithCheckpoint(preprocessCheckpoint());
        assertThatThrownBy(() -> f.service().continueAfterPreprocess(new ConfirmFileParseCheckpointCommand(
                context(), 301L, 601L, 3L,
                List.of(new ConfirmFileParseCheckpointCommand.ConfirmedGroup("group-1", List.of(101L)),
                        new ConfirmFileParseCheckpointCommand.ConfirmedGroup("split-2", List.of(101L))),
                List.of(), List.of(), null)))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("multiple groups");
        assertThat(f.checkpoints().checkpoint.state()).isEqualTo(FileParseCheckpointState.OPEN);
    }

    @Test
    void confirmCheckpointUpdatesGroupsClosesCheckpointAndContinuesJob() {
        Fixture fixture = fixture();
        FileParseCheckpointApplicationService service = fixture.service();

        FileParseCheckpointView view = service.confirm(new ConfirmFileParseCheckpointCommand(
                context(),
                301L,
                601L,
                3L,
                List.of(new ConfirmFileParseCheckpointCommand.ConfirmedGroup("group-1", List.of(101L, 102L))),
                List.of(101L, 102L),
                List.of("risk:low-confidence"),
                "operator confirmed"
        ));

        verify(fixture.handler()).requireAccess(any(), eq(new FileParseBusinessReference("ORDER", "INV-1")),
                eq(FileParseBusinessAction.OPERATE));
        assertThat(view.state()).isEqualTo(FileParseCheckpointState.CONFIRMED);
        assertThat(view.versionNo()).isEqualTo(4L);
        assertThat(fixture.requests().request.status()).isEqualTo(FileParseRequestStatus.PROCESSING);
        assertThat(fixture.requests().request.activeCheckpointId()).isNull();
        assertThat(fixture.requests().request.currentStageCode()).isEqualTo(FileParseStageCode.EXTRACT);
        assertThat(fixture.checkpoints().checkpoint.state()).isEqualTo(FileParseCheckpointState.CONFIRMED);
        assertThat(fixture.jobs().job.status()).isEqualTo(AsyncJobStatus.PENDING);
        verify(fixture.receipts()).resolveWaitingConfirmation(
                7L,
                1L,
                301L,
                401L,
                FileParseStageCode.EXTRACT,
                3,
                1,
                FileParseStageReceiptStatus.SUCCEEDED,
                NOW
        );
        assertThat(fixture.trigger().triggeredJobIds).containsExactly(401L);
        assertThat(fixture.groups().group.state()).isEqualTo(FileParseGroupState.CONFIRMED);
        assertThat(fixture.groups().items)
                .extracting(FileParseGroupItem::artifactId)
                .containsExactly(101L, 102L);
        assertThat(resolutionSummary(fixture))
                .containsEntry("decision", "CONFIRMED")
                .containsEntry("actorType", "SYS_USER")
                .containsEntry("actorId", "501")
                .containsEntry("resolvedAt", NOW.toString())
                .containsEntry("comment", "operator confirmed")
                .containsEntry("riskAcknowledgements", List.of("risk:low-confidence"))
                .containsEntry("confirmedArtifactOrder", List.of("101", "102"));
    }

    @Test
    void continueAfterPreprocessCheckpointClosesCheckpointAndContinuesJob() {
        Fixture fixture = fixtureWithCheckpoint(preprocessCheckpoint());
        FileParseCheckpointApplicationService service = fixture.service();

        FileParseCheckpointView view = service.continueAfterPreprocess(new ConfirmFileParseCheckpointCommand(
                context(),
                301L,
                601L,
                3L,
                List.of(new ConfirmFileParseCheckpointCommand.ConfirmedGroup("group-1", List.of(101L, 102L))),
                List.of(101L, 102L),
                List.of(),
                "continue full parse"
        ));

        verify(fixture.handler()).requireAccess(any(), eq(new FileParseBusinessReference("ORDER", "INV-1")),
                eq(FileParseBusinessAction.OPERATE));
        assertThat(view.state()).isEqualTo(FileParseCheckpointState.CONFIRMED);
        assertThat(fixture.requests().request.status()).isEqualTo(FileParseRequestStatus.PROCESSING);
        assertThat(fixture.requests().request.activeCheckpointId()).isNull();
        assertThat(fixture.requests().request.currentStageCode()).isEqualTo(FileParseStageCode.PREPROCESS);
        assertThat(fixture.checkpoints().checkpoint.state()).isEqualTo(FileParseCheckpointState.CONFIRMED);
        assertThat(fixture.jobs().job.status()).isEqualTo(AsyncJobStatus.PENDING);
        verify(fixture.receipts()).resolveWaitingConfirmation(
                7L,
                1L,
                301L,
                401L,
                FileParseStageCode.PREPROCESS,
                3,
                1,
                FileParseStageReceiptStatus.SUCCEEDED,
                NOW
        );
        assertThat(fixture.trigger().triggeredJobIds).containsExactly(401L);
        assertThat(fixture.groups().group.state()).isEqualTo(FileParseGroupState.CONFIRMED);
    }

    @Test
    void continueAfterPreprocessRejectsNonPreprocessCheckpointBeforeMutatingState() {
        Fixture fixture = fixture();
        FileParseCheckpointApplicationService service = fixture.service();

        assertThatThrownBy(() -> service.continueAfterPreprocess(new ConfirmFileParseCheckpointCommand(
                context(),
                301L,
                601L,
                3L,
                List.of(new ConfirmFileParseCheckpointCommand.ConfirmedGroup("group-1", List.of(101L, 102L))),
                List.of(101L, 102L),
                List.of(),
                "wrong stage"
        )))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("preprocess checkpoint");

        assertThat(fixture.checkpoints().checkpoint.state()).isEqualTo(FileParseCheckpointState.OPEN);
        assertThat(fixture.requests().request.status()).isEqualTo(FileParseRequestStatus.WAITING_CONFIRMATION);
        assertThat(fixture.jobs().job.status()).isEqualTo(AsyncJobStatus.WAITING_INPUT);
        assertThat(fixture.trigger().triggeredJobIds).isEmpty();
    }

    @Test
    void confirmCheckpointRejectsExpiredDeadlineBeforeMutatingState() {
        Fixture fixture = fixtureWithCheckpoint(openCheckpoint(
                Map.of("checkpointType", "GROUP_CONFIRMATION", "groupCount", 1),
                NOW.minus(Duration.ofSeconds(1))
        ));
        FileParseCheckpointApplicationService service = fixture.service();

        assertThatThrownBy(() -> service.confirm(new ConfirmFileParseCheckpointCommand(
                context(),
                301L,
                601L,
                3L,
                List.of(new ConfirmFileParseCheckpointCommand.ConfirmedGroup("group-1", List.of(101L, 102L))),
                List.of(101L, 102L),
                List.of(),
                "too late"
        )))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("checkpoint deadline");

        assertThat(fixture.checkpoints().checkpoint.state()).isEqualTo(FileParseCheckpointState.OPEN);
        assertThat(fixture.requests().request.status()).isEqualTo(FileParseRequestStatus.WAITING_CONFIRMATION);
        assertThat(fixture.jobs().job.status()).isEqualTo(AsyncJobStatus.WAITING_INPUT);
        assertThat(fixture.trigger().triggeredJobIds).isEmpty();
    }

    @Test
    void confirmCheckpointRejectsExpiredAsyncJobBeforeMutatingState() {
        Fixture fixture = fixtureWithJob(job(
                AsyncJobStatus.WAITING_INPUT,
                NOW.minus(Duration.ofSeconds(1))
        ));
        FileParseCheckpointApplicationService service = fixture.service();

        assertThatThrownBy(() -> service.confirm(new ConfirmFileParseCheckpointCommand(
                context(),
                301L,
                601L,
                3L,
                List.of(new ConfirmFileParseCheckpointCommand.ConfirmedGroup("group-1", List.of(101L, 102L))),
                List.of(101L, 102L),
                List.of(),
                "job timeout"
        )))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("async job input deadline");

        assertThat(fixture.checkpoints().checkpoint.state()).isEqualTo(FileParseCheckpointState.OPEN);
        assertThat(fixture.requests().request.status()).isEqualTo(FileParseRequestStatus.WAITING_CONFIRMATION);
        assertThat(fixture.jobs().job.status()).isEqualTo(AsyncJobStatus.WAITING_INPUT);
        assertThat(fixture.trigger().triggeredJobIds).isEmpty();
    }

    @Test
    void confirmCheckpointRejectsStaleCheckpointVersionBeforeMutatingState() {
        Fixture fixture = fixture();
        FileParseCheckpointApplicationService service = fixture.service();

        assertThatThrownBy(() -> service.confirm(new ConfirmFileParseCheckpointCommand(
                context(),
                301L,
                601L,
                2L,
                List.of(),
                List.of(),
                List.of(),
                "stale"
        )))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("checkpoint version");

        assertThat(fixture.checkpoints().checkpoint.state()).isEqualTo(FileParseCheckpointState.OPEN);
        assertThat(fixture.requests().request.status()).isEqualTo(FileParseRequestStatus.WAITING_CONFIRMATION);
        assertThat(fixture.jobs().job.status()).isEqualTo(AsyncJobStatus.WAITING_INPUT);
        assertThat(fixture.trigger().triggeredJobIds).isEmpty();
    }

    @Test
    void confirmCheckpointRequiresBusinessOperateAccessBeforeContinuingJob() {
        Fixture fixture = fixture();
        doThrow(new IllegalStateException("missing handler operate")).when(fixture.handler())
                .requireAccess(any(), any(), eq(FileParseBusinessAction.OPERATE));
        FileParseCheckpointApplicationService service = fixture.service();

        assertThatThrownBy(() -> service.confirm(new ConfirmFileParseCheckpointCommand(
                context(),
                301L,
                601L,
                3L,
                List.of(),
                List.of(),
                List.of(),
                "denied"
        )))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("missing handler operate");

        assertThat(fixture.checkpoints().checkpoint.state()).isEqualTo(FileParseCheckpointState.OPEN);
        assertThat(fixture.jobs().job.status()).isEqualTo(AsyncJobStatus.WAITING_INPUT);
        assertThat(fixture.trigger().triggeredJobIds).isEmpty();
    }

    @Test
    void confirmCheckpointRejectsCrossRequestArtifactBeforeClosingCheckpoint() {
        Fixture fixture = fixtureWithArtifacts(List.of(artifact(101L, 301L), artifact(999L, 302L)));
        FileParseCheckpointApplicationService service = fixture.service();

        assertThatThrownBy(() -> service.confirm(new ConfirmFileParseCheckpointCommand(
                context(),
                301L,
                601L,
                3L,
                List.of(new ConfirmFileParseCheckpointCommand.ConfirmedGroup("group-1", List.of(101L, 999L))),
                List.of(101L, 999L),
                List.of(),
                "cross request"
        )))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("artifact");

        assertThat(fixture.checkpoints().checkpoint.state()).isEqualTo(FileParseCheckpointState.OPEN);
        assertThat(fixture.groups().items).isEmpty();
        assertThat(fixture.trigger().triggeredJobIds).isEmpty();
    }

    @Test
    void rejectCheckpointUsesFailedDispositionAndPersistsSafeResolutionSummary() {
        Fixture fixture = fixtureWithCheckpoint(openCheckpoint(
                Map.of(
                        "checkpointType", "GROUP_CONFIRMATION",
                        "groupCount", 1,
                        "checkpointRejectionStatus", "FAILED"
                ),
                NOW.plus(Duration.ofMinutes(30))
        ));
        FileParseCheckpointApplicationService service = fixture.service();

        FileParseCheckpointView view = service.reject(new RejectFileParseCheckpointCommand(
                context(),
                301L,
                601L,
                3L,
                "WRONG_GROUPING",
                "manual rejected"
        ));

        assertThat(view.state()).isEqualTo(FileParseCheckpointState.REJECTED);
        assertThat(fixture.requests().request.status()).isEqualTo(FileParseRequestStatus.FAILED);
        assertThat(fixture.requests().request.activeCheckpointId()).isNull();
        assertThat(fixture.jobs().job.status()).isEqualTo(AsyncJobStatus.CANCELLED);
        verify(fixture.receipts()).resolveWaitingConfirmation(
                7L,
                1L,
                301L,
                401L,
                FileParseStageCode.EXTRACT,
                3,
                1,
                FileParseStageReceiptStatus.CANCELLED,
                NOW
        );
        assertThat(resolutionSummary(fixture))
                .containsEntry("decision", "REJECTED")
                .containsEntry("reasonCode", "WRONG_GROUPING")
                .containsEntry("reason", "manual rejected")
                .containsEntry("requestTerminalStatus", "FAILED")
                .containsEntry("actorId", "501")
                .containsEntry("resolvedAt", NOW.toString());
    }

    @Test
    void rejectCheckpointClosesCheckpointCancelsRequestAndCancelsWaitingJob() {
        Fixture fixture = fixture();
        FileParseCheckpointApplicationService service = fixture.service();

        FileParseCheckpointView view = service.reject(new RejectFileParseCheckpointCommand(
                context(),
                301L,
                601L,
                3L,
                "WRONG_GROUPING",
                "manual rejected"
        ));

        verify(fixture.handler()).requireAccess(any(), eq(new FileParseBusinessReference("ORDER", "INV-1")),
                eq(FileParseBusinessAction.OPERATE));
        assertThat(view.state()).isEqualTo(FileParseCheckpointState.REJECTED);
        assertThat(fixture.checkpoints().checkpoint.state()).isEqualTo(FileParseCheckpointState.REJECTED);
        assertThat(fixture.requests().request.status()).isEqualTo(FileParseRequestStatus.CANCELLED);
        assertThat(fixture.requests().request.activeCheckpointId()).isNull();
        assertThat(fixture.jobs().job.status()).isEqualTo(AsyncJobStatus.CANCELLED);
        assertThat(fixture.trigger().triggeredJobIds).isEmpty();
    }

    private static Fixture fixture() {
        return fixtureWithArtifacts(List.of(artifact(101L, 301L), artifact(102L, 301L)));
    }

    private static Fixture fixtureWithArtifacts(List<FileParseArtifact> artifacts) {
        return fixtureWithArtifactsAndCheckpoint(artifacts, openCheckpoint());
    }

    private static Fixture fixtureWithCheckpoint(FileParseCheckpoint checkpoint) {
        return fixtureWithArtifactsAndCheckpoint(List.of(artifact(101L, 301L), artifact(102L, 301L)), checkpoint);
    }

    private static Fixture fixtureWithJob(AsyncJob job) {
        return fixtureWithArtifactsCheckpointAndJob(
                List.of(artifact(101L, 301L), artifact(102L, 301L)),
                openCheckpoint(),
                job
        );
    }

    private static Fixture fixtureWithArtifactsAndCheckpoint(List<FileParseArtifact> artifacts, FileParseCheckpoint checkpoint) {
        return fixtureWithArtifactsCheckpointAndJob(artifacts, checkpoint, job(AsyncJobStatus.WAITING_INPUT));
    }

    private static Fixture fixtureWithArtifactsCheckpointAndJob(
            List<FileParseArtifact> artifacts,
            FileParseCheckpoint checkpoint,
            AsyncJob job
    ) {
        InMemoryRequestRepository requests = new InMemoryRequestRepository(
                request(FileParseRequestStatus.WAITING_CONFIRMATION, checkpoint.stageCode()));
        InMemoryCheckpointRepository checkpoints = new InMemoryCheckpointRepository(checkpoint);
        InMemoryGroupRepository groups = new InMemoryGroupRepository(group());
        InMemoryArtifactRepository artifactRepository = new InMemoryArtifactRepository(artifacts);
        FileParseStageReceiptRepository receipts = mock(FileParseStageReceiptRepository.class);
        when(receipts.resolveWaitingConfirmation(
                7L,
                1L,
                301L,
                401L,
                checkpoint.stageCode(),
                checkpoint.stageOrder(),
                checkpoint.stageAttempt(),
                FileParseStageReceiptStatus.SUCCEEDED,
                NOW
        )).thenReturn(true);
        when(receipts.resolveWaitingConfirmation(
                7L,
                1L,
                301L,
                401L,
                checkpoint.stageCode(),
                checkpoint.stageOrder(),
                checkpoint.stageAttempt(),
                FileParseStageReceiptStatus.CANCELLED,
                NOW
        )).thenReturn(true);
        InMemoryAsyncJobRepository jobs = new InMemoryAsyncJobRepository(job);
        RecordingTrigger trigger = new RecordingTrigger();
        FileParseBusinessHandler handler = handler();
        Supplier<Long> ids = new SequentialIdSupplier(1001L);
        FileParseCheckpointApplicationService service = new FileParseCheckpointApplicationService(
                requests,
                checkpoints,
                groups,
                artifactRepository,
                receipts,
                jobs,
                new AsyncJobControlService(jobs, CLOCK, trigger),
                new FileParseBusinessHandlerRegistry(List.of(handler)),
                ids,
                CLOCK
        ).withDocumentRouter(() -> mock(FileParseDocumentRouter.class));
        return new Fixture(requests, checkpoints, groups, artifactRepository, receipts, jobs, trigger, handler, service);
    }

    private static FileParseBusinessHandler handler() {
        FileParseBusinessHandler handler = mock(FileParseBusinessHandler.class);
        when(handler.handlerCode()).thenReturn("invoice-handler");
        return handler;
    }

    private static FileParseRequestSnapshot request(FileParseRequestStatus status) {
        return request(status, FileParseStageCode.EXTRACT);
    }

    private static FileParseRequestSnapshot request(FileParseRequestStatus status, FileParseStageCode stageCode) {
        return new FileParseRequestSnapshot(
                301L,
                7L,
                1L,
                101L,
                201L,
                "invoice",
                "invoice-handler",
                "F001",
                DIGEST,
                "ORDER",
                "INV-1",
                401L,
                "idem-1",
                FileParseSubmissionMode.SINGLE_FILE,
                stageCode,
                1,
                2,
                1,
                0,
                0,
                0,
                status,
                "SYS_USER",
                501L,
                NOW,
                null,
                status.isTerminal() ? NOW : null,
                status == FileParseRequestStatus.WAITING_CONFIRMATION ? 601L : null,
                2L
        );
    }

    private static FileParseCheckpoint openCheckpoint() {
        return openCheckpoint(
                Map.of("checkpointType", "GROUP_CONFIRMATION", "groupCount", 1),
                NOW.plus(Duration.ofMinutes(30))
        );
    }

    private static FileParseCheckpoint preprocessCheckpoint() {
        return checkpoint(
                FileParseStageCode.PREPROCESS,
                Map.of("checkpointType", "GROUP_CONFIRMATION", "groupCount", 1),
                NOW.plus(Duration.ofMinutes(30))
        );
    }

    private static FileParseCheckpoint routeCheckpoint() {
        return checkpoint(FileParseStageCode.ROUTE, FileParseCheckpointType.ROUTE_CONFIRMATION,
                Map.of("choices", Map.of("701", List.of("format-1", "format-2")),
                        "releaseDigest", DIGEST, "evidenceDigests", Map.of("701", DIGEST)),
                NOW.plus(Duration.ofMinutes(30)));
    }

    private static FileParseCheckpoint openCheckpoint(Map<String, Object> safeSummary, Instant deadlineAt) {
        return checkpoint(FileParseStageCode.EXTRACT, safeSummary, deadlineAt);
    }

    private static FileParseCheckpoint checkpoint(
            FileParseStageCode stageCode,
            Map<String, Object> safeSummary,
            Instant deadlineAt
    ) {
        return checkpoint(stageCode, FileParseCheckpointType.GROUP_CONFIRMATION, safeSummary, deadlineAt);
    }

    private static FileParseCheckpoint checkpoint(
            FileParseStageCode stageCode,
            FileParseCheckpointType checkpointType,
            Map<String, Object> safeSummary,
            Instant deadlineAt
    ) {
        return new FileParseCheckpoint(
                601L,
                7L,
                1L,
                301L,
                401L,
                stageCode,
                3,
                1,
                checkpointType,
                FileParseCheckpointState.OPEN,
                json("""
                        {"status":"WAITING_CONFIRMATION"}
                        """),
                safeSummary,
                3L,
                deadlineAt,
                "SYSTEM",
                null,
                "managed-function:invoke-1",
                NOW.minus(Duration.ofMinutes(1)),
                null,
                null,
                null,
                null
        );
    }

    private static FileParseGroup group() {
        return new FileParseGroup(
                701L,
                7L,
                1L,
                301L,
                "group-1",
                "document",
                0,
                FileParseGroupState.DRAFT,
                new BigDecimal("0.80"),
                Map.of("pageCount", 2),
                5L,
                "SYSTEM",
                null,
                "managed-function:invoke-1",
                NOW.minus(Duration.ofMinutes(1)),
                "SYSTEM",
                null,
                "managed-function:invoke-1",
                NOW.minus(Duration.ofMinutes(1))
        );
    }

    private static FileParseArtifact artifact(Long artifactId, Long requestId) {
        return new FileParseArtifact(
                artifactId,
                7L,
                1L,
                requestId,
                801L,
                901L,
                FileParseArtifactRole.PREPROCESS_PAGE,
                "file-" + artifactId,
                "image/png",
                128L,
                DIGEST,
                0,
                "1",
                100,
                100,
                true,
                false,
                Map.of(),
                "SYSTEM",
                null,
                "processor:preprocess",
                NOW
        );
    }

    private static AsyncJob job(AsyncJobStatus status) {
        return job(status, NOW.plus(Duration.ofMinutes(15)));
    }

    private static AsyncJob job(AsyncJobStatus status, Instant timeoutAt) {
        return AsyncJob.rehydrate(
                7L,
                1L,
                401L,
                AsyncJobRequester.system(),
                "file_parse",
                "ORDER",
                "INV-1",
                Map.of("requestId", "301"),
                3,
                "idem-1",
                AsyncJobTriggerMode.SCHEDULED,
                0,
                timeoutAt,
                "trace-1",
                NOW,
                List.of(),
                status,
                1,
                20,
                "waiting for checkpoint",
                Map.of("checkpointId", "601"),
                null,
                NOW,
                null,
                null,
                NOW,
                1L
        );
    }

    private static SecurityContext context() {
        return context(7L, 1L);
    }

    private static SecurityContext context(long tenantId, long appId) {
        return new SecurityContext(
                new TenantContext(tenantId, "tenant-" + tenantId, "PLATFORM", "Tenant " + tenantId, 1L),
                new AppContext(appId, "app-" + appId, "App " + appId, 0L),
                Set.of(tenantId),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 501L, "Ada", "INTERNAL"),
                Set.of(),
                Set.of(),
                List.<SecurityDataScope>of(),
                null,
                Set.of(),
                Set.of(),
                "trace-1",
                AuthenticationMethod.BEARER,
                901L
        );
    }

    private static JsonNode json(String source) {
        try {
            return OBJECT_MAPPER.readTree(source);
        } catch (Exception exception) {
            throw new IllegalStateException(exception);
        }
    }

    @SuppressWarnings("unchecked")
    private static Map<Object, Object> resolutionSummary(Fixture fixture) {
        Object value = fixture.checkpoints().checkpoint.safeSummary().get("resolution");
        assertThat(value).isInstanceOf(Map.class);
        return (Map<Object, Object>) value;
    }

    private record Fixture(
            InMemoryRequestRepository requests,
            InMemoryCheckpointRepository checkpoints,
            InMemoryGroupRepository groups,
            InMemoryArtifactRepository artifacts,
            FileParseStageReceiptRepository receipts,
            InMemoryAsyncJobRepository jobs,
            RecordingTrigger trigger,
            FileParseBusinessHandler handler,
            FileParseCheckpointApplicationService service
    ) {
    }

    private static final class InMemoryRequestRepository implements FileParseRequestRepository {

        private FileParseRequestSnapshot request;

        private InMemoryRequestRepository(FileParseRequestSnapshot request) {
            this.request = request;
        }

        @Override
        public void save(FileParseRequestSnapshot request) {
            this.request = request;
        }

        @Override
        public Optional<io.saasforge.fileparsing.core.request.FileParseRequest> findById(
                Long tenantId,
                Long sourceAppId,
                Long requestId
        ) {
            return Optional.empty();
        }

        @Override
        public Optional<io.saasforge.fileparsing.core.request.FileParseRequest> findByIdForUpdate(
                Long tenantId,
                Long sourceAppId,
                Long requestId
        ) {
            return Optional.empty();
        }

        @Override
        public Optional<FileParseRequestSnapshot> findSnapshotById(Long tenantId, Long sourceAppId, Long requestId) {
            return matches(tenantId, sourceAppId, requestId) ? Optional.of(request) : Optional.empty();
        }

        @Override
        public Optional<FileParseRequestSnapshot> findSnapshotByIdForUpdate(Long tenantId, Long sourceAppId, Long requestId) {
            return findSnapshotById(tenantId, sourceAppId, requestId);
        }

        @Override
        public Optional<io.saasforge.fileparsing.core.request.FileParseRequest> findByIdempotencyKey(
                Long tenantId,
                Long sourceAppId,
                String profileCode,
                String idempotencyKey
        ) {
            return Optional.empty();
        }

        @Override
        public Optional<FileParseRequestSnapshot> findSnapshotByIdempotencyKey(
                Long tenantId,
                Long sourceAppId,
                String profileCode,
                String idempotencyKey
        ) {
            return Optional.empty();
        }

        @Override
        public boolean compareAndSetStatus(
                Long tenantId,
                Long sourceAppId,
                Long requestId,
                long expectedVersionNo,
                FileParseRequestStatus nextStatus,
                Instant now
        ) {
            return compareAndSetState(tenantId, sourceAppId, requestId, expectedVersionNo, nextStatus, null, null, now);
        }

        @Override
        public boolean compareAndSetState(
                Long tenantId,
                Long sourceAppId,
                Long requestId,
                long expectedVersionNo,
                FileParseRequestStatus nextStatus,
                FileParseStageCode currentStageCode,
                Long activeCheckpointId,
                Instant now
        ) {
            if (!matches(tenantId, sourceAppId, requestId) || request.versionNo() != expectedVersionNo) {
                return false;
            }
            request = new FileParseRequestSnapshot(
                    request.requestId(),
                    request.tenantId(),
                    request.sourceAppId(),
                    request.profileId(),
                    request.profileVersionId(),
                    request.profileCode(),
                    request.businessHandlerCode(),
                    request.inputFileCode(),
                    request.inputDigest(),
                    request.bizType(),
                    request.bizId(),
                    request.asyncJobId(),
                    request.idempotencyKey(),
                    request.submissionMode(),
                    currentStageCode,
                    request.inputItemCount(),
                    request.artifactCount(),
                    request.groupCount(),
                    request.candidateItemCount(),
                    request.blockingIssueCount(),
                    request.warningIssueCount(),
                    nextStatus,
                    request.requestedByType(),
                    request.requestedById(),
                    request.createdAt(),
                    nextStatus == FileParseRequestStatus.CANDIDATE_READY
                            || nextStatus == FileParseRequestStatus.PARTIALLY_READY ? now : request.candidateReadyAt(),
                    nextStatus.isTerminal() ? now : null,
                    activeCheckpointId,
                    request.versionNo() + 1
            );
            return true;
        }

        private boolean matches(Long tenantId, Long sourceAppId, Long requestId) {
            return request.tenantId().equals(tenantId)
                    && request.sourceAppId().equals(sourceAppId)
                    && request.requestId().equals(requestId);
        }

        @Override
        public java.util.List<io.saasforge.fileparsing.port.FileParseRequestSnapshot> findStatusSnapshots(
            Long tenantId, Long sourceAppId, String profileCode, String bizId,
            io.saasforge.fileparsing.core.business.FileParseBusinessReadScope scope, java.util.List<Long> requestIds
    ) {
            throw new AssertionError("Unused repository capability: findStatusSnapshots");
        }

        @Override
        public boolean markDetailStatusRevealed(Long tenantId, Long sourceAppId, Long requestId) {
            throw new AssertionError("Unused repository capability: markDetailStatusRevealed");
        }

        @Override
        public boolean resetForRetry(
            Long tenantId,
            Long sourceAppId,
            Long requestId,
            long expectedVersionNo,
            java.time.Instant now
    ) {
            throw new AssertionError("Unused repository capability: resetForRetry");
        }

        @Override
        public boolean compareAndSetStatus(
            Long tenantId,
            Long sourceAppId,
            Long requestId,
            long expectedVersionNo,
            io.saasforge.fileparsing.core.request.FileParseRequestStatus nextStatus,
            Long activeCheckpointId,
            java.time.Instant now
    ) {
            throw new AssertionError("Unused repository capability: compareAndSetStatus");
        }

        @Override
        public boolean compareAndSetState(
            Long tenantId,
            Long sourceAppId,
            Long requestId,
            long expectedVersionNo,
            io.saasforge.fileparsing.core.request.FileParseRequestStatus nextStatus,
            io.saasforge.fileparsing.core.stage.FileParseStageCode currentStageCode,
            Long activeCheckpointId,
            int artifactCount,
            int groupCount,
            int candidateItemCount,
            int blockingIssueCount,
            int warningIssueCount,
            java.time.Instant now
    ) {
            throw new AssertionError("Unused repository capability: compareAndSetState");
        }

        @Override
        public long countByScope(
            Long tenantId,
            Long sourceAppId,
            String profileCode,
            String keyword,
            io.saasforge.fileparsing.core.business.FileParseBusinessReadScope scope
    ) {
            throw new AssertionError("Unused repository capability: countByScope");
        }

        @Override
        public long countByScope(
            Long tenantId,
            Long sourceAppId,
            String profileCode,
            String keyword,
            String bizId,
            io.saasforge.fileparsing.core.business.FileParseBusinessReadScope scope
    ) {
            throw new AssertionError("Unused repository capability: countByScope");
        }

        @Override
        public long countByScope(
            Long tenantId,
            Long sourceAppId,
            String profileCode,
            String keyword,
            io.saasforge.fileparsing.core.business.FileParseBusinessReadScope scope,
            java.util.List<io.saasforge.fileparsing.core.request.FileParseRequestStatus> statuses
    ) {
            throw new AssertionError("Unused repository capability: countByScope");
        }

        @Override
        public long countByScope(
            Long tenantId,
            Long sourceAppId,
            String profileCode,
            String keyword,
            String bizId,
            io.saasforge.fileparsing.core.business.FileParseBusinessReadScope scope,
            java.util.List<io.saasforge.fileparsing.core.request.FileParseRequestStatus> statuses
    ) {
            throw new AssertionError("Unused repository capability: countByScope");
        }

        @Override
        public java.util.List<io.saasforge.fileparsing.port.FileParseRequestSnapshot> pageByScope(
            Long tenantId,
            Long sourceAppId,
            String profileCode,
            String keyword,
            io.saasforge.fileparsing.core.business.FileParseBusinessReadScope scope,
            int offset,
            int limit
    ) {
            throw new AssertionError("Unused repository capability: pageByScope");
        }

        @Override
        public java.util.List<io.saasforge.fileparsing.port.FileParseRequestSnapshot> pageByScope(
            Long tenantId,
            Long sourceAppId,
            String profileCode,
            String keyword,
            String bizId,
            io.saasforge.fileparsing.core.business.FileParseBusinessReadScope scope,
            int offset,
            int limit
    ) {
            throw new AssertionError("Unused repository capability: pageByScope");
        }

        @Override
        public java.util.List<io.saasforge.fileparsing.port.FileParseRequestSnapshot> pageByScope(
            Long tenantId,
            Long sourceAppId,
            String profileCode,
            String keyword,
            io.saasforge.fileparsing.core.business.FileParseBusinessReadScope scope,
            java.util.List<io.saasforge.fileparsing.core.request.FileParseRequestStatus> statuses,
            int offset,
            int limit
    ) {
            throw new AssertionError("Unused repository capability: pageByScope");
        }

        @Override
        public java.util.List<io.saasforge.fileparsing.port.FileParseRequestSnapshot> pageByScope(
            Long tenantId,
            Long sourceAppId,
            String profileCode,
            String keyword,
            String bizId,
            io.saasforge.fileparsing.core.business.FileParseBusinessReadScope scope,
            java.util.List<io.saasforge.fileparsing.core.request.FileParseRequestStatus> statuses,
            int offset,
            int limit
    ) {
            throw new AssertionError("Unused repository capability: pageByScope");
        }
}

    private static final class InMemoryCheckpointRepository implements FileParseCheckpointRepository {

        private FileParseCheckpoint checkpoint;

        private InMemoryCheckpointRepository(FileParseCheckpoint checkpoint) {
            this.checkpoint = checkpoint;
        }

        @Override
        public void save(FileParseCheckpoint checkpoint) {
            this.checkpoint = checkpoint;
        }

        @Override
        public Optional<FileParseCheckpoint> findOpen(Long tenantId, Long sourceAppId, Long requestId) {
            if (checkpoint.tenantId().equals(tenantId)
                    && checkpoint.sourceAppId().equals(sourceAppId)
                    && checkpoint.requestId().equals(requestId)
                    && checkpoint.state() == FileParseCheckpointState.OPEN) {
                return Optional.of(checkpoint);
            }
            return Optional.empty();
        }

        @Override
        public boolean compareAndResolveCheckpoint(
                Long tenantId,
                Long sourceAppId,
                Long checkpointId,
                long versionNo,
                FileParseCheckpointState nextState,
                String actorType,
                Long actorId,
                Instant resolvedAt,
                Map<String, Object> safeSummary
        ) {
            if (!checkpoint.tenantId().equals(tenantId)
                    || !checkpoint.sourceAppId().equals(sourceAppId)
                    || !checkpoint.checkpointId().equals(checkpointId)
                    || checkpoint.versionNo() != versionNo
                    || checkpoint.state() != FileParseCheckpointState.OPEN) {
                return false;
            }
            checkpoint = new FileParseCheckpoint(
                    checkpoint.checkpointId(),
                    checkpoint.tenantId(),
                    checkpoint.sourceAppId(),
                    checkpoint.requestId(),
                    checkpoint.asyncJobId(),
                    checkpoint.stageCode(),
                    checkpoint.stageOrder(),
                    checkpoint.stageAttempt(),
                    checkpoint.checkpointType(),
                    nextState,
                    checkpoint.checkpointPayload(),
                    safeSummary,
                    checkpoint.versionNo() + 1,
                    checkpoint.deadlineAt(),
                    checkpoint.createdByType(),
                    checkpoint.createdById(),
                    checkpoint.createdByRef(),
                    checkpoint.createdAt(),
                    actorType,
                    actorId,
                    null,
                    resolvedAt
            );
            return true;
        }

        @Override
        public java.util.Optional<io.saasforge.fileparsing.core.workspace.FileParseCheckpoint> findLatestByRequestId(Long tenantId, Long sourceAppId, Long requestId) {
            throw new AssertionError("Unused repository capability: findLatestByRequestId");
        }

        @Override
        public Optional<FileParseCheckpoint> findLatestByType(
                Long tenantId, Long sourceAppId, Long requestId, FileParseCheckpointType checkpointType
        ) {
            throw new AssertionError("Unused repository capability: findLatestByType");
        }

        @Override
        public java.util.List<io.saasforge.fileparsing.core.workspace.FileParseCheckpoint> findLatestByRequestIds(
            Long tenantId,
            Long sourceAppId,
            java.util.List<Long> requestIds
    ) {
            throw new AssertionError("Unused repository capability: findLatestByRequestIds");
        }

        @Override
        public boolean compareAndResolveSystemCheckpoint(
            Long tenantId,
            Long sourceAppId,
            Long checkpointId,
            long versionNo,
            io.saasforge.fileparsing.core.workspace.FileParseCheckpointState nextState,
            String executionRef,
            java.time.Instant resolvedAt,
            java.util.Map<String, Object> safeSummary
    ) {
            throw new AssertionError("Unused repository capability: compareAndResolveSystemCheckpoint");
        }
}

    private static final class InMemoryGroupRepository implements FileParseGroupRepository {

        @Override
        public List<FileParseGroup> findByRequestIds(Long tenantId, Long sourceAppId, List<Long> requestIds) {
            return requestIds.stream().flatMap(id -> findByRequestId(tenantId, sourceAppId, id).stream()).toList();
        }

        private FileParseGroup group;
        private final Map<Long, FileParseGroup> all = new java.util.LinkedHashMap<>();
        private List<FileParseGroupItem> items = List.of();

        private InMemoryGroupRepository(FileParseGroup group) {
            this.group = group;
            all.put(group.groupId(), group);
        }

        @Override
        public void save(FileParseGroup group) {
            this.group = group;
            all.put(group.groupId(), group);
        }

        @Override
        public List<FileParseGroup> findByRequestId(Long tenantId, Long sourceAppId, Long requestId) {
            return all.values().stream().filter(g -> g.tenantId().equals(tenantId)
                    && g.sourceAppId().equals(sourceAppId) && g.requestId().equals(requestId)).toList();
        }

        @Override
        public Optional<FileParseGroup> findByGroupCode(Long tenantId, Long sourceAppId, Long requestId, String groupCode) {
            return findByRequestId(tenantId, sourceAppId, requestId).stream()
                    .filter(item -> item.groupCode().equals(groupCode))
                    .findFirst();
        }

        @Override
        public List<FileParseGroupItem> findItemsByRequestId(Long tenantId, Long sourceAppId, Long requestId) {
            return items.stream()
                    .filter(item -> item.tenantId().equals(tenantId))
                    .filter(item -> item.sourceAppId().equals(sourceAppId))
                    .filter(item -> item.requestId().equals(requestId))
                    .toList();
        }

        @Override
        public boolean compareAndUpdate(FileParseGroup group, long expectedVersionNo) {
            if (!all.containsKey(group.groupId()) || all.get(group.groupId()).versionNo() != expectedVersionNo) {
                return false;
            }
            this.group = group;
            all.put(group.groupId(), group);
            return true;
        }

        @Override
        public void replaceGroupItems(Long tenantId, Long sourceAppId, Long requestId, Long groupId, List<FileParseGroupItem> items) {
            this.items = java.util.stream.Stream.concat(this.items.stream().filter(i -> !i.groupId().equals(groupId)), items.stream()).toList();
        }
    }

    private static final class InMemoryArtifactRepository implements FileParseArtifactRepository {

        private final List<FileParseArtifact> artifacts;

        private InMemoryArtifactRepository(List<FileParseArtifact> artifacts) {
            this.artifacts = List.copyOf(artifacts);
        }

        @Override
        public void save(FileParseArtifact artifact) {
            throw new UnsupportedOperationException("not needed");
        }

        @Override
        public List<FileParseArtifact> findByRequestId(Long tenantId, Long sourceAppId, Long requestId) {
            return artifacts.stream()
                    .filter(artifact -> artifact.tenantId().equals(tenantId))
                    .filter(artifact -> artifact.sourceAppId().equals(sourceAppId))
                    .filter(artifact -> artifact.requestId().equals(requestId))
                    .toList();
        }

        @Override
        public List<FileParseArtifact> findByRole(
                Long tenantId,
                Long sourceAppId,
                Long requestId,
                FileParseArtifactRole role
        ) {
            return findByRequestId(tenantId, sourceAppId, requestId).stream()
                    .filter(artifact -> artifact.artifactRole() == role)
                    .toList();
        }

        @Override
        public java.util.List<io.saasforge.fileparsing.core.workspace.FileParseArtifact> findByRequestIds(Long tenantId, Long sourceAppId, java.util.List<Long> requestIds) {
            throw new AssertionError("Unused repository capability: findByRequestIds");
        }
}

    private static final class InMemoryAsyncJobRepository implements AsyncJobRepository {

        private AsyncJob job;

        private InMemoryAsyncJobRepository(AsyncJob job) {
            this.job = AsyncJobSnapshots.snapshot(job);
        }

        @Override
        public void insert(AsyncJob job) {
            this.job = AsyncJobSnapshots.snapshot(job);
        }

        @Override
        public boolean updateIfVersionMatches(AsyncJob job, long expectedVersionNo) {
            if (job.versionNo() != expectedVersionNo + 1 && this.job.versionNo() != expectedVersionNo) {
                return false;
            }
            this.job = AsyncJobSnapshots.snapshot(job);
            return true;
        }

        @Override
        public Optional<AsyncJob> findById(Long jobId) {
            return this.job.jobId().equals(jobId) ? Optional.of(AsyncJobSnapshots.snapshot(this.job)) : Optional.empty();
        }

        @Override
        public Optional<AsyncJob> findById(Long tenantId, Long jobId) {
            return this.job.tenantId().equals(tenantId) && this.job.jobId().equals(jobId)
                    ? Optional.of(AsyncJobSnapshots.snapshot(this.job))
                    : Optional.empty();
        }

        @Override
        public Optional<AsyncJob> findByIdempotencyKey(io.saasforge.security.ExecutionScope scope, Long tenantId, Long sourceAppId, String idempotencyKey) {
            return Optional.empty();
        }

        @Override
        public Optional<AsyncJob> findNextRunnable(Instant now) {
            return Optional.empty();
        }

        @Override
        public List<AsyncJob> findRunnable(Instant now, int limit) {
            return List.of();
        }

        @Override
        public List<AsyncJob> findRunnable(Long tenantId, Instant now, int limit) {
            return List.of();
        }

        @Override
        public AsyncJobPage page(AsyncJobPageQuery query) {
            return new AsyncJobPage(List.of(job), 1, query.pageNo(), query.pageSize());
        }

        @Override
        public List<AsyncJob> findFailedByBizIds(
                Long tenantId,
                String jobType,
                String bizType,
                Collection<String> bizIds
        ) {
            return List.of();
        }

        @Override
        public java.util.Optional<io.saasforge.asynctask.core.AsyncJob> findByIdForUpdate(Long tenantId, Long jobId) {
            return findById(tenantId, jobId);
        }

        @Override
        public java.util.Optional<io.saasforge.asynctask.core.AsyncJob> findLatestByBusinessReference(
            Long tenantId,
            Long sourceAppId,
            String jobType,
            String bizType,
            String bizId
    ) {
            return java.util.Optional.empty();
        }

        @Override
        public java.util.List<io.saasforge.asynctask.core.AsyncJob> findRunnableAfter(java.time.Instant now, io.saasforge.asynctask.core.AsyncJobRunnableCursor cursor, int limit) {
            throw new AssertionError("Unused async capability: findRunnableAfter");
        }

        @Override
        public java.util.List<io.saasforge.asynctask.core.AsyncJob> claimRunnable(java.time.Instant now, int limit) {
            throw new AssertionError("Unused async capability: claimRunnable");
        }

        @Override
        public java.util.Optional<io.saasforge.asynctask.core.AsyncJob> claimById(Long jobId, java.time.Instant now) {
            throw new AssertionError("Unused async capability: claimById");
        }

        @Override
        public java.util.List<io.saasforge.asynctask.core.AsyncJob> claimWaitingTimedOut(io.saasforge.asynctask.core.AsyncJobStatus waitingStatus, String errorCode, java.time.Instant now, int limit) {
            throw new AssertionError("Unused async capability: claimWaitingTimedOut");
        }

        @Override
        public java.util.List<io.saasforge.asynctask.core.AsyncJob> claimRunningTimedOut(java.time.Instant now, int limit) {
            throw new AssertionError("Unused async capability: claimRunningTimedOut");
        }

        @Override
        public java.util.List<io.saasforge.asynctask.core.AsyncJob> claimQueuedTimedOut(java.time.Instant now, int limit) {
            throw new AssertionError("Unused async capability: claimQueuedTimedOut");
        }

        @Override
        public io.saasforge.asynctask.core.AsyncJobPage pageVisible(io.saasforge.asynctask.core.AsyncJobPageQuery query) {
            return page(query);
        }

        @Override
        public io.saasforge.asynctask.core.AsyncJobPage pageByJobTypes(io.saasforge.asynctask.core.AsyncJobPageQuery query, java.util.Set<String> jobTypes) {
            throw new AssertionError("Unused async capability: pageByJobTypes");
        }

        @Override
        public java.util.List<io.saasforge.asynctask.core.AsyncJob> findRetentionCandidates(
            Long tenantId,
            Long sourceAppId,
            java.util.Set<String> jobTypes,
            java.util.Set<io.saasforge.asynctask.core.AsyncJobStatus> statuses,
            java.time.Instant cutoff,
            java.time.Instant cursorAt,
            Long cursorId,
            int limit,
            Long excludedJobId
    ) {
            throw new AssertionError("Unused async capability: findRetentionCandidates");
        }

        @Override
        public java.util.List<io.saasforge.asynctask.core.AsyncJob> findRunningTimedOut(java.time.Instant now, int limit) {
            throw new AssertionError("Unused async capability: findRunningTimedOut");
        }

        @Override
        public boolean deleteIfVersionMatches(Long tenantId, Long sourceAppId, Long jobId, long expectedVersionNo) {
            throw new AssertionError("Unused async capability: deleteIfVersionMatches");
        }

        @Override
        public boolean deletePlatformIfVersionMatches(Long jobId, long expectedVersionNo) {
            throw new AssertionError("Unused async capability: deletePlatformIfVersionMatches");
        }

        @Override
        public java.util.List<io.saasforge.asynctask.core.AsyncJob> findWaitingInputTimedOut(java.time.Instant now, int limit) {
            throw new AssertionError("Unused async capability: findWaitingInputTimedOut");
        }

        @Override
        public java.util.List<io.saasforge.asynctask.core.AsyncJob> findWaitingCallbackTimedOut(java.time.Instant now, int limit) {
            throw new AssertionError("Unused async capability: findWaitingCallbackTimedOut");
        }
}

    private static final class RecordingTrigger implements io.saasforge.asynctask.port.AsyncJobTrigger {

        private final List<Long> triggeredJobIds = new java.util.ArrayList<>();

        @Override
        public boolean supports(io.saasforge.asynctask.core.AsyncJobTriggerMode mode) {
            return mode == io.saasforge.asynctask.core.AsyncJobTriggerMode.SCHEDULED;
        }

        @Override
        public void trigger(AsyncJob job) {
            triggeredJobIds.add(job.jobId());
        }
    }

    private static final class SequentialIdSupplier implements Supplier<Long> {

        private long next;

        private SequentialIdSupplier(long next) {
            this.next = next;
        }

        @Override
        public Long get() {
            return next++;
        }
    }
}
