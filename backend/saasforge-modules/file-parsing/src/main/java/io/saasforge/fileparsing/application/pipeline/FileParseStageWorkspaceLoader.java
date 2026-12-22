package io.saasforge.fileparsing.application.pipeline;

import io.saasforge.fileparsing.core.workspace.FileParseCandidateItem;
import io.saasforge.fileparsing.core.workspace.FileParseGroup;
import io.saasforge.fileparsing.port.FileParseArtifactRepository;
import io.saasforge.fileparsing.port.FileParseCandidateItemRepository;
import io.saasforge.fileparsing.port.FileParseCheckpointRepository;
import io.saasforge.fileparsing.port.FileParseGroupRepository;
import io.saasforge.fileparsing.port.FileParseInputItemRepository;
import io.saasforge.fileparsing.port.FileParseIssueRepository;
import io.saasforge.fileparsing.port.FileParseRequestRepository;
import io.saasforge.fileparsing.port.FileParseRequestSnapshot;

import java.util.List;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

public final class FileParseStageWorkspaceLoader {

    private final FileParseRequestRepository requestRepository;
    private final FileParseInputItemRepository inputItemRepository;
    private final FileParseArtifactRepository artifactRepository;
    private final FileParseGroupRepository groupRepository;
    private final FileParseCandidateItemRepository candidateItemRepository;
    private final FileParseIssueRepository issueRepository;
    private final FileParseCheckpointRepository checkpointRepository;

    public FileParseStageWorkspaceLoader(
            FileParseRequestRepository requestRepository,
            FileParseInputItemRepository inputItemRepository,
            FileParseArtifactRepository artifactRepository,
            FileParseGroupRepository groupRepository,
            FileParseCandidateItemRepository candidateItemRepository,
            FileParseIssueRepository issueRepository,
            FileParseCheckpointRepository checkpointRepository
    ) {
        this.requestRepository = Objects.requireNonNull(requestRepository, "requestRepository must not be null");
        this.inputItemRepository = Objects.requireNonNull(inputItemRepository, "inputItemRepository must not be null");
        this.artifactRepository = Objects.requireNonNull(artifactRepository, "artifactRepository must not be null");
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
    }

    /** Metadata required for source/target read authorization; execution workspace loading remains separate. */
    public ReadAccessWorkspace loadReadAccess(FileParseRequestSnapshot request) {
        Objects.requireNonNull(request, "request must not be null");
        RequestScope scope = new RequestScope(request.tenantId(), request.sourceAppId(), request.requestId());
        return new ReadAccessWorkspace(
                groupRepository.findByRequestId(scope.tenantId(), scope.sourceAppId(), scope.requestId()),
                candidateItemRepository.findByRequestId(scope.tenantId(), scope.sourceAppId(), scope.requestId())
        );
    }

    public Map<Long, PageReadAccessWorkspace> loadReadAccess(Long tenantId, Long sourceAppId, List<Long> requestIds) {
        FileParseWorkspaceCommandSupport.requireId(tenantId, "tenantId");
        FileParseWorkspaceCommandSupport.requireId(sourceAppId, "sourceAppId");
        List<Long> ids = List.copyOf(Objects.requireNonNull(requestIds, "requestIds must not be null"));
        Map<Long, List<FileParseGroup>> groups = new LinkedHashMap<>();
        Map<Long, List<FileParseCandidateItemRepository.ReadBinding>> candidates = new LinkedHashMap<>();
        for (Long id : ids) {
            FileParseWorkspaceCommandSupport.requireId(id, "requestId");
            groups.put(id, new ArrayList<>());
            candidates.put(id, new ArrayList<>());
        }
        if (ids.isEmpty()) return Map.of();
        for (FileParseGroup group : groupRepository.findByRequestIds(tenantId, sourceAppId, ids)) {
            if (!tenantId.equals(group.tenantId()) || !sourceAppId.equals(group.sourceAppId())
                    || !groups.containsKey(group.requestId())) {
                throw new IllegalStateException("file parse group scope does not match request page");
            }
            groups.get(group.requestId()).add(group);
        }
        for (var item : candidateItemRepository.findByRequestIds(tenantId, sourceAppId, ids)) {
            if (!tenantId.equals(item.tenantId()) || !sourceAppId.equals(item.sourceAppId())
                    || !candidates.containsKey(item.requestId())) {
                throw new IllegalStateException("file parse candidate scope does not match request page");
            }
            candidates.get(item.requestId()).add(item);
        }
        Map<Long, PageReadAccessWorkspace> result = new LinkedHashMap<>();
        groups.forEach((id, rows) -> result.put(id, new PageReadAccessWorkspace(rows, candidates.get(id))));
        return Map.copyOf(result);
    }

    public record PageReadAccessWorkspace(List<FileParseGroup> groups,
            List<FileParseCandidateItemRepository.ReadBinding> candidateItems) {
        public PageReadAccessWorkspace {
            groups = List.copyOf(groups);
            candidateItems = List.copyOf(candidateItems);
        }
    }

    public record ReadAccessWorkspace(List<FileParseGroup> groups, List<FileParseCandidateItem> candidateItems) {
        public ReadAccessWorkspace {
            groups = List.copyOf(groups);
            candidateItems = List.copyOf(candidateItems);
        }
    }

    public FileParseStageWorkspace load(RequestScope scope) {
        RequestScope requiredScope = Objects.requireNonNull(scope, "scope must not be null");
        FileParseRequestSnapshot request = requestRepository.findSnapshotById(
                        requiredScope.tenantId(),
                        requiredScope.sourceAppId(),
                        requiredScope.requestId()
                )
                .orElseThrow(() -> new IllegalArgumentException("file parse request not found"));
        return new FileParseStageWorkspace(
                request,
                inputItemRepository.findByRequestId(
                        requiredScope.tenantId(),
                        requiredScope.sourceAppId(),
                        requiredScope.requestId()
                ),
                artifactRepository.findByRequestId(
                        requiredScope.tenantId(),
                        requiredScope.sourceAppId(),
                        requiredScope.requestId()
                ),
                groupRepository.findByRequestId(
                        requiredScope.tenantId(),
                        requiredScope.sourceAppId(),
                        requiredScope.requestId()
                ),
                groupRepository.findItemsByRequestId(
                        requiredScope.tenantId(),
                        requiredScope.sourceAppId(),
                        requiredScope.requestId()
                ),
                candidateItemRepository.findByRequestId(
                        requiredScope.tenantId(),
                        requiredScope.sourceAppId(),
                        requiredScope.requestId()
                ),
                issueRepository.findByRequestId(
                        requiredScope.tenantId(),
                        requiredScope.sourceAppId(),
                        requiredScope.requestId()
                ),
                checkpointRepository.findOpen(
                        requiredScope.tenantId(),
                        requiredScope.sourceAppId(),
                        requiredScope.requestId()
                )
        );
    }

    public record RequestScope(
            Long tenantId,
            Long sourceAppId,
            Long requestId
    ) {

        public RequestScope {
            tenantId = FileParseWorkspaceCommandSupport.requireId(tenantId, "tenantId");
            sourceAppId = FileParseWorkspaceCommandSupport.requireId(sourceAppId, "sourceAppId");
            requestId = FileParseWorkspaceCommandSupport.requireId(requestId, "requestId");
        }
    }
}
