package io.saasforge.fileparsing.application.checkpoint;

import io.saasforge.fileparsing.application.flow.FileParseDocumentRouter;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobControlService;
import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.fileparsing.core.business.FileParseBusinessAction;
import io.saasforge.fileparsing.core.business.FileParseBusinessContext;
import io.saasforge.fileparsing.core.business.FileParseBusinessHandlerRegistry;
import io.saasforge.fileparsing.core.business.FileParseBusinessReference;
import io.saasforge.fileparsing.core.request.FileParseRequestStatus;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.stage.FileParseStageReceiptStatus;
import io.saasforge.fileparsing.core.workspace.FileParseArtifact;
import io.saasforge.fileparsing.core.workspace.FileParseCheckpoint;
import io.saasforge.fileparsing.core.workspace.FileParseCheckpointState;
import io.saasforge.fileparsing.core.workspace.FileParseCheckpointType;
import io.saasforge.fileparsing.core.workspace.FileParseGroup;
import io.saasforge.fileparsing.core.workspace.FileParseGroupItem;
import io.saasforge.fileparsing.core.workspace.FileParseGroupItemRole;
import io.saasforge.fileparsing.core.workspace.FileParseGroupState;
import io.saasforge.fileparsing.core.workspace.FileParseRouteConfirmation;
import io.saasforge.fileparsing.port.FileParseArtifactRepository;
import io.saasforge.fileparsing.port.FileParseCheckpointRepository;
import io.saasforge.fileparsing.port.FileParseGroupRepository;
import io.saasforge.fileparsing.port.FileParseRequestRepository;
import io.saasforge.fileparsing.port.FileParseRequestSnapshot;
import io.saasforge.fileparsing.port.FileParseStageReceiptRepository;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;

public class FileParseCheckpointApplicationService {

    private static final String CHECKPOINT_REJECTION_STATUS = "checkpointRejectionStatus";

    private final FileParseRequestRepository requestRepository;
    private final FileParseCheckpointRepository checkpointRepository;
    private final FileParseGroupRepository groupRepository;
    private final FileParseArtifactRepository artifactRepository;
    private final FileParseStageReceiptRepository receiptRepository;
    private final AsyncJobRepository asyncJobRepository;
    private final AsyncJobControlService asyncJobControlService;
    private final FileParseBusinessHandlerRegistry handlerRegistry;
    private final Supplier<Long> idSupplier;
    private final Clock clock;
    private Supplier<FileParseDocumentRouter> documentRouter = () -> null;

    public FileParseCheckpointApplicationService(
            FileParseRequestRepository requestRepository,
            FileParseCheckpointRepository checkpointRepository,
            FileParseGroupRepository groupRepository,
            FileParseArtifactRepository artifactRepository,
            FileParseStageReceiptRepository receiptRepository,
            AsyncJobRepository asyncJobRepository,
            AsyncJobControlService asyncJobControlService,
            FileParseBusinessHandlerRegistry handlerRegistry,
            Supplier<Long> idSupplier,
            Clock clock
    ) {
        this.requestRepository = Objects.requireNonNull(requestRepository, "requestRepository must not be null");
        this.checkpointRepository = Objects.requireNonNull(checkpointRepository, "checkpointRepository must not be null");
        this.groupRepository = Objects.requireNonNull(groupRepository, "groupRepository must not be null");
        this.artifactRepository = Objects.requireNonNull(artifactRepository, "artifactRepository must not be null");
        this.receiptRepository = Objects.requireNonNull(receiptRepository, "receiptRepository must not be null");
        this.asyncJobRepository = Objects.requireNonNull(asyncJobRepository, "asyncJobRepository must not be null");
        this.asyncJobControlService = Objects.requireNonNull(
                asyncJobControlService,
                "asyncJobControlService must not be null"
        );
        this.handlerRegistry = Objects.requireNonNull(handlerRegistry, "handlerRegistry must not be null");
        this.idSupplier = Objects.requireNonNull(idSupplier, "idSupplier must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    public FileParseCheckpointApplicationService withDocumentRouter(Supplier<FileParseDocumentRouter> router) {
        documentRouter = Objects.requireNonNull(router);
        return this;
    }

    @Transactional(readOnly = true)
    public Optional<FileParseCheckpointView> getOpen(SecurityContext context, Long requestId) {
        SecurityContext safeContext = requireContext(context);
        FileParseRequestSnapshot request = requestRepository.findSnapshotById(
                        safeContext.tenantId(),
                        safeContext.appId(),
                        requireId(requestId, "requestId")
                )
                .orElseThrow(() -> new IllegalArgumentException("file parse request not found"));
        requireHandlerAccess(safeContext, request, FileParseBusinessAction.READ);
        if (request.status() != FileParseRequestStatus.WAITING_CONFIRMATION) {
            return Optional.empty();
        }
        FileParseCheckpoint checkpoint = checkpointRepository.findOpen(
                        request.tenantId(),
                        request.sourceAppId(),
                        request.requestId()
                )
                .orElseThrow(() -> new IllegalStateException("file parse open checkpoint is unavailable"));
        if (!checkpoint.checkpointId().equals(request.activeCheckpointId())) {
            throw new IllegalStateException("file parse active checkpoint changed");
        }
        return Optional.of(FileParseCheckpointView.from(checkpoint));
    }

    @Transactional
    public FileParseCheckpointView confirm(ConfirmFileParseCheckpointCommand command) {
        return confirm(command, null);
    }

    @Transactional
    public FileParseCheckpointView continueAfterPreprocess(ConfirmFileParseCheckpointCommand command) {
        return confirm(command, FileParseStageCode.PREPROCESS);
    }

    private FileParseCheckpointView confirm(
            ConfirmFileParseCheckpointCommand command,
            FileParseStageCode requiredStageCode
    ) {
        Objects.requireNonNull(command, "command must not be null");
        SecurityContext context = requireContext(command.context());
        CheckpointTarget target = loadTargetForOperate(
                context,
                command.requestId(),
                command.checkpointId(),
                command.checkpointVersionNo()
        );
        if (target.checkpoint().checkpointType() == FileParseCheckpointType.ROUTE_CONFIRMATION) {
            throw new IllegalStateException("route confirmation requires a route selection");
        }
        requireCheckpointStage(target.checkpoint(), requiredStageCode);
        Instant now = clock.instant();
        requireBeforeDeadline(target.checkpoint(), now);
        requireResumableAsyncJob(target.request(), target.checkpoint(), now);
        validateArtifactScope(target.request(), command.confirmedArtifactOrder());
        validateConfirmedGroups(target.request(), command.confirmedGroups());
        handlerRegistry.require(target.request().businessHandlerCode()).validateCheckpoint(businessContext(context),
                new FileParseBusinessReference(target.request().bizType(), target.request().bizId()),
                target.checkpoint().safeSummary(), command.riskAcknowledgements());
        Map<String, Object> safeSummary = confirmedSafeSummary(target.checkpoint(), command, context, now);
        resolveCheckpoint(target.request(), target.checkpoint(), FileParseCheckpointState.CONFIRMED, context, now, safeSummary);
        confirmGroups(target.request(), command.confirmedGroups(), context, now);
        resolveStageReceipt(target.request(), target.checkpoint(), FileParseStageReceiptStatus.SUCCEEDED, now);
        resumeRequest(target.request(), target.checkpoint(), now);
        resumeAsyncJob(target.request(), target.checkpoint());
        return FileParseCheckpointView.resolved(
                target.checkpoint(),
                FileParseCheckpointState.CONFIRMED,
                safeSummary,
                context.actor().actorId(),
                now
        );
    }

    @Transactional
    public FileParseCheckpointView confirmRoute(ConfirmFileParseRouteCommand command) {
        Objects.requireNonNull(command, "command must not be null");
        SecurityContext context = requireContext(command.context());
        if (context.actor().actorType() != PrincipalType.SYS_USER || context.authMethod() != AuthenticationMethod.BEARER) {
            throw new IllegalArgumentException("route confirmation requires a SYS_USER Bearer session");
        }
        CheckpointTarget target = loadTargetForOperate(
                context, command.requestId(), command.checkpointId(), command.checkpointVersionNo());
        FileParseCheckpoint checkpoint = target.checkpoint();
        FileParseRequestSnapshot request = target.request();
        if (checkpoint.stageCode() != FileParseStageCode.ROUTE
                || checkpoint.checkpointType() != FileParseCheckpointType.ROUTE_CONFIRMATION
                || request.currentStageCode() != FileParseStageCode.ROUTE) {
            throw new IllegalStateException("an active route confirmation checkpoint is required");
        }
        Instant now = clock.instant();
        requireBeforeDeadline(checkpoint, now);
        var job = requireResumableAsyncJob(request, checkpoint, now);
        var selected = FileParseRouteConfirmation.validatedSelections(checkpoint, command.selectedRoutes());
        var router = documentRouter.get();
        if (router == null) {
            throw new IllegalStateException("route confirmation requires document routing");
        }
        router.requireConfirmationAccess(request, job, checkpoint, Set.copyOf(selected.values()), businessContext(context));
        Map<String, Object> resolution = baseResolution("CONFIRMED", context, now);
        resolution.put("selectedRoutes", selected);
        resolution.put("reason", command.reason());
        Map<String, Object> safeSummary = withResolution(checkpoint, resolution);
        resolveCheckpoint(request, checkpoint, FileParseCheckpointState.CONFIRMED, context, now, safeSummary);
        // The parked attempt produced no execution plan. The next job claim starts a fresh ROUTE attempt.
        resolveStageReceipt(request, checkpoint, FileParseStageReceiptStatus.CANCELLED, now);
        resumeRequest(request, checkpoint, now);
        resumeAsyncJob(request, checkpoint);
        return FileParseCheckpointView.resolved(
                checkpoint, FileParseCheckpointState.CONFIRMED, safeSummary, context.actor().actorId(), now);
    }

    @Transactional
    public FileParseCheckpointView reject(RejectFileParseCheckpointCommand command) {
        Objects.requireNonNull(command, "command must not be null");
        SecurityContext context = requireContext(command.context());
        CheckpointTarget target = loadTargetForOperate(
                context,
                command.requestId(),
                command.checkpointId(),
                command.checkpointVersionNo()
        );
        Instant now = clock.instant();
        requireBeforeDeadline(target.checkpoint(), now);
        FileParseRequestStatus terminalStatus = rejectionStatus(target.checkpoint());
        Map<String, Object> safeSummary = rejectedSafeSummary(target.checkpoint(), command, terminalStatus, context, now);
        resolveCheckpoint(target.request(), target.checkpoint(), FileParseCheckpointState.REJECTED, context, now, safeSummary);
        resolveStageReceipt(target.request(), target.checkpoint(), FileParseStageReceiptStatus.CANCELLED, now);
        boolean updated = requestRepository.compareAndSetState(
                target.request().tenantId(),
                target.request().sourceAppId(),
                target.request().requestId(),
                target.request().versionNo(),
                terminalStatus,
                null,
                null,
                now
        );
        if (!updated) {
            throw new IllegalStateException("file parse request changed before checkpoint rejection");
        }
        asyncJobControlService.cancel(target.request().tenantId(), target.request().sourceAppId(), target.checkpoint().asyncJobId());
        return FileParseCheckpointView.resolved(
                target.checkpoint(),
                FileParseCheckpointState.REJECTED,
                safeSummary,
                context.actor().actorId(),
                now
        );
    }

    private CheckpointTarget loadTargetForOperate(
            SecurityContext context,
            Long requestId,
            Long checkpointId,
            long checkpointVersionNo
    ) {
        FileParseRequestSnapshot request = requestRepository.findSnapshotByIdForUpdate(
                        context.tenantId(),
                        context.appId(),
                        requireId(requestId, "requestId")
                )
                .orElseThrow(() -> new IllegalArgumentException("file parse request not found"));
        if (request.status() != FileParseRequestStatus.WAITING_CONFIRMATION) {
            throw new IllegalStateException("file parse request is not waiting confirmation");
        }
        FileParseCheckpoint checkpoint = checkpointRepository.findOpen(
                        request.tenantId(),
                        request.sourceAppId(),
                        request.requestId()
                )
                .orElseThrow(() -> new IllegalStateException("file parse open checkpoint is unavailable"));
        if (!checkpoint.checkpointId().equals(requireId(checkpointId, "checkpointId"))
                || !checkpoint.checkpointId().equals(request.activeCheckpointId())) {
            throw new IllegalStateException("file parse active checkpoint changed");
        }
        if (checkpoint.versionNo() != checkpointVersionNo) {
            throw new IllegalStateException("file parse checkpoint version changed");
        }
        if (!checkpoint.asyncJobId().equals(request.asyncJobId())) {
            throw new IllegalStateException("file parse checkpoint async job changed");
        }
        requireHandlerAccess(context, request, FileParseBusinessAction.OPERATE);
        return new CheckpointTarget(request, checkpoint);
    }

    private void validateConfirmedGroups(
            FileParseRequestSnapshot request,
            List<ConfirmFileParseCheckpointCommand.ConfirmedGroup> confirmedGroups
    ) {
        Set<String> groupCodes = new HashSet<>();
        Set<Long> assignedArtifacts = new HashSet<>();
        for (ConfirmFileParseCheckpointCommand.ConfirmedGroup confirmedGroup : confirmedGroups) {
            if (!groupCodes.add(confirmedGroup.groupCode()) || confirmedGroup.groupCode().length() > 128) {
                throw new IllegalArgumentException("confirmedGroups requires unique groupCode of at most 128 characters");
            }
            for (Long artifactId : confirmedGroup.artifactIds()) {
                if (!assignedArtifacts.add(artifactId)) {
                    throw new IllegalArgumentException("artifact must not belong to multiple groups");
                }
            }
            validateArtifactScope(request, confirmedGroup.artifactIds());
        }
    }

    private void validateArtifactScope(FileParseRequestSnapshot request, List<Long> artifactIds) {
        if (artifactIds.isEmpty()) {
            return;
        }
        Set<Long> artifactsInRequest = artifactRepository.findByRequestId(
                        request.tenantId(),
                        request.sourceAppId(),
                        request.requestId()
                )
                .stream()
                .map(FileParseArtifact::artifactId)
                .collect(java.util.stream.Collectors.toUnmodifiableSet());
        for (Long artifactId : artifactIds) {
            if (!artifactsInRequest.contains(artifactId)) {
                throw new IllegalArgumentException("artifact must belong to the request");
            }
        }
    }

    private void confirmGroups(
            FileParseRequestSnapshot request,
            List<ConfirmFileParseCheckpointCommand.ConfirmedGroup> confirmedGroups,
            SecurityContext context,
            Instant now
    ) {
        if (confirmedGroups.isEmpty()) {
            return;
        }
        List<FileParseGroup> existing = groupRepository.findByRequestId(
                request.tenantId(), request.sourceAppId(), request.requestId());
        Set<String> selected = confirmedGroups.stream().map(ConfirmFileParseCheckpointCommand.ConfirmedGroup::groupCode)
                .collect(java.util.stream.Collectors.toSet());
        for (FileParseGroup group : existing) {
            if (!selected.contains(group.groupCode())) {
                updateGroup(group, FileParseGroupState.REJECTED, group.groupOrder(), group.safeSummary(), context, now);
            }
        }
        for (int order = 0; order < confirmedGroups.size(); order++) {
            var selectedGroup = confirmedGroups.get(order);
            var found = existing.stream().filter(g -> g.groupCode().equals(selectedGroup.groupCode())).findFirst();
            Map<String, Object> summary = new LinkedHashMap<>(found.map(FileParseGroup::safeSummary).orElse(Map.of()));
            summary.put("artifactIds", stringIds(selectedGroup.artifactIds()));
            summary.put("pageCount", selectedGroup.artifactIds().size());
            Long groupId;
            if (found.isPresent()) {
                FileParseGroup group = found.orElseThrow();
                groupId = group.groupId();
                updateGroup(group, FileParseGroupState.CONFIRMED, order, summary, context, now);
            } else {
                groupId = nextId("groupId");
                groupRepository.save(new FileParseGroup(groupId, request.tenantId(), request.sourceAppId(), request.requestId(),
                        selectedGroup.groupCode(), existing.isEmpty() ? "document" : existing.getFirst().groupType(),
                        order, FileParseGroupState.CONFIRMED, null, summary, 0L,
                        "SYS_USER", context.actor().actorId(), null, now,
                        "SYS_USER", context.actor().actorId(), null, now));
            }
            groupRepository.replaceGroupItems(request.tenantId(), request.sourceAppId(), request.requestId(), groupId,
                    groupItems(request, groupId, selectedGroup.artifactIds(), context, now));
        }
    }

    private void updateGroup(FileParseGroup group, FileParseGroupState state, int order, Map<String, Object> summary,
                             SecurityContext context, Instant now) {
        FileParseGroup updated = new FileParseGroup(group.groupId(), group.tenantId(), group.sourceAppId(), group.requestId(),
                group.groupCode(), group.groupType(), order, state, group.confidence(), summary, group.versionNo() + 1,
                group.createdByType(), group.createdById(), group.createdByRef(), group.createdAt(),
                "SYS_USER", context.actor().actorId(), null, now);
        if (!groupRepository.compareAndUpdate(updated, group.versionNo())) {
            throw new IllegalStateException("file parse group changed before checkpoint confirmation");
        }
    }

    private List<FileParseGroupItem> groupItems(
            FileParseRequestSnapshot request,
            Long groupId,
            List<Long> artifactIds,
            SecurityContext context,
            Instant now
    ) {
        java.util.ArrayList<FileParseGroupItem> items = new java.util.ArrayList<>();
        for (int index = 0; index < artifactIds.size(); index++) {
            items.add(new FileParseGroupItem(
                    nextId("groupItemId"),
                    request.tenantId(),
                    request.sourceAppId(),
                    request.requestId(),
                    groupId,
                    artifactIds.get(index),
                    index,
                    FileParseGroupItemRole.PAGE,
                    "SYS_USER",
                    context.actor().actorId(),
                    null,
                    now
            ));
        }
        return List.copyOf(items);
    }

    private static void requireBeforeDeadline(FileParseCheckpoint checkpoint, Instant now) {
        if (checkpoint.deadlineAt() != null && !checkpoint.deadlineAt().isAfter(now)) {
            throw new IllegalStateException("file parse checkpoint deadline expired");
        }
    }

    private static void requireCheckpointStage(
            FileParseCheckpoint checkpoint,
            FileParseStageCode requiredStageCode
    ) {
        if (requiredStageCode != null && checkpoint.stageCode() != requiredStageCode) {
            throw new IllegalStateException("file parse preprocess checkpoint is required");
        }
    }

    private AsyncJob requireResumableAsyncJob(
            FileParseRequestSnapshot request,
            FileParseCheckpoint checkpoint,
            Instant now
    ) {
        AsyncJob job = asyncJobRepository.findByIdForUpdate(request.tenantId(), checkpoint.asyncJobId())
                .orElseThrow(() -> new IllegalStateException("file parse async job is unavailable"));
        if (!job.sourceAppId().equals(request.sourceAppId())
                || !job.jobId().equals(request.asyncJobId())
                || !job.jobId().equals(checkpoint.asyncJobId())) {
            throw new IllegalStateException("file parse async job does not match checkpoint");
        }
        if (job.status() != AsyncJobStatus.WAITING_INPUT) {
            throw new IllegalStateException("file parse async job is not waiting input");
        }
        if (job.timeoutAt() != null && !job.timeoutAt().isAfter(now)) {
            throw new IllegalStateException("file parse async job input deadline expired");
        }
        return job;
    }

    private void resumeAsyncJob(FileParseRequestSnapshot request, FileParseCheckpoint checkpoint) {
        AsyncJob resumed = asyncJobControlService.resumeWaitingInput(request.tenantId(), request.sourceAppId(), checkpoint.asyncJobId());
        if (resumed.status() != AsyncJobStatus.PENDING) {
            throw new IllegalStateException("file parse async job did not resume from waiting input");
        }
    }

    private static FileParseRequestStatus rejectionStatus(FileParseCheckpoint checkpoint) {
        Object value = checkpoint.safeSummary().get(CHECKPOINT_REJECTION_STATUS);
        if (value == null) {
            return FileParseRequestStatus.CANCELLED;
        }
        String text = value.toString();
        if (FileParseRequestStatus.CANCELLED.name().equals(text)) {
            return FileParseRequestStatus.CANCELLED;
        }
        if (FileParseRequestStatus.FAILED.name().equals(text)) {
            return FileParseRequestStatus.FAILED;
        }
        throw new IllegalStateException("checkpointRejectionStatus must be CANCELLED or FAILED");
    }

    private static Map<String, Object> confirmedSafeSummary(
            FileParseCheckpoint checkpoint,
            ConfirmFileParseCheckpointCommand command,
            SecurityContext context,
            Instant now
    ) {
        Map<String, Object> resolution = baseResolution("CONFIRMED", context, now);
        if (!command.confirmedArtifactOrder().isEmpty()) {
            resolution.put("confirmedArtifactOrder", stringIds(command.confirmedArtifactOrder()));
        }
        if (!command.confirmedGroups().isEmpty()) {
            resolution.put("confirmedGroups", confirmedGroupsSummary(command.confirmedGroups()));
        }
        if (!command.riskAcknowledgements().isEmpty()) {
            resolution.put("riskAcknowledgements", command.riskAcknowledgements());
        }
        if (command.comment() != null) {
            resolution.put("comment", command.comment());
        }
        return withResolution(checkpoint, resolution);
    }

    private static Map<String, Object> rejectedSafeSummary(
            FileParseCheckpoint checkpoint,
            RejectFileParseCheckpointCommand command,
            FileParseRequestStatus terminalStatus,
            SecurityContext context,
            Instant now
    ) {
        Map<String, Object> resolution = baseResolution("REJECTED", context, now);
        resolution.put("reasonCode", command.reasonCode());
        resolution.put("reason", command.reason());
        resolution.put("requestTerminalStatus", terminalStatus.name());
        return withResolution(checkpoint, resolution);
    }

    private static Map<String, Object> baseResolution(String decision, SecurityContext context, Instant now) {
        Map<String, Object> resolution = new LinkedHashMap<>();
        resolution.put("decision", decision);
        resolution.put("actorType", context.actor().actorType().name());
        resolution.put("actorId", context.actor().actorId().toString());
        resolution.put("resolvedAt", now.toString());
        return resolution;
    }

    private static Map<String, Object> withResolution(FileParseCheckpoint checkpoint, Map<String, Object> resolution) {
        Map<String, Object> summary = new LinkedHashMap<>(checkpoint.safeSummary());
        summary.put("resolution", Map.copyOf(resolution));
        return Map.copyOf(summary);
    }

    private static List<Map<String, Object>> confirmedGroupsSummary(
            List<ConfirmFileParseCheckpointCommand.ConfirmedGroup> confirmedGroups
    ) {
        List<Map<String, Object>> groups = new ArrayList<>();
        for (ConfirmFileParseCheckpointCommand.ConfirmedGroup group : confirmedGroups) {
            groups.add(Map.of(
                    "groupCode", group.groupCode(),
                    "artifactIds", stringIds(group.artifactIds())
            ));
        }
        return List.copyOf(groups);
    }

    private static List<String> stringIds(List<Long> values) {
        return values.stream()
                .map(String::valueOf)
                .toList();
    }

    private void resolveCheckpoint(
            FileParseRequestSnapshot request,
            FileParseCheckpoint checkpoint,
            FileParseCheckpointState state,
            SecurityContext context,
            Instant now,
            Map<String, Object> safeSummary
    ) {
        boolean resolved = checkpointRepository.compareAndResolveCheckpoint(
                request.tenantId(),
                request.sourceAppId(),
                checkpoint.checkpointId(),
                checkpoint.versionNo(),
                state,
                context.actor().actorType().name(),
                context.actor().actorId(),
                now,
                safeSummary
        );
        if (!resolved) {
            throw new IllegalStateException("file parse checkpoint version changed");
        }
    }

    private void resumeRequest(FileParseRequestSnapshot request, FileParseCheckpoint checkpoint, Instant now) {
        boolean updated = requestRepository.compareAndSetState(
                request.tenantId(),
                request.sourceAppId(),
                request.requestId(),
                request.versionNo(),
                FileParseRequestStatus.PROCESSING,
                checkpoint.stageCode(),
                null,
                now
        );
        if (!updated) {
            throw new IllegalStateException("file parse request changed before checkpoint confirmation");
        }
    }

    private void resolveStageReceipt(
            FileParseRequestSnapshot request,
            FileParseCheckpoint checkpoint,
            FileParseStageReceiptStatus nextStatus,
            Instant now
    ) {
        boolean updated = receiptRepository.resolveWaitingConfirmation(
                request.tenantId(),
                request.sourceAppId(),
                request.requestId(),
                checkpoint.asyncJobId(),
                checkpoint.stageCode(),
                checkpoint.stageOrder(),
                checkpoint.stageAttempt(),
                nextStatus,
                now
        );
        if (!updated) {
            throw new IllegalStateException("file parse stage receipt changed before checkpoint resolution");
        }
    }

    private void requireHandlerAccess(
            SecurityContext context,
            FileParseRequestSnapshot request,
            FileParseBusinessAction action
    ) {
        handlerRegistry.require(request.businessHandlerCode())
                .requireAccess(
                        businessContext(context),
                        new FileParseBusinessReference(request.bizType(), request.bizId()),
                        action
                );
    }

    private Long nextId(String fieldName) {
        Long value = idSupplier.get();
        if (value == null || value < 1) {
            throw new IllegalStateException(fieldName + " supplier returned invalid value");
        }
        return value;
    }

    private static FileParseBusinessContext businessContext(SecurityContext context) {
        return new FileParseBusinessContext(
                context.appId(),
                context.tenantId(),
                context.actor().actorId(),
                context.sessionId().toString(),
                context.traceId()
        );
    }

    private static SecurityContext requireContext(SecurityContext context) {
        Objects.requireNonNull(context, "context must not be null");
        if (context.sessionId() == null) {
            throw new IllegalArgumentException("sessionId must not be null");
        }
        return context;
    }

    private static Long requireId(Long value, String fieldName) {
        if (value == null || value < 1) {
            throw new IllegalArgumentException(fieldName + " must be positive");
        }
        return value;
    }

    private record CheckpointTarget(FileParseRequestSnapshot request, FileParseCheckpoint checkpoint) {
    }
}
