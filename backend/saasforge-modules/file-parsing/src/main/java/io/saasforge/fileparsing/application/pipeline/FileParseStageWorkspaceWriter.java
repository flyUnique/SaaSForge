package io.saasforge.fileparsing.application.pipeline;

import io.saasforge.fileparsing.core.workspace.FileParseArtifact;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRelation;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRelationType;
import io.saasforge.fileparsing.core.workspace.FileParseCandidateItem;
import io.saasforge.fileparsing.core.workspace.FileParseCheckpoint;
import io.saasforge.fileparsing.core.workspace.FileParseCheckpointState;
import io.saasforge.fileparsing.core.workspace.FileParseCheckpointType;
import io.saasforge.fileparsing.core.workspace.FileParseGroup;
import io.saasforge.fileparsing.core.workspace.FileParseGroupItem;
import io.saasforge.fileparsing.core.workspace.FileParseInputItem;
import io.saasforge.fileparsing.core.workspace.FileParseIssue;
import io.saasforge.fileparsing.core.workspace.FileParseIssueSeverity;
import io.saasforge.fileparsing.core.stage.FileParseCandidateItemWrite;
import io.saasforge.fileparsing.core.stage.FileParseCheckpointWrite;
import io.saasforge.fileparsing.core.stage.FileParseArtifactRelationWrite;
import io.saasforge.fileparsing.core.stage.FileParseArtifactWrite;
import io.saasforge.fileparsing.core.stage.FileParseGroupItemsWrite;
import io.saasforge.fileparsing.core.stage.FileParseGroupWrite;
import io.saasforge.fileparsing.core.stage.FileParseInputItemWrite;
import io.saasforge.fileparsing.core.stage.FileParseIssueWrite;
import io.saasforge.fileparsing.core.stage.FileParseStageExecutionException;
import io.saasforge.fileparsing.core.stage.FileParseWorkspaceWriter;
import io.saasforge.fileparsing.core.stage.FormalFileParseAiOutput;
import io.saasforge.fileparsing.port.FileParseArtifactRelationRepository;
import io.saasforge.fileparsing.port.FileParseArtifactRepository;
import io.saasforge.fileparsing.port.FileParseCandidateItemRepository;
import io.saasforge.fileparsing.port.FileParseCheckpointRepository;
import io.saasforge.fileparsing.port.FileParseGroupRepository;
import io.saasforge.fileparsing.port.FileParseInputItemRepository;
import io.saasforge.fileparsing.port.FileParseIssueRepository;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;

public class FileParseStageWorkspaceWriter implements FileParseWorkspaceWriter {

    private final FileParseArtifactRepository artifactRepository;
    private final FileParseArtifactRelationRepository relationRepository;
    private final FileParseInputItemRepository inputItemRepository;
    private final FileParseGroupRepository groupRepository;
    private final FileParseCandidateItemRepository candidateItemRepository;
    private final FileParseIssueRepository issueRepository;
    private final FileParseCheckpointRepository checkpointRepository;
    private final Supplier<Long> idSupplier;
    private final Clock clock;

    public FileParseStageWorkspaceWriter(
            FileParseArtifactRepository artifactRepository,
            FileParseArtifactRelationRepository relationRepository,
            FileParseInputItemRepository inputItemRepository,
            FileParseGroupRepository groupRepository,
            FileParseCandidateItemRepository candidateItemRepository,
            FileParseIssueRepository issueRepository,
            FileParseCheckpointRepository checkpointRepository,
            Supplier<Long> idSupplier,
            Clock clock
    ) {
        this.artifactRepository = Objects.requireNonNull(artifactRepository, "artifactRepository must not be null");
        this.relationRepository = Objects.requireNonNull(relationRepository, "relationRepository must not be null");
        this.inputItemRepository = Objects.requireNonNull(inputItemRepository, "inputItemRepository must not be null");
        this.groupRepository = Objects.requireNonNull(groupRepository, "groupRepository must not be null");
        this.candidateItemRepository = Objects.requireNonNull(
                candidateItemRepository,
                "candidateItemRepository must not be null"
        );
        this.issueRepository = Objects.requireNonNull(issueRepository, "issueRepository must not be null");
        this.checkpointRepository = Objects.requireNonNull(
                checkpointRepository,
                "checkpointRepository must not be null"
        );
        this.idSupplier = Objects.requireNonNull(idSupplier, "idSupplier must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    @Override
    public FileParseInputItem addInputItem(FileParseInputItemWrite command) {
        Objects.requireNonNull(command, "command must not be null");
        FileParseInputItem item = new FileParseInputItem(
                nextId("inputItemId"),
                command.tenantId(),
                command.sourceAppId(),
                command.requestId(),
                command.parentInputItemId(),
                command.sourceKind(),
                command.fileCode(),
                command.clientFileId(),
                command.originalFilenameSafe(),
                command.contentType(),
                command.sizeBytes(),
                command.checksumSha256(),
                command.memberPathSafe(),
                command.itemOrder(),
                command.state(),
                command.safeSummary(),
                command.createdByType(),
                command.createdById(),
                now()
        );
        inputItemRepository.save(item);
        return item;
    }

    public FileParseArtifact addArtifact(AddFileParseArtifactCommand command) {
        AddFileParseArtifactCommand requiredCommand = Objects.requireNonNull(command, "command must not be null");
        FileParseArtifact artifact = new FileParseArtifact(
                nextId("artifactId"),
                requiredCommand.tenantId(),
                requiredCommand.sourceAppId(),
                requiredCommand.requestId(),
                requiredCommand.inputItemId(),
                requiredCommand.stageReceiptId(),
                requiredCommand.artifactRole(),
                requiredCommand.fileCode(),
                requiredCommand.contentType(),
                requiredCommand.sizeBytes(),
                requiredCommand.checksumSha256(),
                requiredCommand.pageIndex(),
                requiredCommand.pageLabel(),
                requiredCommand.width(),
                requiredCommand.height(),
                requiredCommand.groupable(),
                requiredCommand.restricted(),
                requiredCommand.safeSummary(),
                requiredCommand.producedByType(),
                requiredCommand.producedById(),
                requiredCommand.producedByRef(),
                now()
        );
        artifactRepository.save(artifact);
        return artifact;
    }

    @Override
    public FileParseArtifact addArtifact(FileParseArtifactWrite command) {
        Objects.requireNonNull(command, "command must not be null");
        return addArtifact(new AddFileParseArtifactCommand(
                command.tenantId(),
                command.sourceAppId(),
                command.requestId(),
                command.inputItemId(),
                command.stageReceiptId(),
                command.artifactRole(),
                command.fileCode(),
                command.contentType(),
                command.sizeBytes(),
                command.checksumSha256(),
                command.pageIndex(),
                command.pageLabel(),
                command.width(),
                command.height(),
                command.groupable(),
                command.restricted(),
                command.safeSummary(),
                command.producedByType(),
                command.producedById(),
                command.producedByRef()
        ));
    }

    @Override
    public FileParseArtifact addFormalAiOutput(FileParseArtifactWrite command, FormalFileParseAiOutput proof) {
        var owner = proof.execution();
        if (!owner.tenantId().equals(command.tenantId()) || !owner.sourceAppId().equals(command.sourceAppId())
                || !owner.requestId().equals(command.requestId()) || !owner.stage().receiptId().equals(command.stageReceiptId())
                || proof.role() != command.artifactRole() || !proof.artifactReference().equals(command.producedByRef())
                || !proof.checksumSha256().equals(command.checksumSha256()) || proof.sizeBytes() != command.sizeBytes()
                || !"application/json".equals(command.contentType()) || !"SYSTEM".equals(command.producedByType())
                || command.producedById() != null || !command.restricted()) {
            throw new IllegalStateException("Formal AI workspace publication identity differs");
        }
        if (artifactRepository.existsWithFileAndRole(owner.tenantId(), owner.sourceAppId(), owner.requestId(),
                command.fileCode(), proof.role())) throw new IllegalStateException("Formal AI output was already published");
        return addArtifact(command);
    }

    @Override
    public FileParseArtifact requireFormalAiOutput(String fileCode, FormalFileParseAiOutput proof) {
        var owner = proof.execution();
        var rows = artifactRepository.findExactOutput(owner.tenantId(), owner.sourceAppId(), owner.requestId(), fileCode, proof.role());
        if (rows.size() != 1) throw new IllegalStateException("Original formal AI workspace publication is unavailable");
        var original = rows.getFirst();
        if (!proof.artifactReference().equals(original.producedByRef()) || !proof.checksumSha256().equals(original.checksumSha256())
                || proof.sizeBytes() != original.sizeBytes() || !"application/json".equals(original.contentType())
                || !"SYSTEM".equals(original.producedByType()) || original.producedById() != null || !original.restricted()) {
            throw new IllegalStateException("Original formal AI workspace publication differs");
        }
        return original;
    }

    @Override
    @Transactional
    public FileParseArtifact addRelatedArtifact(FileParseArtifactWrite command, Long parentArtifactId,
            FileParseArtifactRelationType relationType, int order) {
        return FileParseWorkspaceWriter.super.addRelatedArtifact(command, parentArtifactId, relationType, order);
    }

    public FileParseArtifactRelation addRelation(AddFileParseArtifactRelationCommand command) {
        AddFileParseArtifactRelationCommand requiredCommand = Objects.requireNonNull(command, "command must not be null");
        FileParseArtifactRelation relation = new FileParseArtifactRelation(
                nextId("relationId"),
                requiredCommand.tenantId(),
                requiredCommand.sourceAppId(),
                requiredCommand.requestId(),
                requiredCommand.parentArtifactId(),
                requiredCommand.childArtifactId(),
                requiredCommand.relationType(),
                requiredCommand.relationOrder(),
                requiredCommand.createdByType(),
                requiredCommand.createdById(),
                requiredCommand.createdByRef(),
                now()
        );
        relationRepository.save(relation);
        return relation;
    }

    @Override
    public FileParseArtifactRelation addArtifactRelation(FileParseArtifactRelationWrite command) {
        Objects.requireNonNull(command, "command must not be null");
        return addRelation(new AddFileParseArtifactRelationCommand(
                command.tenantId(),
                command.sourceAppId(),
                command.requestId(),
                command.parentArtifactId(),
                command.childArtifactId(),
                command.relationType(),
                command.relationOrder(),
                command.createdByType(),
                command.createdById(),
                command.createdByRef()
        ));
    }

    public FileParseGroup upsertGroup(UpsertFileParseGroupCommand command) {
        UpsertFileParseGroupCommand requiredCommand = Objects.requireNonNull(command, "command must not be null");
        Instant timestamp = now();
        return groupRepository.findByGroupCode(
                        requiredCommand.tenantId(),
                        requiredCommand.sourceAppId(),
                        requiredCommand.requestId(),
                        requiredCommand.groupCode()
                )
                .map(existing -> updateGroup(existing, requiredCommand, timestamp))
                .orElseGet(() -> createGroup(requiredCommand, timestamp));
    }

    @Override
    public FileParseGroup upsertGroup(FileParseGroupWrite command) {
        Objects.requireNonNull(command, "command must not be null");
        return upsertGroup(new UpsertFileParseGroupCommand(
                command.tenantId(),
                command.sourceAppId(),
                command.requestId(),
                command.groupCode(),
                command.groupType(),
                command.groupOrder(),
                command.state(),
                command.confidence(),
                command.safeSummary(),
                command.actorType(),
                command.actorId(),
                command.actorRef()
        ));
    }

    private FileParseGroup createGroup(UpsertFileParseGroupCommand requiredCommand, Instant timestamp) {
        FileParseGroup group = new FileParseGroup(
                nextId("groupId"),
                requiredCommand.tenantId(),
                requiredCommand.sourceAppId(),
                requiredCommand.requestId(),
                requiredCommand.groupCode(),
                requiredCommand.groupType(),
                requiredCommand.groupOrder(),
                requiredCommand.state(),
                requiredCommand.confidence(),
                requiredCommand.safeSummary(),
                0L,
                requiredCommand.actorType(),
                requiredCommand.actorId(),
                requiredCommand.actorRef(),
                timestamp,
                requiredCommand.actorType(),
                requiredCommand.actorId(),
                requiredCommand.actorRef(),
                timestamp
        );
        groupRepository.save(group);
        return group;
    }

    private FileParseGroup updateGroup(
            FileParseGroup existing,
            UpsertFileParseGroupCommand requiredCommand,
            Instant timestamp
    ) {
        requireSameScope(existing, requiredCommand);
        FileParseGroup updated = new FileParseGroup(
                existing.groupId(),
                existing.tenantId(),
                existing.sourceAppId(),
                existing.requestId(),
                existing.groupCode(),
                requiredCommand.groupType(),
                requiredCommand.groupOrder(),
                requiredCommand.state(),
                requiredCommand.confidence(),
                requiredCommand.safeSummary(),
                existing.versionNo() + 1,
                existing.createdByType(),
                existing.createdById(),
                existing.createdByRef(),
                existing.createdAt(),
                requiredCommand.actorType(),
                requiredCommand.actorId(),
                requiredCommand.actorRef(),
                timestamp
        );
        if (!groupRepository.compareAndUpdate(updated, existing.versionNo())) {
            throw new IllegalStateException("file parse group was modified concurrently: groupCode="
                    + requiredCommand.groupCode());
        }
        return updated;
    }

    @Transactional
    public void replaceGroupItems(ReplaceFileParseGroupItemsCommand command) {
        ReplaceFileParseGroupItemsCommand requiredCommand = Objects.requireNonNull(command, "command must not be null");
        Instant timestamp = now();
        List<FileParseGroupItem> items = requiredCommand.items().stream()
                .map(item -> new FileParseGroupItem(
                        nextId("groupItemId"),
                        requiredCommand.tenantId(),
                        requiredCommand.sourceAppId(),
                        requiredCommand.requestId(),
                        requiredCommand.groupId(),
                        item.artifactId(),
                        item.itemOrder(),
                        item.roleInGroup(),
                        requiredCommand.actorType(),
                        requiredCommand.actorId(),
                        requiredCommand.actorRef(),
                        timestamp
                ))
                .toList();
        groupRepository.replaceGroupItems(
                requiredCommand.tenantId(),
                requiredCommand.sourceAppId(),
                requiredCommand.requestId(),
                requiredCommand.groupId(),
                items
        );
    }

    @Override
    public void replaceGroupItems(FileParseGroupItemsWrite command) {
        Objects.requireNonNull(command, "command must not be null");
        replaceGroupItems(new ReplaceFileParseGroupItemsCommand(
                command.tenantId(),
                command.sourceAppId(),
                command.requestId(),
                command.groupId(),
                command.items().stream()
                        .map(item -> new ReplaceFileParseGroupItemsCommand.Item(
                                item.artifactId(),
                                item.itemOrder(),
                                item.roleInGroup()
                        ))
                        .toList(),
                command.actorType(),
                command.actorId(),
                command.actorRef()
        ));
    }

    private static void requireSameScope(FileParseGroup existing, UpsertFileParseGroupCommand command) {
        if (!Objects.equals(existing.tenantId(), command.tenantId())
                || !Objects.equals(existing.sourceAppId(), command.sourceAppId())
                || !Objects.equals(existing.requestId(), command.requestId())
                || !Objects.equals(existing.groupCode(), command.groupCode())) {
            throw new IllegalStateException("file parse group repository returned group outside requested scope");
        }
    }

    public FileParseCandidateItem addCandidateItem(AddFileParseCandidateItemCommand command) {
        AddFileParseCandidateItemCommand requiredCommand = Objects.requireNonNull(command, "command must not be null");
        Instant timestamp = now();
        FileParseCandidateItem item = new FileParseCandidateItem(
                nextId("candidateItemId"),
                requiredCommand.tenantId(),
                requiredCommand.sourceAppId(),
                requiredCommand.requestId(),
                requiredCommand.profileVersionId(),
                requiredCommand.resultId(),
                requiredCommand.groupId(),
                requiredCommand.itemCode(),
                requiredCommand.schemaVersion(),
                requiredCommand.candidatePayload(),
                requiredCommand.candidateDigest(),
                requiredCommand.qualityScore(),
                requiredCommand.issueCount(),
                requiredCommand.blockingIssueCount(),
                requiredCommand.state(),
                requiredCommand.safeSummary(),
                0L,
                requiredCommand.actorType(),
                requiredCommand.actorId(),
                requiredCommand.actorRef(),
                timestamp,
                requiredCommand.actorType(),
                requiredCommand.actorId(),
                requiredCommand.actorRef(),
                timestamp,
                null
        );
        candidateItemRepository.save(item);
        return item;
    }

    @Override
    public FileParseCandidateItem addCandidateItem(FileParseCandidateItemWrite command) {
        Objects.requireNonNull(command, "command must not be null");
        return addCandidateItem(new AddFileParseCandidateItemCommand(
                command.tenantId(), command.sourceAppId(), command.requestId(), command.profileVersionId(),
                command.resultId(), command.groupId(),
                command.itemCode(), command.schemaVersion(), command.candidatePayload(), command.candidateDigest(),
                command.qualityScore(), command.issueCount(), command.blockingIssueCount(), command.state(),
                command.safeSummary(), command.actorType(), command.actorId(), command.actorRef()
        ));
    }

    public FileParseIssue addIssue(AddFileParseIssueCommand command) {
        AddFileParseIssueCommand requiredCommand = Objects.requireNonNull(command, "command must not be null");
        FileParseIssue issue = new FileParseIssue(
                nextId("issueId"),
                requiredCommand.tenantId(),
                requiredCommand.sourceAppId(),
                requiredCommand.requestId(),
                requiredCommand.stageReceiptId(),
                requiredCommand.groupId(),
                requiredCommand.candidateItemId(),
                requiredCommand.artifactId(),
                requiredCommand.issueCode(),
                requiredCommand.severity(),
                requiredCommand.severity() == FileParseIssueSeverity.BLOCKING,
                requiredCommand.retryable(),
                requiredCommand.safeMessage(),
                requiredCommand.privateDetailRef(),
                requiredCommand.actorType(),
                requiredCommand.actorId(),
                requiredCommand.actorRef(),
                now()
        );
        issueRepository.save(issue);
        return issue;
    }

    @Override
    public FileParseIssue addIssue(FileParseIssueWrite command) {
        Objects.requireNonNull(command, "command must not be null");
        return addIssue(new AddFileParseIssueCommand(
                command.tenantId(), command.sourceAppId(), command.requestId(), command.stageReceiptId(),
                command.groupId(), command.candidateItemId(), command.artifactId(), command.issueCode(),
                command.severity(), command.retryable(), command.safeMessage(), command.privateDetailRef(),
                command.actorType(), command.actorId(), command.actorRef()
        ));
    }

    @Transactional
    public FileParseCheckpoint openCheckpoint(OpenFileParseCheckpointCommand command) {
        OpenFileParseCheckpointCommand requiredCommand = Objects.requireNonNull(command, "command must not be null");
        Instant createdAt = now();
        Instant deadline = requiredCommand.deadlineAt();
        if (requiredCommand.checkpointType() == FileParseCheckpointType.ROUTE_CONFIRMATION) {
            if (!"SYSTEM".equals(requiredCommand.actorType()) || requiredCommand.actorRef() == null
                    || deadline == null || !deadline.isAfter(createdAt)) {
                throw new FileParseStageExecutionException("FILE_PARSE_ROUTE_CONFIRMATION_INVALID", false);
            }
            var open = checkpointRepository.findOpen(
                    requiredCommand.tenantId(), requiredCommand.sourceAppId(), requiredCommand.requestId());
            if (open.isPresent()) {
                FileParseCheckpoint checkpoint = open.orElseThrow();
                requireSameRouteConfirmation(checkpoint, requiredCommand, createdAt);
                if (checkpoint.stageAttempt() == requiredCommand.stageAttempt()) {
                    return checkpoint;
                }
                retireOrphanedRouteConfirmation(checkpoint, requiredCommand.actorRef(), createdAt);
                if (checkpoint.deadlineAt().isBefore(deadline)) {
                    deadline = checkpoint.deadlineAt();
                }
            }
        }
        FileParseCheckpoint checkpoint = new FileParseCheckpoint(
                nextId("checkpointId"),
                requiredCommand.tenantId(),
                requiredCommand.sourceAppId(),
                requiredCommand.requestId(),
                requiredCommand.asyncJobId(),
                requiredCommand.stageCode(),
                requiredCommand.stageOrder(),
                requiredCommand.stageAttempt(),
                requiredCommand.checkpointType(),
                FileParseCheckpointState.OPEN,
                requiredCommand.checkpointPayload(),
                requiredCommand.safeSummary(),
                0L,
                deadline,
                requiredCommand.actorType(),
                requiredCommand.actorId(),
                requiredCommand.actorRef(),
                createdAt,
                null,
                null,
                null,
                null
        );
        checkpointRepository.save(checkpoint);
        return checkpoint;
    }

    private static void requireSameRouteConfirmation(
            FileParseCheckpoint checkpoint, OpenFileParseCheckpointCommand command, Instant now
    ) {
        if (checkpoint.checkpointType() != FileParseCheckpointType.ROUTE_CONFIRMATION
                || checkpoint.stageCode() != command.stageCode() || checkpoint.stageOrder() != command.stageOrder()
                || !checkpoint.asyncJobId().equals(command.asyncJobId())
                || checkpoint.stageAttempt() > command.stageAttempt()
                || !checkpoint.checkpointPayload().equals(command.checkpointPayload())
                || !checkpoint.safeSummary().equals(command.safeSummary())) {
            throw new FileParseStageExecutionException("FILE_PARSE_ROUTE_CONFIRMATION_DRIFT", false);
        }
        if (checkpoint.deadlineAt() == null || !checkpoint.deadlineAt().isAfter(now)) {
            throw new FileParseStageExecutionException("FILE_PARSE_ROUTE_CONFIRMATION_EXPIRED", false);
        }
    }

    private void retireOrphanedRouteConfirmation(FileParseCheckpoint checkpoint, String executionRef, Instant now) {
        // A worker can stop after opening the checkpoint and before publishing the waiting receipt.
        Map<String, Object> summary = new LinkedHashMap<>(checkpoint.safeSummary());
        summary.put("resolution", Map.of("decision", "CANCELLED", "reasonCode", "STAGE_ATTEMPT_SUPERSEDED"));
        if (!checkpointRepository.compareAndResolveSystemCheckpoint(
                checkpoint.tenantId(), checkpoint.sourceAppId(), checkpoint.checkpointId(), checkpoint.versionNo(),
                FileParseCheckpointState.CANCELLED, executionRef, now, summary)) {
            throw new FileParseStageExecutionException("FILE_PARSE_ROUTE_CONFIRMATION_STALE", true);
        }
    }

    @Override
    @Transactional
    public FileParseCheckpoint openCheckpoint(FileParseCheckpointWrite command) {
        Objects.requireNonNull(command, "command must not be null");
        return openCheckpoint(new OpenFileParseCheckpointCommand(
                command.tenantId(), command.sourceAppId(), command.requestId(), command.asyncJobId(), command.stageCode(),
                command.stageOrder(), command.stageAttempt(), command.checkpointType(), command.checkpointPayload(),
                command.safeSummary(), command.deadlineAt(), command.actorType(), command.actorId(), command.actorRef()
        ));
    }

    private Long nextId(String fieldName) {
        Long id = idSupplier.get();
        if (id == null || id < 1) {
            throw new IllegalStateException(fieldName + " supplier returned invalid id");
        }
        return id;
    }

    private Instant now() {
        return clock.instant();
    }
}
