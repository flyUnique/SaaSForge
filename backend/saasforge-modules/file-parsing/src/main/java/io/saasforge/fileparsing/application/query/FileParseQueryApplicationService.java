package io.saasforge.fileparsing.application.query;

import tools.jackson.databind.JsonNode;
import io.saasforge.fileparsing.application.operation.FileParseRecoveryEligibility;
import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.file.application.CreateInternalFileProcessingUrlCommand;
import io.saasforge.file.application.ExpectedFileBinding;
import io.saasforge.file.application.FileApplicationService;
import io.saasforge.file.application.InternalFileExecutionContext;
import io.saasforge.file.application.InternalFileProcessingUrl;
import io.saasforge.file.application.InternalArtifactFilenamePolicy;
import io.saasforge.file.application.InternalFileReference;
import io.saasforge.file.application.ReadReferencedInternalFileCommand;
import io.saasforge.fileparsing.port.FileParseArtifactContent;
import io.saasforge.fileparsing.core.business.FileParseBusinessAction;
import io.saasforge.fileparsing.core.business.FileParseBusinessContext;
import io.saasforge.fileparsing.core.business.FileParseBusinessHandler;
import io.saasforge.fileparsing.core.business.FileParseBusinessHandlerRegistry;
import io.saasforge.fileparsing.core.business.FileParseBusinessReadCriteria;
import io.saasforge.fileparsing.core.business.FileParseBusinessReadScope;
import io.saasforge.fileparsing.core.business.FileParseBusinessReference;
import io.saasforge.fileparsing.core.profile.FileParseProfile;
import io.saasforge.fileparsing.core.profile.FileParseProfileVersion;
import io.saasforge.fileparsing.core.flow.FileParseExecutionScope;
import io.saasforge.fileparsing.application.pipeline.FileParseStageWorkspaceLoader;
import io.saasforge.fileparsing.port.FileParseDocumentProfilePort;
import io.saasforge.fileparsing.core.request.FileParseRequestStatus;
import io.saasforge.fileparsing.core.stage.FileParseStageReceiptStatus;
import io.saasforge.fileparsing.core.layout.FileParsePdfLayoutEvidence;
import io.saasforge.fileparsing.core.workspace.FileParseArtifact;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;
import io.saasforge.fileparsing.core.workspace.FileParseCandidateItem;
import io.saasforge.fileparsing.core.workspace.FileParseCandidateItemState;
import io.saasforge.fileparsing.core.workspace.FileParseCheckpoint;
import io.saasforge.fileparsing.core.workspace.FileParseGroup;
import io.saasforge.fileparsing.core.workspace.FileParseIssue;
import io.saasforge.fileparsing.core.workspace.FileParseInputItem;
import io.saasforge.fileparsing.port.FileParseArtifactRepository;
import io.saasforge.fileparsing.port.FileParseCandidateItemRepository;
import io.saasforge.fileparsing.port.FileParseCheckpointRepository;
import io.saasforge.fileparsing.port.FileParseGroupRepository;
import io.saasforge.fileparsing.port.FileParseIssueRepository;
import io.saasforge.fileparsing.port.FileParseInputItemRepository;
import io.saasforge.fileparsing.port.FileParseProfileRepository;
import io.saasforge.fileparsing.port.FileParseRequestRepository;
import io.saasforge.fileparsing.port.FileParseRequestSnapshot;
import io.saasforge.fileparsing.port.FileParseResultRepository;
import io.saasforge.fileparsing.port.FileParseResultSnapshot;
import io.saasforge.fileparsing.port.FileParseStageReceiptRepository;
import io.saasforge.fileparsing.port.FileParseStageReceiptSnapshot;
import io.saasforge.security.SecurityContext;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

public class FileParseQueryApplicationService {

    private static final Set<String> SENSITIVE_FIELD_TOKENS = Set.of(
            "candidatepayload",
            "candidateplaintext",
            "providerraw",
            "rawbody",
            "rawresponse",
            "ocrtext",
            "aitext",
            "prompt",
            "modelresponse",
            "signedurl",
            "presignedurl",
            "url",
            "uri",
            "endpoint",
            "secret",
            "token"
    );
    private static final Object FILTERED_SAFE_VALUE = new Object();
    private static final int DIAGNOSTIC_CONTENT_MAX_BYTES = 20 * 1024 * 1024;
    private static final InternalArtifactFilenamePolicy ARTIFACT_FILENAMES = new InternalArtifactFilenamePolicy();
    private static final Set<FileParseArtifactRole> DIAGNOSTIC_CONTENT_ROLES = Set.of(
            FileParseArtifactRole.INPUT, FileParseArtifactRole.ARCHIVE_MEMBER,
            FileParseArtifactRole.PREPROCESS_PAGE, FileParseArtifactRole.NATIVE_TEXT
    );
    private static final Set<String> DIAGNOSTIC_CONTENT_TYPES = Set.of(
            "image/png", "image/jpeg", "image/webp", "application/pdf",
            "text/plain", "application/json", "text/csv"
    );
    private static final Set<FileParseArtifactRole> PREVIEW_ARTIFACT_ROLES = Set.of(
            FileParseArtifactRole.INPUT,
            FileParseArtifactRole.ARCHIVE_MEMBER,
            FileParseArtifactRole.PREPROCESS_PAGE
    );
    private static final Set<String> PREVIEW_CONTENT_TYPES = Set.of(
            "application/pdf",
            "image/jpeg",
            "image/png",
            "image/webp"
    );

    private final FileParseRequestRepository requestRepository;
    private final FileParseProfileRepository profileRepository;
    private final FileParseResultRepository resultRepository;
    private final FileParseStageReceiptRepository receiptRepository;
    private final FileParseCandidateItemRepository candidateItemRepository;
    private final FileParseArtifactRepository artifactRepository;
    private final FileParseGroupRepository groupRepository;
    private final FileParseIssueRepository issueRepository;
    private final FileParseCheckpointRepository checkpointRepository;
    private final FileParseInputItemRepository inputItemRepository;
    private final AsyncJobRepository asyncJobRepository;
    private final FileParseBusinessHandlerRegistry handlerRegistry;
    private final Clock clock;
    private final FileParseDocumentProfilePort documentProfiles;
    private final FileParseStageWorkspaceLoader workspaceLoader;

    private final FileApplicationService fileApplicationService;
    private FileParseRecoveryEligibility recoveryEligibility = new FileParseRecoveryEligibility(request -> false);

    public FileParseQueryApplicationService(
            FileParseRequestRepository requestRepository,
            FileParseProfileRepository profileRepository,
            FileParseResultRepository resultRepository,
            FileParseStageReceiptRepository receiptRepository,
            FileParseCandidateItemRepository candidateItemRepository,
            AsyncJobRepository asyncJobRepository,
            FileParseBusinessHandlerRegistry handlerRegistry
    ) {
        this(
                requestRepository,
                profileRepository,
                resultRepository,
                receiptRepository,
                candidateItemRepository,
                null,
                null,
                null,
                null,
                asyncJobRepository,
                handlerRegistry,
                Clock.systemUTC(),
                null
        );
    }

    public FileParseQueryApplicationService(
            FileParseRequestRepository requestRepository,
            FileParseProfileRepository profileRepository,
            FileParseResultRepository resultRepository,
            FileParseStageReceiptRepository receiptRepository,
            FileParseCandidateItemRepository candidateItemRepository,
            AsyncJobRepository asyncJobRepository,
            FileParseBusinessHandlerRegistry handlerRegistry,
            Clock clock
    ) {
        this(
                requestRepository,
                profileRepository,
                resultRepository,
                receiptRepository,
                candidateItemRepository,
                null,
                null,
                null,
                null,
                asyncJobRepository,
                handlerRegistry,
                clock,

                null
        );
    }

    public FileParseQueryApplicationService(
            FileParseRequestRepository requestRepository,
            FileParseProfileRepository profileRepository,
            FileParseResultRepository resultRepository,
            FileParseStageReceiptRepository receiptRepository,
            FileParseCandidateItemRepository candidateItemRepository,
            FileParseArtifactRepository artifactRepository,
            FileParseGroupRepository groupRepository,
            FileParseIssueRepository issueRepository,
            FileParseCheckpointRepository checkpointRepository,
            AsyncJobRepository asyncJobRepository,
            FileParseBusinessHandlerRegistry handlerRegistry
    ) {
        this(
                requestRepository,
                profileRepository,
                resultRepository,
                receiptRepository,
                candidateItemRepository,
                artifactRepository,
                groupRepository,
                issueRepository,
                checkpointRepository,
                asyncJobRepository,
                handlerRegistry,
                Clock.systemUTC(),
                null
        );
    }

    public FileParseQueryApplicationService(
            FileParseRequestRepository requestRepository,
            FileParseProfileRepository profileRepository,
            FileParseResultRepository resultRepository,
            FileParseStageReceiptRepository receiptRepository,
            FileParseCandidateItemRepository candidateItemRepository,
            FileParseArtifactRepository artifactRepository,
            FileParseGroupRepository groupRepository,
            FileParseIssueRepository issueRepository,
            FileParseCheckpointRepository checkpointRepository,
            AsyncJobRepository asyncJobRepository,
            FileParseBusinessHandlerRegistry handlerRegistry,
            Clock clock
    ) {
        this(
                requestRepository,
                profileRepository,
                resultRepository,
                receiptRepository,
                candidateItemRepository,
                artifactRepository,
                groupRepository,
                issueRepository,
                checkpointRepository,
                asyncJobRepository,
                handlerRegistry,
                clock,

                null
        );
    }

    public FileParseQueryApplicationService(
            FileParseRequestRepository requestRepository,
            FileParseProfileRepository profileRepository,
            FileParseResultRepository resultRepository,
            FileParseStageReceiptRepository receiptRepository,
            FileParseCandidateItemRepository candidateItemRepository,
            FileParseArtifactRepository artifactRepository,
            FileParseGroupRepository groupRepository,
            FileParseIssueRepository issueRepository,
            FileParseCheckpointRepository checkpointRepository,
            AsyncJobRepository asyncJobRepository,
            FileParseBusinessHandlerRegistry handlerRegistry,
            Clock clock,
            FileApplicationService fileApplicationService
    ) {
        this(
                requestRepository,
                profileRepository,
                resultRepository,
                receiptRepository,
                candidateItemRepository,
                artifactRepository,
                groupRepository,
                issueRepository,
                checkpointRepository,
                asyncJobRepository,
                handlerRegistry,
                clock,

                fileApplicationService,
                null
        );
    }

    public FileParseQueryApplicationService(
            FileParseRequestRepository requestRepository,
            FileParseProfileRepository profileRepository,
            FileParseResultRepository resultRepository,
            FileParseStageReceiptRepository receiptRepository,
            FileParseCandidateItemRepository candidateItemRepository,
            FileParseArtifactRepository artifactRepository,
            FileParseGroupRepository groupRepository,
            FileParseIssueRepository issueRepository,
            FileParseCheckpointRepository checkpointRepository,
            AsyncJobRepository asyncJobRepository,
            FileParseBusinessHandlerRegistry handlerRegistry,
            Clock clock,
            FileApplicationService fileApplicationService,
            FileParseInputItemRepository inputItemRepository
    ) {
        this(requestRepository, profileRepository, resultRepository, receiptRepository, candidateItemRepository,
                artifactRepository, groupRepository, issueRepository, checkpointRepository, asyncJobRepository,
                handlerRegistry, clock, fileApplicationService, inputItemRepository, null, null, true);
    }

    public FileParseQueryApplicationService(FileParseRequestRepository requestRepository,
            FileParseProfileRepository profileRepository, FileParseResultRepository resultRepository,
            FileParseStageReceiptRepository receiptRepository, FileParseCandidateItemRepository candidateItemRepository,
            FileParseArtifactRepository artifactRepository, FileParseGroupRepository groupRepository,
            FileParseIssueRepository issueRepository, FileParseCheckpointRepository checkpointRepository,
            AsyncJobRepository asyncJobRepository, FileParseBusinessHandlerRegistry handlerRegistry, Clock clock,
            FileApplicationService fileApplicationService, FileParseInputItemRepository inputItemRepository,
            FileParseDocumentProfilePort documentProfiles, FileParseStageWorkspaceLoader workspaceLoader) {
        this(requestRepository, profileRepository, resultRepository, receiptRepository, candidateItemRepository,
                artifactRepository, groupRepository, issueRepository, checkpointRepository, asyncJobRepository,
                handlerRegistry, clock, fileApplicationService, inputItemRepository, documentProfiles, workspaceLoader, false);
    }

    private FileParseQueryApplicationService(FileParseRequestRepository requestRepository,
            FileParseProfileRepository profileRepository, FileParseResultRepository resultRepository,
            FileParseStageReceiptRepository receiptRepository, FileParseCandidateItemRepository candidateItemRepository,
            FileParseArtifactRepository artifactRepository, FileParseGroupRepository groupRepository,
            FileParseIssueRepository issueRepository, FileParseCheckpointRepository checkpointRepository,
            AsyncJobRepository asyncJobRepository, FileParseBusinessHandlerRegistry handlerRegistry, Clock clock,
            FileApplicationService fileApplicationService, FileParseInputItemRepository inputItemRepository,
            FileParseDocumentProfilePort documentProfiles, FileParseStageWorkspaceLoader workspaceLoader, boolean requestOnly) {
        if (!requestOnly) {
            Objects.requireNonNull(documentProfiles, "documentProfiles must not be null");
            Objects.requireNonNull(workspaceLoader, "workspaceLoader must not be null");
        }
        this.documentProfiles = documentProfiles;
        this.workspaceLoader = workspaceLoader;
        this.requestRepository = Objects.requireNonNull(requestRepository, "requestRepository must not be null");
        this.profileRepository = Objects.requireNonNull(profileRepository, "profileRepository must not be null");
        this.resultRepository = Objects.requireNonNull(resultRepository, "resultRepository must not be null");
        this.receiptRepository = Objects.requireNonNull(receiptRepository, "receiptRepository must not be null");
        this.candidateItemRepository = Objects.requireNonNull(
                candidateItemRepository,
                "candidateItemRepository must not be null"
        );
        this.artifactRepository = artifactRepository;
        this.groupRepository = groupRepository;
        this.issueRepository = issueRepository;
        this.checkpointRepository = checkpointRepository;
        this.inputItemRepository = inputItemRepository;
        this.asyncJobRepository = Objects.requireNonNull(asyncJobRepository, "asyncJobRepository must not be null");
        this.handlerRegistry = Objects.requireNonNull(handlerRegistry, "handlerRegistry must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");

        this.fileApplicationService = fileApplicationService;
    }

    public FileParseQueryApplicationService withRecoveryEligibility(FileParseRecoveryEligibility eligibility) {
        this.recoveryEligibility = Objects.requireNonNull(eligibility, "eligibility must not be null");
        return this;
    }

    @Transactional(readOnly = true)
    public FileParseRequestPage page(FileParseRequestPageQuery query) {
        Objects.requireNonNull(query, "query must not be null");
        SecurityContext context = requireContext(query.context());
        FileParseProfile profile = profileRepository.findProfile(context.appId(), query.profileCode())
                .orElseThrow(() -> new IllegalArgumentException("file parse profile not found"));
        FileParseBusinessHandler handler = handlerRegistry.require(profile.businessHandlerCode());
        FileParseBusinessReadScope scope = handler.resolveReadScope(
                businessContext(context),
                FileParseBusinessAction.READ,
                new FileParseBusinessReadCriteria(query.profileCode(), query.keyword())
        );
        if (scope == null || (!scope.global() && scope.allowedBizIds().isEmpty())) {
            return new FileParseRequestPage(List.of(), 0, query.pageNo(), query.pageSize());
        }
        int offset = (query.pageNo() - 1) * query.pageSize();
        boolean filteredByStatus = !query.statuses().isEmpty();
        boolean filteredByBiz = query.bizId() != null;
        long total;
        List<FileParseRequestSnapshot> snapshots;
        if (filteredByBiz && filteredByStatus) {
            total = requestRepository.countByScope(
                    context.tenantId(),
                    context.appId(),
                    query.profileCode(),
                    query.keyword(),
                    query.bizId(),
                    scope,
                    query.statuses()
            );
            snapshots = requestRepository.pageByScope(
                    context.tenantId(),
                    context.appId(),
                    query.profileCode(),
                    query.keyword(),
                    query.bizId(),
                    scope,
                    query.statuses(),
                    offset,
                    query.pageSize()
            );
        } else if (filteredByBiz) {
            total = requestRepository.countByScope(
                    context.tenantId(),
                    context.appId(),
                    query.profileCode(),
                    query.keyword(),
                    query.bizId(),
                    scope
            );
            snapshots = requestRepository.pageByScope(
                    context.tenantId(),
                    context.appId(),
                    query.profileCode(),
                    query.keyword(),
                    query.bizId(),
                    scope,
                    offset,
                    query.pageSize()
            );
        } else if (filteredByStatus) {
            total = requestRepository.countByScope(
                    context.tenantId(),
                    context.appId(),
                    query.profileCode(),
                    query.keyword(),
                    scope,
                    query.statuses()
            );
            snapshots = requestRepository.pageByScope(
                    context.tenantId(),
                    context.appId(),
                    query.profileCode(),
                    query.keyword(),
                    scope,
                    query.statuses(),
                    offset,
                    query.pageSize()
            );
        } else {
            total = requestRepository.countByScope(
                    context.tenantId(),
                    context.appId(),
                    query.profileCode(),
                    query.keyword(),
                    scope
            );
            snapshots = requestRepository.pageByScope(
                    context.tenantId(),
                    context.appId(),
                    query.profileCode(),
                    query.keyword(),
                    scope,
                    offset,
                    query.pageSize()
            );
        }
        if (snapshots.isEmpty()) {
            return new FileParseRequestPage(List.of(), total, query.pageNo(), query.pageSize());
        }
        requirePageAccess(context, snapshots);
        Map<Long, FileParseIssue> failures = latestFailureIssues(context, snapshots);
        List<Long> requestIds = snapshots.stream().map(FileParseRequestSnapshot::requestId).toList();
        Map<Long, FileParseResultSnapshot> results = new LinkedHashMap<>();
        resultRepository.findByRequestIds(context.tenantId(), context.appId(), requestIds)
                .forEach(result -> results.put(result.requestId(), result));
        Map<Long, List<FileParseArtifact>> artifacts = new LinkedHashMap<>();
        if (artifactRepository != null) {
            artifactRepository.findByRequestIds(context.tenantId(), context.appId(), requestIds)
                    .forEach(artifact -> artifacts.computeIfAbsent(artifact.requestId(), ignored -> new ArrayList<>())
                            .add(artifact));
        }
        Map<Long, String> originalFilenames = originalFilenames(context, snapshots, requestIds);
        Set<Long> jobIds = new HashSet<>();
        snapshots.forEach(request -> jobIds.add(request.asyncJobId()));
        Map<Long, AsyncJob> jobs = new LinkedHashMap<>();
        asyncJobRepository.findByIds(context.tenantId(), jobIds).stream()
                .filter(job -> Objects.equals(job.sourceAppId(), context.appId()))
                .forEach(job -> jobs.put(job.jobId(), job));
        Map<Long, FileParseCheckpoint> checkpoints = new LinkedHashMap<>();
        if (checkpointRepository != null) {
            checkpointRepository.findLatestByRequestIds(context.tenantId(), context.appId(), requestIds)
                    .forEach(checkpoint -> checkpoints.put(checkpoint.requestId(), checkpoint));
        }
        Map<Long, FileParseStageReceiptSnapshot> receipts = new LinkedHashMap<>();
        receiptRepository.findLatestByRequestIds(context.tenantId(), context.appId(), requestIds)
                .forEach(receipt -> receipts.put(receipt.requestId(), receipt));
        List<FileParseRequestView> items = snapshots.stream()
                .map(request -> toListView(
                        request,
                        failures.get(request.requestId()),
                        results.get(request.requestId()),
                        artifacts.getOrDefault(request.requestId(), List.of()),
                        jobs.get(request.asyncJobId()),
                        checkpoints.get(request.requestId()),
                        receipts.get(request.requestId()),
                        originalFilenames.get(request.requestId())
                ))
                .toList();
        return new FileParseRequestPage(items, total, query.pageNo(), query.pageSize());
    }

    @Transactional(readOnly = true)
    public List<FileParseRequestStatusView> statuses(FileParseRequestStatusQuery query) {
        SecurityContext context = requireContext(query.context());
        FileParseProfile profile = profileRepository.findProfile(context.appId(), query.profileCode())
                .orElseThrow(() -> new IllegalArgumentException("file parse profile not found"));
        FileParseBusinessHandler handler = handlerRegistry.require(profile.businessHandlerCode());
        FileParseBusinessReadScope scope = handler.resolveReadScope(businessContext(context),
                FileParseBusinessAction.READ, new FileParseBusinessReadCriteria(query.profileCode(), null));
        if (scope == null || (!scope.global() && scope.allowedBizIds().isEmpty())) return List.of();
        List<FileParseRequestSnapshot> requests = requestRepository.findStatusSnapshots(
                context.tenantId(), context.appId(), query.profileCode(), query.bizId(), scope, query.requestIds());
        Set<BusinessReadCheck> checked = new HashSet<>();
        for (FileParseRequestSnapshot request : requests) {
            requireRequestScope(context, request);
            requireBusinessAccess(context, request, request.businessHandlerCode(), FileParseBusinessAction.READ, checked);
        }
        requests.forEach(request -> requireTargetAccess(context, request, FileParseBusinessAction.READ, checked));
        Map<Long, FileParseIssue> failures = latestFailureIssues(context, requests);
        Map<Long, FileParseRequestStatusView> views = new LinkedHashMap<>();
        requests.forEach(request -> views.put(request.requestId(),
                FileParseRequestStatusView.from(request, Optional.ofNullable(failures.get(request.requestId()))
                        .map(FileParseIssue::safeMessage).orElse(null))));
        return query.requestIds().stream().map(views::get).filter(Objects::nonNull).toList();
    }

    @Transactional(readOnly = true)
    public FileParseRequestView get(SecurityContext context, Long requestId) {
        SecurityContext safeContext = requireContext(context);
        FileParseRequestSnapshot request = requestRepository.findSnapshotById(
                        safeContext.tenantId(),
                        safeContext.appId(),
                        requireId(requestId, "requestId")
                )
                .orElseThrow(() -> new IllegalArgumentException("file parse request not found"));
        AuthorizedRequest authorized = requireRequestAccess(safeContext, request, FileParseBusinessAction.READ);
        return toDetailView(request, authorized.groups());
    }

    /** Authorizes technical views through the same current source and target Handler checks as request/candidate reads. */
    public FileParseRequestSnapshot authorizeTechnicalRead(SecurityContext context, Long requestId, boolean sensitive) {
        return loadRequestForAction(requireContext(context), requestId,
                sensitive ? FileParseBusinessAction.READ_SENSITIVE : FileParseBusinessAction.READ).request();
    }

    /** Protected source and PDF layout bytes. Diagnostic proof qualification remains a separate read path. */
    public FileParseArtifactContent readArtifactContent(SecurityContext context, Long requestId, Long artifactId) {
        SecurityContext current = requireContext(context);
        FileParseRequestSnapshot request = loadRequestForAction(current, requestId,
                FileParseBusinessAction.READ_SENSITIVE).request();
        if (fileApplicationService == null || artifactRepository == null) {
            throw new IllegalStateException("file parse artifact content is not configured");
        }
        Long requiredArtifactId = requireId(artifactId, "artifactId");
        FileParseArtifact artifact = artifactRepository.findByRequestId(
                        request.tenantId(), request.sourceAppId(), request.requestId()).stream()
                .filter(item -> requiredArtifactId.equals(item.artifactId())
                        && request.tenantId().equals(item.tenantId())
                        && request.sourceAppId().equals(item.sourceAppId())
                        && request.requestId().equals(item.requestId()))
                .findFirst().orElseThrow(() -> new IllegalArgumentException("file parse artifact not found"));
        boolean pdfLayout = FileParsePdfLayoutEvidence.isReadable(artifact);
        Set<String> allowedContentTypes = pdfLayout ? Set.of("application/json") : DIAGNOSTIC_CONTENT_TYPES;
        if ((!pdfLayout && !DIAGNOSTIC_CONTENT_ROLES.contains(artifact.artifactRole()))
                || !allowedContentTypes.contains(artifact.contentType())
                || artifact.sizeBytes() > DIAGNOSTIC_CONTENT_MAX_BYTES
                || !artifact.checksumSha256().matches("[0-9a-f]{64}")) {
            throw new IllegalArgumentException("file parse artifact content is not readable");
        }
        var command = new ReadReferencedInternalFileCommand(
                new InternalFileExecutionContext(current.appContext(),
                        "FILE_PARSE_REQUEST:" + request.requestId() + ":file-parse-diagnostic-body"),
                request.tenantId(), InternalFileReference.fileCode(artifact.fileCode()),
                new ExpectedFileBinding("FILE_PARSE_REQUEST", request.requestId().toString(), artifact.artifactRole().name()),
                "file_parse_diagnostic_body", allowedContentTypes);
        var metadata = fileApplicationService.describeReferencedInternalFile(command);
        requireArtifactContentMetadata(artifact, metadata.fileCode(), metadata.contentType(),
                metadata.sizeBytes(), metadata.checksumSha256());
        var content = fileApplicationService.readReferencedInternalFile(command, DIAGNOSTIC_CONTENT_MAX_BYTES);
        requireArtifactContentMetadata(artifact, content.fileCode(), content.contentType(),
                content.sizeBytes(), content.checksumSha256());
        byte[] bytes = content.bytes();
        if (bytes.length != artifact.sizeBytes() || !artifact.checksumSha256().equals(Sha256Digests.bytes(bytes))) {
            throw new IllegalStateException("file parse artifact content differs from its recorded digest or length");
        }
        return new FileParseArtifactContent(artifact.fileCode(),
                ARTIFACT_FILENAMES.filename(artifact.fileCode(), artifact.contentType()), artifact.contentType(),
                artifact.sizeBytes(), artifact.checksumSha256(), bytes);
    }

    private static void requireArtifactContentMetadata(FileParseArtifact artifact, String fileCode,
            String contentType, Long sizeBytes, String digest) {
        if (!artifact.fileCode().equals(fileCode) || !artifact.contentType().equals(contentType)
                || !Objects.equals(artifact.sizeBytes(), sizeBytes) || !artifact.checksumSha256().equals(digest)) {
            throw new IllegalStateException("file parse artifact metadata differs from its bound file");
        }
    }

    @Transactional(readOnly = true)
    public FileParseArtifactPreviewUrlView createArtifactPreviewUrl(
            SecurityContext context,
            Long requestId,
            Long artifactId
    ) {
        SecurityContext safeContext = requireContext(context);
        FileParseRequestSnapshot request = loadRequestForAction(
                safeContext,
                requestId,
                FileParseBusinessAction.READ
        ).request();
        if (fileApplicationService == null || artifactRepository == null) {
            throw new IllegalStateException("file parse artifact preview is not configured");
        }
        Long requiredArtifactId = requireId(artifactId, "artifactId");
        FileParseArtifact artifact = artifactRepository.findByRequestId(
                        request.tenantId(),
                        request.sourceAppId(),
                        request.requestId()
                )
                .stream()
                .filter(item -> Objects.equals(item.artifactId(), requiredArtifactId))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("file parse artifact not found"));
        if (!PREVIEW_ARTIFACT_ROLES.contains(artifact.artifactRole())) {
            throw new IllegalArgumentException("file parse artifact is not previewable");
        }
        InternalFileProcessingUrl previewUrl = fileApplicationService.createInternalProcessingUrl(
                new CreateInternalFileProcessingUrlCommand(
                        request.tenantId(),
                        artifact.fileCode(),
                        "file-parse-artifact-preview",
                        PREVIEW_CONTENT_TYPES,
                        new ExpectedFileBinding(
                                "FILE_PARSE_REQUEST",
                                request.requestId().toString(),
                                artifact.artifactRole().name()
                        )
                ),
                new InternalFileExecutionContext(
                        safeContext.appContext(),
                        "FILE_PARSE_REQUEST:" + request.requestId() + ":file-parse-artifact-preview"
                )
        );
        return new FileParseArtifactPreviewUrlView(
                request.requestId(),
                artifact.artifactId(),
                artifact.fileCode(),
                previewUrl.url(),
                previewUrl.filename(),
                previewUrl.contentType(),
                previewUrl.expiresAt()
        );
    }

    @Transactional(readOnly = true)
    public List<FileParseCandidateItemView> listCandidateItems(SecurityContext context, Long requestId) {
        SecurityContext safeContext = requireContext(context);
        AuthorizedRequest authorized = loadRequestForAction(safeContext, requestId, FileParseBusinessAction.READ);
        return authorized.candidateItems().stream()
                .filter(item -> item.state() != FileParseCandidateItemState.DELETED)
                .map(FileParseQueryApplicationService::toCandidateItemView)
                .toList();
    }

    @Transactional(readOnly = true)
    public FileParseSensitiveCandidateItemView getCandidateItem(
            SecurityContext context,
            Long requestId,
            Long candidateItemId
    ) {
        SecurityContext safeContext = requireContext(context);
        AuthorizedRequest authorized = loadRequestForAction(
                safeContext,
                requestId,
                FileParseBusinessAction.READ_SENSITIVE
        );
        FileParseRequestSnapshot request = authorized.request();
        FileParseCandidateItem item = candidateItemRepository.findById(
                        request.tenantId(),
                        request.sourceAppId(),
                        request.requestId(),
                        requireId(candidateItemId, "candidateItemId")
                )
                .orElseThrow(() -> new IllegalArgumentException("file parse candidate item not found"));
        requireCandidateBinding(request, item, authorized.profiles());
        if (item.redactedAt() != null) {
            throw new IllegalStateException("file parse candidate payload is REDACTED");
        }

        return toSensitiveCandidateItemView(item);
    }

    /**
     * Current metadata authorization only; no payload read, storage read, or audit side
     * effect.
     */
    public FileParseArtifact authorizeNativeText(
            SecurityContext context, Long requestId, Long artifactId) {
        return authorizeNativeText(context, requestId, artifactId, null);
    }

    public FileParseArtifact authorizeNativeTextFile(
            SecurityContext context, Long requestId, String fileCode) {
        if (fileCode == null || fileCode.isBlank())
            throw new IllegalArgumentException("native file is required");
        return authorizeNativeText(context, requestId, null, fileCode);
    }

    public enum NativeTextUnavailable {
        REQUEST_MISSING, REQUEST_NOT_READY, RESULT_MISSING, RESULT_REDACTED,
        ARTIFACT_MISSING, ARTIFACT_NOT_FINALIZED
    }

    /** Only persisted source facts produce an unavailable result; dependency failures propagate. */
    public record NativeTextInspection(FileParseArtifact artifact, NativeTextUnavailable reason) {
        public NativeTextInspection {
            if ((artifact == null) == (reason == null))
                throw new IllegalArgumentException("exactly one native text outcome is required");
        }
    }

    public NativeTextInspection inspectNativeText(SecurityContext context, Long requestId, Long artifactId) {
        return inspectNativeText(context, requestId, artifactId, null);
    }

    private FileParseArtifact authorizeNativeText(
            SecurityContext context, Long requestId, Long artifactId, String fileCode) {
        var inspection = inspectNativeText(context, requestId, artifactId, fileCode);
        if (inspection.artifact() != null) return inspection.artifact();
        // Preserve the exact public authorization API exception classes/messages.
        throw switch (inspection.reason()) {
            case REQUEST_MISSING -> new IllegalArgumentException("file parse request not found");
            case REQUEST_NOT_READY -> new IllegalStateException("native source request is not ready");
            case RESULT_MISSING -> new IllegalStateException("native source result is unavailable");
            case RESULT_REDACTED -> new IllegalStateException("native source is unavailable");
            case ARTIFACT_MISSING -> new IllegalArgumentException("native source artifact is unavailable");
            case ARTIFACT_NOT_FINALIZED -> new IllegalStateException("native source artifact is not finalized");
        };
    }

    private NativeTextInspection inspectNativeText(
            SecurityContext context, Long requestId, Long artifactId, String fileCode) {
        var safe = requireContext(context);
        var request = requestRepository.findSnapshotById(safe.tenantId(), safe.appId(),
                requireId(requestId, "requestId")).orElse(null);
        if (request == null) return new NativeTextInspection(null, NativeTextUnavailable.REQUEST_MISSING);
        requireRequestAccess(safe, request, FileParseBusinessAction.READ_SENSITIVE);
        if (!Set.of(FileParseRequestStatus.CANDIDATE_READY, FileParseRequestStatus.PARTIALLY_READY,
                FileParseRequestStatus.ACCEPTED, FileParseRequestStatus.PARTIALLY_ACCEPTED).contains(request.status()))
            return new NativeTextInspection(null, NativeTextUnavailable.REQUEST_NOT_READY);
        var result = resultRepository.findByRequestId(safe.tenantId(), safe.appId(), requestId).orElse(null);
        if (result == null) return new NativeTextInspection(null, NativeTextUnavailable.RESULT_MISSING);
        if (artifactRepository == null) throw new IllegalStateException("native source is unavailable");
        var artifact = artifactRepository.findByRequestId(safe.tenantId(), safe.appId(), requestId).stream()
                .filter(a -> artifactId == null ? a.fileCode().equals(fileCode) : a.artifactId().equals(artifactId))
                .filter(a -> a.artifactRole() == io.saasforge.fileparsing.core.workspace.FileParseArtifactRole.NATIVE_TEXT)
                .findFirst().orElse(null);
        if (artifact == null) return new NativeTextInspection(null, NativeTextUnavailable.ARTIFACT_MISSING);
        var receipt = artifact.stageReceiptId() == null ? null
                : receiptRepository.findByRequestId(safe.tenantId(), safe.appId(), requestId).stream()
                .filter(candidate -> candidate.receiptId().equals(artifact.stageReceiptId()))
                .findFirst()
                .orElse(null);
        if (receipt == null || receipt.status() != FileParseStageReceiptStatus.SUCCEEDED)
            return new NativeTextInspection(null, NativeTextUnavailable.ARTIFACT_NOT_FINALIZED);
        if (receipt.outputRedactedAt() != null)
            return new NativeTextInspection(null, NativeTextUnavailable.RESULT_REDACTED);
        return new NativeTextInspection(artifact, null);
    }

    private record AuthorizedRequest(FileParseRequestSnapshot request, Map<Long, FileParseProfileVersion> profiles,
            List<FileParseGroup> groups, List<FileParseCandidateItem> candidateItems) { }

    private AuthorizedRequest loadRequestForAction(
            SecurityContext context,
            Long requestId,
            FileParseBusinessAction action
    ) {
        FileParseRequestSnapshot request = requestRepository.findSnapshotById(
                        context.tenantId(),
                        context.appId(),
                        requireId(requestId, "requestId")
                )
                .orElseThrow(() -> new IllegalArgumentException("file parse request not found"));
        return requireRequestAccess(context, request, action);
    }

    private AuthorizedRequest requireRequestAccess(SecurityContext context, FileParseRequestSnapshot request,
            FileParseBusinessAction action) {
        return requireRequestAccess(context, request, action, new HashSet<>());
    }

    private AuthorizedRequest requireRequestAccess(SecurityContext context, FileParseRequestSnapshot request,
            FileParseBusinessAction action, Set<BusinessReadCheck> checked) {
        requireRequestScope(context, request);
        requireBusinessAccess(context, request, request.businessHandlerCode(), action, checked);
        return requireTargetAccess(context, request, action, checked);
    }

    private void requirePageAccess(SecurityContext context, List<FileParseRequestSnapshot> requests) {
        Set<BusinessReadCheck> checked = new HashSet<>();
        for (FileParseRequestSnapshot request : requests) {
            requireRequestScope(context, request);
            requireBusinessAccess(context, request, request.businessHandlerCode(), FileParseBusinessAction.READ, checked);
        }
        if (workspaceLoader == null) {
            requests.forEach(request -> requireTargetAccess(context, request, FileParseBusinessAction.READ, checked));
            return;
        }
        var workspaces = workspaceLoader.loadReadAccess(context.tenantId(), context.appId(),
                requests.stream().map(FileParseRequestSnapshot::requestId).toList());
        var queries = requests.stream().map(request -> new FileParseDocumentProfilePort.RequestGroups(
                new FileParseExecutionScope(request.tenantId(), request.sourceAppId(), request.requestId()),
                new ArrayList<>(readGroupIds(request, workspaces.get(request.requestId()))), request.profileVersionId())).toList();
        var profiles = documentProfiles.resolveForRequests(context.tenantId(), context.appId(), queries);
        for (int index = 0; index < requests.size(); index++) {
            var request = requests.get(index);
            var query = queries.get(index);
            requireResolvedTargetAccess(context, request, FileParseBusinessAction.READ, checked,
                    workspaces.get(request.requestId()), new LinkedHashSet<>(query.groupIds()), profiles.get(query.scope()));
        }
    }

    private AuthorizedRequest requireTargetAccess(SecurityContext context, FileParseRequestSnapshot request,
            FileParseBusinessAction action, Set<BusinessReadCheck> checked) {
        requireRequestScope(context, request);
        if (workspaceLoader == null) {
            List<FileParseCandidateItem> candidates = candidateItemRepository.findByRequestId(
                    request.tenantId(), request.sourceAppId(), request.requestId());
            candidates.forEach(item -> requireCandidateBinding(request, item, Map.of()));
            return new AuthorizedRequest(request, Map.of(), null, candidates);
        }
        var workspace = workspaceLoader.loadReadAccess(request);
        return requireTargetAccess(context, request, action, checked, workspace);
    }

    private AuthorizedRequest requireTargetAccess(SecurityContext context, FileParseRequestSnapshot request,
            FileParseBusinessAction action, Set<BusinessReadCheck> checked,
            FileParseStageWorkspaceLoader.ReadAccessWorkspace workspace) {
        requireRequestScope(context, request);
        Set<Long> groupIds = readGroupIds(request, workspace);
        Map<Long, FileParseProfileVersion> bindings = documentProfiles.resolveForGroups(new FileParseExecutionScope(
                request.tenantId(), request.sourceAppId(), request.requestId()), new ArrayList<>(groupIds),
                request.profileVersionId());
        return requireResolvedTargetAccess(context, request, action, checked, workspace, groupIds, bindings);
    }

    private static Set<Long> readGroupIds(FileParseRequestSnapshot request,
            FileParseStageWorkspaceLoader.ReadAccessWorkspace workspace) {
        Set<Long> groupIds = new LinkedHashSet<>();
        for (FileParseGroup group : workspace.groups()) {
            requireGroupScope(request, group);
            groupIds.add(group.groupId());
        }
        for (FileParseCandidateItem item : workspace.candidateItems()) {
            requireCandidateScope(request, item);
            groupIds.add(item.groupId());
        }
        return groupIds;
    }

    private static void requireGroupScope(FileParseRequestSnapshot request, FileParseGroup group) {
        if (!request.requestId().equals(group.requestId()) || !request.sourceAppId().equals(group.sourceAppId())
                || !request.tenantId().equals(group.tenantId())) {
            throw new IllegalStateException("file parse group scope does not match request");
        }
    }

    private static Set<Long> readGroupIds(FileParseRequestSnapshot request,
            FileParseStageWorkspaceLoader.PageReadAccessWorkspace workspace) {
        Set<Long> groupIds = new LinkedHashSet<>();
        for (FileParseGroup group : workspace.groups()) {
            requireGroupScope(request, group);
            groupIds.add(group.groupId());
        }
        for (var item : workspace.candidateItems()) {
            requireCandidateScope(request, item.tenantId(), item.sourceAppId(), item.requestId());
            groupIds.add(item.groupId());
        }
        return groupIds;
    }

    private void requireResolvedTargetAccess(SecurityContext context, FileParseRequestSnapshot request,
            FileParseBusinessAction action, Set<BusinessReadCheck> checked,
            FileParseStageWorkspaceLoader.PageReadAccessWorkspace workspace, Set<Long> groupIds,
            Map<Long, FileParseProfileVersion> bindings) {
        requireTargetProfiles(context, request, action, checked, groupIds, bindings);
        for (var item : workspace.candidateItems()) {
            requireCandidateScope(request, item.tenantId(), item.sourceAppId(), item.requestId());
            requireCandidateProfile(request, item.profileVersionId(), item.groupId(), bindings);
        }
    }

    private AuthorizedRequest requireResolvedTargetAccess(SecurityContext context, FileParseRequestSnapshot request,
            FileParseBusinessAction action, Set<BusinessReadCheck> checked,
            FileParseStageWorkspaceLoader.ReadAccessWorkspace workspace, Set<Long> groupIds,
            Map<Long, FileParseProfileVersion> bindings) {
        requireTargetProfiles(context, request, action, checked, groupIds, bindings);
        workspace.candidateItems().forEach(item -> requireCandidateBinding(request, item, bindings));
        return new AuthorizedRequest(request, bindings, workspace.groups(), workspace.candidateItems());
    }

    private void requireTargetProfiles(SecurityContext context, FileParseRequestSnapshot request,
            FileParseBusinessAction action, Set<BusinessReadCheck> checked, Set<Long> groupIds,
            Map<Long, FileParseProfileVersion> bindings) {
        if (bindings == null) throw new IllegalStateException("file parse document profile bindings are unavailable");
        for (Long groupId : groupIds) {
            FileParseProfileVersion profile = bindings.get(groupId);
            if (profile == null || !request.sourceAppId().equals(profile.appId())
                    || profile.status() != FileParseProfileVersion.Status.PUBLISHED) {
                throw new IllegalStateException("file parse document profile is not published in the request App");
            }
            requireBusinessAccess(context, request, profile.businessHandlerCode(), action, checked);
        }
    }

    private void requireCandidateBinding(FileParseRequestSnapshot request, FileParseCandidateItem item,
            Map<Long, FileParseProfileVersion> bindings) {
        requireCandidateScope(request, item);
        requireCandidateProfile(request, item.profileVersionId(), item.groupId(), bindings);
    }

    private void requireCandidateProfile(FileParseRequestSnapshot request, Long profileVersionId, Long groupId,
            Map<Long, FileParseProfileVersion> bindings) {
        if (documentProfiles == null) {
            if (!request.profileVersionId().equals(profileVersionId)) {
                throw new IllegalStateException("file parse candidate profile does not match request-only query");
            }
            return;
        }
        FileParseProfileVersion profile = bindings.get(groupId);
        if (profile == null || !profileVersionId.equals(profile.profileVersionId())) {
            throw new IllegalStateException("file parse candidate profile does not match frozen group binding");
        }
    }

    private static void requireCandidateScope(FileParseRequestSnapshot request, FileParseCandidateItem item) {
        requireCandidateScope(request, item.tenantId(), item.sourceAppId(), item.requestId());
    }

    private static void requireCandidateScope(FileParseRequestSnapshot request, Long tenantId, Long sourceAppId,
            Long requestId) {
        if (!request.requestId().equals(requestId) || !request.tenantId().equals(tenantId)
                || !request.sourceAppId().equals(sourceAppId)) {
            throw new IllegalStateException("file parse candidate scope does not match request");
        }
    }

    private record BusinessReadCheck(String handlerCode, FileParseBusinessReference reference,
            FileParseBusinessAction action) { }

    /** Successful decisions are reused only within the caller's operation and trusted context. */
    private void requireBusinessAccess(SecurityContext context, FileParseRequestSnapshot request,
            String handlerCode, FileParseBusinessAction action, Set<BusinessReadCheck> checked) {
        BusinessReadCheck key = new BusinessReadCheck(handlerCode, businessReference(request), action);
        if (!checked.contains(key)) {
            handlerRegistry.require(handlerCode).requireAccess(businessContext(context), key.reference(), action);
            checked.add(key);
        }
    }

    private static void requireRequestScope(SecurityContext context, FileParseRequestSnapshot request) {
        if (!context.appId().equals(request.sourceAppId()) || !context.tenantId().equals(request.tenantId())) {
            throw new IllegalStateException("file parse request scope does not match trusted context");
        }
    }

    private FileParseRequestView toView(FileParseRequestSnapshot request) {
        return toView(request, List.of(), List.of(), List.of(), List.of(), request.activeCheckpointId());
    }

    private Map<Long, FileParseIssue> latestFailureIssues(SecurityContext context, List<FileParseRequestSnapshot> requests) {
        List<Long> failedIds = requests.stream().filter(request -> request.status() == FileParseRequestStatus.FAILED)
                .map(FileParseRequestSnapshot::requestId).toList();
        Map<Long, FileParseIssue> failures = new LinkedHashMap<>();
        if (issueRepository != null && !failedIds.isEmpty()) {
            issueRepository.findLatestByRequestIds(context.tenantId(), context.appId(), failedIds)
                    .forEach(issue -> failures.putIfAbsent(issue.requestId(), issue));
        }
        return failures;
    }

    private FileParseRequestView toListView(
            FileParseRequestSnapshot request,
            FileParseIssue failure,
            FileParseResultSnapshot result,
            List<FileParseArtifact> artifacts,
            AsyncJob job,
            FileParseCheckpoint checkpoint,
            FileParseStageReceiptSnapshot latestReceipt,
            String originalFilename
    ) {
        return toView(
                request,
                artifacts.stream().map(FileParseQueryApplicationService::toArtifactView).toList(),
                List.of(),
                failure == null ? List.of() : List.of(toIssueView(failure)),
                List.of(),
                request.activeCheckpointId(),
                Optional.ofNullable(result),
                Optional.ofNullable(job),
                Optional.ofNullable(latestReceipt),
                Optional.ofNullable(checkpoint).map(FileParseCheckpoint::safeSummary),
                null,
                originalFilename
        );
    }

    private FileParseRequestView toDetailView(FileParseRequestSnapshot request, List<FileParseGroup> checkedGroups) {
        Instant calculatedAt = clock.instant();
        List<FileParseStageReceiptSnapshot> receipts = receiptRepository.findByRequestId(
                request.tenantId(), request.sourceAppId(), request.requestId());
        List<FileParseStageTimelineView> stageTimeline = receipts.stream()
                .map(receipt -> toStageTimelineView(receipt, calculatedAt, request.terminalAt()))
                .toList();
        Optional<FileParseResultSnapshot> result = resultRepository.findByRequestId(
                request.tenantId(), request.sourceAppId(), request.requestId());
        Optional<AsyncJob> job = asyncJobRepository.findById(
                request.tenantId(), request.sourceAppId(), request.asyncJobId());
        Optional<FileParseStageReceiptSnapshot> latestReceipt = receipts.stream()
                .max(FileParseQueryApplicationService::compareReceiptSequence);
        return toView(
                request,
                artifactViews(request),
                checkedGroups == null ? groupViews(request)
                        : checkedGroups.stream().map(FileParseQueryApplicationService::toGroupView).toList(),
                issueViews(request),
                stageTimeline,
                activeCheckpointId(request),
                result,
                job,
                latestReceipt,
                checkpointSummary(request),
                FileParseTimingAnalyzer.analyze(request, receipts, calculatedAt),
                originalFilename(request)
        );
    }

    private FileParseRequestView toView(
            FileParseRequestSnapshot request,
            List<FileParseArtifactView> artifacts,
            List<FileParseGroupView> groups,
            List<FileParseIssueView> issues,
            List<FileParseStageTimelineView> stageTimeline,
            Long activeCheckpointId
    ) {
        Optional<FileParseResultSnapshot> result = resultRepository.findByRequestId(
                request.tenantId(),
                request.sourceAppId(),
                request.requestId()
        );
        Optional<AsyncJob> job = asyncJobRepository.findById(
                request.tenantId(),
                request.sourceAppId(),
                request.asyncJobId()
        );
        return toView(
                request,
                artifacts,
                groups,
                issues,
                stageTimeline,
                activeCheckpointId,
                result,
                job,
                receiptRepository.findLatestByRequestId(
                        request.tenantId(), request.sourceAppId(), request.requestId()),
                checkpointSummary(request),
                null,
                originalFilename(request)
        );
    }

    private FileParseRequestView toView(
            FileParseRequestSnapshot request,
            List<FileParseArtifactView> artifacts,
            List<FileParseGroupView> groups,
            List<FileParseIssueView> issues,
            List<FileParseStageTimelineView> stageTimeline,
            Long activeCheckpointId,
            Optional<FileParseResultSnapshot> result,
            Optional<AsyncJob> job,
            Optional<FileParseStageReceiptSnapshot> latestReceipt,
            Optional<Map<String, Object>> checkpointSummary,
            FileParseTimingAnalysisView timingAnalysis,
            String originalFilename
    ) {
        return new FileParseRequestView(
                request.requestId(),
                request.profileCode(),
                request.bizType(),
                request.bizId(),
                request.inputFileCode(),
                request.status(),
                request.inputItemCount(),
                request.artifactCount(),
                request.groupCount(),
                request.candidateItemCount(),
                request.blockingIssueCount(),
                request.warningIssueCount(),
                result.map(FileParseResultSnapshot::qualityScore).orElse(null),
                result.map(FileParseResultSnapshot::issueCount).orElse(null),
                requestSafeSummary(result, checkpointSummary, originalFilename),
                artifacts,
                groups,
                issues,
                stageTimeline,
                activeCheckpointId,
                recoveryEligibility.retryEligible(request, result.isPresent(), job, latestReceipt),
                recoveryEligibility.cancelEligible(request, result.isPresent(), job),
                request.detailStatusRevealed(),
                request.asyncJobId(),
                request.createdAt(),
                request.candidateReadyAt(),
                request.terminalAt(),
                request.versionNo(),
                request.currentStageCode(),
                timingAnalysis
        );
    }

    private List<FileParseArtifactView> artifactViews(FileParseRequestSnapshot request) {
        if (artifactRepository == null) {
            return List.of();
        }
        return artifactRepository.findByRequestId(request.tenantId(), request.sourceAppId(), request.requestId())
                .stream()
                .map(FileParseQueryApplicationService::toArtifactView)
                .toList();
    }

    private List<FileParseGroupView> groupViews(FileParseRequestSnapshot request) {
        if (groupRepository == null) {
            return List.of();
        }
        return groupRepository.findByRequestId(request.tenantId(), request.sourceAppId(), request.requestId())
                .stream()
                .map(FileParseQueryApplicationService::toGroupView)
                .toList();
    }

    private List<FileParseIssueView> issueViews(FileParseRequestSnapshot request) {
        if (issueRepository == null) {
            return List.of();
        }
        return issueRepository.findByRequestId(request.tenantId(), request.sourceAppId(), request.requestId())
                .stream()
                .map(FileParseQueryApplicationService::toIssueView)
                .toList();
    }

    private Long activeCheckpointId(FileParseRequestSnapshot request) {
        if (request.activeCheckpointId() != null || checkpointRepository == null) {
            return request.activeCheckpointId();
        }
        return checkpointRepository.findOpen(request.tenantId(), request.sourceAppId(), request.requestId())
                .map(FileParseCheckpoint::checkpointId)
                .orElse(null);
    }

    private static FileParseArtifactView toArtifactView(FileParseArtifact artifact) {
        return new FileParseArtifactView(
                artifact.artifactId(),
                artifact.inputItemId(),
                artifact.stageReceiptId(),
                artifact.artifactRole().name(),
                artifact.fileCode(),
                artifact.contentType(),
                artifact.sizeBytes(),
                artifact.checksumSha256(),
                artifact.pageIndex(),
                artifact.pageLabel(),
                artifact.width(),
                artifact.height(),
                artifact.groupable(),
                artifact.restricted(),
                safeSummary(artifact.safeSummary()),
                artifact.createdAt()
        );
    }

    private static FileParseGroupView toGroupView(FileParseGroup group) {
        return new FileParseGroupView(
                group.groupId(),
                group.groupCode(),
                group.groupType(),
                group.groupOrder(),
                group.state().name(),
                group.confidence(),
                safeSummary(group.safeSummary()),
                group.createdAt(),
                group.updatedAt()
        );
    }

    private static FileParseIssueView toIssueView(FileParseIssue issue) {
        return new FileParseIssueView(
                issue.issueId(),
                issue.stageReceiptId(),
                issue.groupId(),
                issue.candidateItemId(),
                issue.artifactId(),
                issue.issueCode(),
                issue.severity().name(),
                issue.blocking(),
                issue.retryable(),
                issue.safeMessage(),
                issue.raisedAt()
        );
    }

    private static FileParseStageTimelineView toStageTimelineView(
            FileParseStageReceiptSnapshot receipt,
            Instant calculatedAt,
            Instant requestTerminalAt
    ) {
        return new FileParseStageTimelineView(
                receipt.receiptId(),
                receipt.stageCode().name(),
                receipt.stageOrder(),
                receipt.processorCode(),
                receipt.processorVersion(),
                receipt.stageAttempt(),
                receipt.jobAttempt(),
                receipt.executionTarget().name(),
                receipt.invocationCode(),
                receipt.status().name(),
                receipt.errorCode(),
                receipt.retryable(),
                receipt.callbackDeadline(),
                receipt.createdAt(),
                receipt.dispatchedAt(),
                receipt.completedAt(),
                safeSummary(receipt.safeMetrics()),
                FileParseTimingAnalyzer.durationMs(receipt, calculatedAt, requestTerminalAt)
        );
    }

    private static int compareReceiptSequence(
            FileParseStageReceiptSnapshot left,
            FileParseStageReceiptSnapshot right
    ) {
        int stageOrder = Integer.compare(left.stageOrder(), right.stageOrder());
        if (stageOrder != 0) {
            return stageOrder;
        }
        return left.receiptId().compareTo(right.receiptId());
    }

    private static Map<String, Object> requestSafeSummary(
            Optional<FileParseResultSnapshot> result,
            Optional<Map<String, Object>> rawCheckpointSummary,
            String originalFilename
    ) {
        Map<String, Object> resultSummary = result
                .map(FileParseResultSnapshot::safeSummary)
                .map(FileParseQueryApplicationService::safeSummary)
                .orElse(Map.of());
        if (resultSummary.containsKey("preparseSummary")) {
            return withOriginalFilename(resultSummary, originalFilename);
        }
        Optional<Map<String, Object>> checkpointSummary = rawCheckpointSummary
                .map(FileParseQueryApplicationService::safeSummary);
        if (resultSummary.isEmpty()) {
            return withOriginalFilename(checkpointSummary.orElse(Map.of()), originalFilename);
        }
        Object preparseSummary = checkpointSummary
                .map(summary -> summary.get("preparseSummary"))
                .orElse(null);
        if (preparseSummary == null) {
            return withOriginalFilename(resultSummary, originalFilename);
        }
        Map<String, Object> values = new LinkedHashMap<>(resultSummary);
        values.put("preparseSummary", preparseSummary);
        return withOriginalFilename(values, originalFilename);
    }

    private static Map<String, Object> withOriginalFilename(Map<String, Object> summary, String originalFilename) {
        if (originalFilename == null || originalFilename.isBlank()) {
            return summary;
        }
        Map<String, Object> values = new LinkedHashMap<>(summary);
        values.put("originalName", originalFilename);
        return Map.copyOf(values);
    }

    private Map<Long, String> originalFilenames(
            SecurityContext context,
            List<FileParseRequestSnapshot> requests,
            List<Long> requestIds
    ) {
        if (inputItemRepository == null || requestIds.isEmpty()) {
            return Map.of();
        }
        Map<Long, List<FileParseInputItem>> itemsByRequest = new LinkedHashMap<>();
        inputItemRepository.findByRequestIds(context.tenantId(), context.appId(), requestIds)
                .forEach(item -> itemsByRequest.computeIfAbsent(item.requestId(), ignored -> new ArrayList<>()).add(item));
        Map<Long, String> filenames = new LinkedHashMap<>();
        for (FileParseRequestSnapshot request : requests) {
            primaryOriginalFilename(request, itemsByRequest.getOrDefault(request.requestId(), List.of()))
                    .ifPresent(filename -> filenames.put(request.requestId(), filename));
        }
        return Map.copyOf(filenames);
    }

    private String originalFilename(FileParseRequestSnapshot request) {
        if (inputItemRepository == null) {
            return null;
        }
        return primaryOriginalFilename(request, inputItemRepository.findByRequestId(
                request.tenantId(), request.sourceAppId(), request.requestId())).orElse(null);
    }

    private static Optional<String> primaryOriginalFilename(
            FileParseRequestSnapshot request,
            List<FileParseInputItem> inputItems
    ) {
        FileParseInputItem primaryInput = inputItems.stream()
                .filter(item -> item.itemOrder() == 0)
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("file parse request primary input is missing"));
        if (!Objects.equals(primaryInput.fileCode(), request.inputFileCode())) {
            throw new IllegalStateException("file parse request primary input does not match inputFileCode");
        }
        return Optional.ofNullable(primaryInput.originalFilenameSafe())
                .filter(filename -> filename != null && !filename.isBlank());
    }

    private static boolean isCandidatePendingReview(FileParseRequestStatus status) {
        return status == FileParseRequestStatus.CANDIDATE_READY || status == FileParseRequestStatus.PARTIALLY_READY;
    }

    private Optional<Map<String, Object>> checkpointSummary(FileParseRequestSnapshot request) {
        if (checkpointRepository == null) {
            return Optional.empty();
        }
        if (request.status() == FileParseRequestStatus.WAITING_CONFIRMATION) {
            return checkpointRepository.findOpen(request.tenantId(), request.sourceAppId(), request.requestId())
                    .map(FileParseCheckpoint::safeSummary);
        }
        if (!isCandidatePendingReview(request.status())
                && request.status() != FileParseRequestStatus.PROCESSING
                && request.status() != FileParseRequestStatus.WAITING_CALLBACK) {
            return Optional.empty();
        }
        return checkpointRepository.findLatestByRequestId(request.tenantId(), request.sourceAppId(), request.requestId())
                .map(FileParseCheckpoint::safeSummary);
    }

    private static Map<String, Object> safeSummary(Map<String, Object> source) {
        if (source == null || source.isEmpty()) {
            return Map.of();
        }
        Map<String, Object> values = new LinkedHashMap<>();
        for (Map.Entry<String, Object> entry : source.entrySet()) {
            String key = entry.getKey();
            if (isSensitiveField(key)) {
                continue;
            }
            Object safeValue = safeValue(entry.getValue());
            if (safeValue != FILTERED_SAFE_VALUE && safeValue != null) {
                values.put(key, safeValue);
            }
        }
        return Map.copyOf(values);
    }

    private static Object safeValue(Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof Map<?, ?> map) {
            Map<String, Object> nested = new LinkedHashMap<>();
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                String key = String.valueOf(entry.getKey());
                if (!isSensitiveField(key)) {
                    Object safeValue = safeValue(entry.getValue());
                    if (safeValue != FILTERED_SAFE_VALUE && safeValue != null) {
                        nested.put(key, safeValue);
                    }
                }
            }
            return Map.copyOf(nested);
        }
        if (value instanceof Iterable<?> iterable) {
            List<Object> nested = new ArrayList<>();
            for (Object item : iterable) {
                Object safeValue = safeValue(item);
                if (safeValue != FILTERED_SAFE_VALUE && safeValue != null) {
                    nested.add(safeValue);
                }
            }
            return List.copyOf(nested);
        }
        if (value instanceof JsonNode node) {
            return safeJsonNode(node);
        }
        if (value instanceof String text) {
            String normalized = text.trim().toLowerCase(Locale.ROOT);
            if (normalized.startsWith("http://") || normalized.startsWith("https://")) {
                return FILTERED_SAFE_VALUE;
            }
        }
        return value;
    }

    private static Object safeJsonNode(JsonNode node) {
        if (node == null || node.isNull() || node.isMissingNode()) {
            return null;
        }
        if (node.isObject()) {
            Map<String, Object> nested = new LinkedHashMap<>();
            node.properties().forEach(entry -> {
                if (!isSensitiveField(entry.getKey())) {
                    Object safeValue = safeJsonNode(entry.getValue());
                    if (safeValue != FILTERED_SAFE_VALUE && safeValue != null) {
                        nested.put(entry.getKey(), safeValue);
                    }
                }
            });
            return Map.copyOf(nested);
        }
        if (node.isArray()) {
            List<Object> nested = new ArrayList<>();
            node.forEach(item -> {
                Object safeValue = safeJsonNode(item);
                if (safeValue != FILTERED_SAFE_VALUE && safeValue != null) {
                    nested.add(safeValue);
                }
            });
            return List.copyOf(nested);
        }
        if (node.isTextual()) {
            return safeValue(node.textValue());
        }
        if (node.isNumber()) {
            return node.numberValue();
        }
        if (node.isBoolean()) {
            return node.booleanValue();
        }
        return safeValue(node.asText(null));
    }

    private static boolean isSensitiveField(String fieldName) {
        if (fieldName == null || fieldName.isBlank()) {
            return true;
        }
        String normalized = fieldName.replace("_", "").replace("-", "").toLowerCase(Locale.ROOT);
        if ("candidate".equals(normalized) || "candidatedigest".equals(normalized)) {
            return true;
        }
        return SENSITIVE_FIELD_TOKENS.stream()
                .anyMatch(token -> normalized.equals(token) || normalized.contains(token));
    }

    private static FileParseCandidateItemView toCandidateItemView(FileParseCandidateItem item) {
        return new FileParseCandidateItemView(
                item.candidateItemId(),
                item.requestId(),
                item.resultId(),
                item.groupId(),
                item.itemCode(),
                item.schemaVersion(),
                item.state(),
                item.candidateDigest(),
                item.qualityScore(),
                item.issueCount(),
                item.blockingIssueCount(),
                safeSummary(item.safeSummary()),
                item.versionNo(),
                item.createdAt(),
                item.updatedAt()
        );
    }

    private static FileParseSensitiveCandidateItemView toSensitiveCandidateItemView(FileParseCandidateItem item) {
        return new FileParseSensitiveCandidateItemView(
                item.candidateItemId(),
                item.requestId(),
                item.resultId(),
                item.groupId(),
                item.itemCode(),
                item.schemaVersion(),
                item.state(),
                item.candidateDigest(),
                item.qualityScore(),
                item.issueCount(),
                item.blockingIssueCount(),
                safeSummary(item.safeSummary()),
                item.versionNo(),
                item.candidatePayload(),
                item.createdAt(),
                item.updatedAt()
        );
    }

    private static FileParseBusinessReference businessReference(FileParseRequestSnapshot request) {
        return new FileParseBusinessReference(request.bizType(), request.bizId());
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
        return Objects.requireNonNull(value, fieldName + " must not be null");
    }
}
