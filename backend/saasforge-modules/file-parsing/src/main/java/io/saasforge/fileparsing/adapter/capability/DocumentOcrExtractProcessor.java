package io.saasforge.fileparsing.adapter.capability;

import io.saasforge.fileparsing.port.FileParsePublishedOcrSettlement;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.fileparsing.application.scheduling.FileParseNativeOcrSource;
import io.saasforge.fileparsing.application.scheduling.FileParseNativeOcrRecoveryAttempt;
import org.springframework.dao.DataAccessException;
import io.saasforge.file.application.FileStorageException;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.stage.FileParseArtifactRelationWrite;
import io.saasforge.fileparsing.core.stage.FileParseArtifactWrite;
import io.saasforge.fileparsing.core.stage.FileParseStorageProof;
import io.saasforge.fileparsing.core.workspace.FileParseArtifact;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRelationType;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;
import io.saasforge.fileparsing.core.workspace.FileParseGroup;
import io.saasforge.fileparsing.core.workspace.FileParseGroupItem;
import io.saasforge.fileparsing.core.workspace.FileParseGroupItemRole;
import io.saasforge.fileparsing.core.workspace.FileParseGroupState;
import io.saasforge.fileparsing.core.workspace.FileParseInputItem;
import io.saasforge.fileparsing.port.FileParseArtifactPort;
import io.saasforge.fileparsing.port.StoreFileParseArtifactCommand;
import io.saasforge.fileparsing.port.StoredFileParseArtifact;
import io.saasforge.file.application.CreateInternalFileProcessingUrlCommand;
import io.saasforge.file.application.ExpectedFileBinding;
import io.saasforge.file.application.FileApplicationService;
import io.saasforge.file.application.InternalFileProcessingUrl;
import io.saasforge.file.application.InternalFileExecutionContext;
import io.saasforge.fileparsing.core.stage.FileParseExecutionTarget;
import io.saasforge.fileparsing.core.stage.FileParseProcessorContext;
import io.saasforge.fileparsing.core.stage.FileParseProcessorResult;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.stage.FileParseStageExecutionException;
import io.saasforge.fileparsing.port.FileParseStageProcessor;
import io.saasforge.ocr.application.OcrCapabilityException;
import io.saasforge.ocr.application.OcrExecutionProfileRegistry;
import io.saasforge.ocr.domain.OcrExecutionProfile;
import io.saasforge.fileparsing.core.region.FileParseRegionGeometry;
import io.saasforge.ocr.application.SynchronousOcrCommand;
import io.saasforge.ocr.application.SynchronousOcrRecognitionService;
import io.saasforge.ocr.domain.OcrProviderResult;
import io.saasforge.ocr.domain.OcrRecognitionType;
import io.saasforge.security.AppContextResolver;

import java.net.URI;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

public class DocumentOcrExtractProcessor implements FileParseStageProcessor {
    private FileParsePublishedOcrSettlement publishedOcr = FileParsePublishedOcrSettlement.none();

    public DocumentOcrExtractProcessor withPublishedOcrSettlement(FileParsePublishedOcrSettlement settlement) {
        publishedOcr = java.util.Objects.requireNonNull(settlement);
        return this;
    }


    private static final Pattern PROVIDER_CODE_PATTERN = Pattern.compile("[a-z0-9][a-z0-9._-]{0,39}");
    private static final Set<String> SUPPORTED_IMAGE_CONTENT_TYPES = Set.of(
            "image/jpeg",
            "image/png",
            "image/webp"
    );

    private final SynchronousOcrRecognitionService ocrRecognitionService;
    private final FileApplicationService fileApplicationService;
    private final AppContextResolver appContextResolver;
    private final ObjectMapper objectMapper;
    private final FileParseArtifactPort artifactPort;
    private final OcrExecutionProfileRegistry executionProfiles;
    private final FileParseOcrPageAccess pageAccess;

    @Override
    public io.saasforge.fileparsing.core.stage.FileParseProcessorDescriptor descriptor() {
        return io.saasforge.fileparsing.core.stage.FileParseProcessorDescriptor.builder(
                        "document.ocr-extract", "1", FileParseStageCode.EXTRACT)
                .supportedTargets(Set.of(FileParseExecutionTarget.IN_PROCESS))
                .inputRoles(Set.of(io.saasforge.fileparsing.core.workspace.FileParseArtifactRole.PREPROCESS_PAGE))
                .outputRoles(Set.of(io.saasforge.fileparsing.core.workspace.FileParseArtifactRole.OCR_RAW,
                        io.saasforge.fileparsing.core.workspace.FileParseArtifactRole.EXTRACTED_JSON,
                        io.saasforge.fileparsing.core.workspace.FileParseArtifactRole.EVIDENCE))
                .safeParameters(safeParameterSchema())
                .build();
    }

    public DocumentOcrExtractProcessor(
            SynchronousOcrRecognitionService ocrRecognitionService,
            ObjectMapper objectMapper
    ) {
        this(ocrRecognitionService, objectMapper, null, null);
    }

    public DocumentOcrExtractProcessor(
            SynchronousOcrRecognitionService ocrRecognitionService,
            ObjectMapper objectMapper,
            FileApplicationService fileApplicationService,
            AppContextResolver appContextResolver
    ) {
        this(ocrRecognitionService, objectMapper, fileApplicationService, appContextResolver, null);
    }

    public DocumentOcrExtractProcessor(
            SynchronousOcrRecognitionService ocrRecognitionService,
            ObjectMapper objectMapper,
            FileApplicationService fileApplicationService,
            AppContextResolver appContextResolver,
            FileParseArtifactPort artifactPort
    ) {
        this(ocrRecognitionService, objectMapper, fileApplicationService, appContextResolver, artifactPort,
                OcrExecutionProfileRegistry.empty());
    }

    public DocumentOcrExtractProcessor(SynchronousOcrRecognitionService ocrRecognitionService, ObjectMapper objectMapper,
            FileApplicationService fileApplicationService, AppContextResolver appContextResolver,
            FileParseArtifactPort artifactPort, OcrExecutionProfileRegistry executionProfiles) {
        this.executionProfiles = Objects.requireNonNull(executionProfiles);
        this.pageAccess = fileApplicationService == null ? null : new FileParseOcrPageAccess(fileApplicationService, appContextResolver);
        this.ocrRecognitionService = Objects.requireNonNull(
                ocrRecognitionService,
                "ocrRecognitionService must not be null"
        );
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper must not be null");
        this.artifactPort = artifactPort;
        this.fileApplicationService = fileApplicationService;
        this.appContextResolver = fileApplicationService == null
                ? appContextResolver
                : Objects.requireNonNull(appContextResolver, "appContextResolver must not be null");
    }

    @Override
    public String processorCode() {
        return "document.ocr-extract";
    }

    @Override
    public String processorVersion() {
        return "1";
    }

    @Override
    public FileParseStageCode stageCode() {
        return FileParseStageCode.EXTRACT;
    }

    @Override
    public Set<FileParseExecutionTarget> allowedTargets() {
        return Set.of(FileParseExecutionTarget.IN_PROCESS);
    }

    @Override
    public boolean skippable() {
        return false;
    }

    @Override
    public long maximumInputBytes() {
        return 20L * 1024L * 1024L;
    }

    @Override
    public long maximumOutputBytes() {
        return 1024L * 1024L;
    }

    @Override
    public FileParseProcessorResult execute(FileParseProcessorContext context) {
        return execute(context, null);
    }

    FileParseProcessorResult execute(FileParseProcessorContext context, Function<OcrPageResult, MappedPage> pageMapper) {
        if (context.stageCode() != stageCode()) {
            throw new IllegalArgumentException("document OCR extract processor received wrong stage");
        }
        OcrRecognitionType type = recognitionType(context);
        String providerCode = providerCode(context);
        var selection = context.safeParameters().get("executionProfile");
        if (context.workspace() != null) {
            var accepted = FileParseOcrExecutionProfiles.accepted(context,selection,objectMapper,artifactPort);
            return executeWorkspace(context,type,providerCode,accepted,selection,pageMapper);
        }
        var profile = FileParseOcrExecutionProfiles.freeze(context,selection,executionProfiles,objectMapper,artifactPort).profile();
        if (pageMapper != null) throw new IllegalArgumentException("layout extraction requires a trusted workspace");
        Map<String, Object> inputs = context.safeInputs();
        String contentType = contentType(inputs);
        if (!SUPPORTED_IMAGE_CONTENT_TYPES.contains(contentType)) {
            throw new IllegalArgumentException("document OCR extract requires an image content type");
        }
        OcrProviderResult result = recognize(context, "ocr:" + io.saasforge.fileparsing.core.crypto.CanonicalJson.sha256Hex(objectMapper.valueToTree(context.safeParameters())), new SynchronousOcrCommand(
                type,
                fileUrl(context, inputs, contentType),
                filename(inputs, contentType),
                contentType,
                null,
                null,
                providerCode,
                profile
        ));
        Map<String, Object> output = new LinkedHashMap<>(inputs);
        removeTransientArtifactAccess(output);
        output.put("extractedArtifactRole", "EXTRACTED_JSON");
        putOptionalText(output, "ocrProviderRequestId", result.providerRequestId());
        putOptionalText(output, "ocrDocumentType", result.documentType());
        output.put("ocrFieldCount", result.fields().size());
        output.put("ocrTextBlockCount", result.textBlocks().size());
        output.put("ocrTableCount", result.tables().size());
        output.put("ocrWarningCount", result.warnings().size());
        output.put("extractedCandidate", extractedCandidate(result));
        return FileParseProcessorResult.success(output);
    }

    private io.saasforge.fileparsing.application.scheduling.FileParseResourceCalls resourceCalls;
    private io.saasforge.fileparsing.port.FileParseArtifactRelationRepository resourceRelations;
    public DocumentOcrExtractProcessor withResourceRelations(io.saasforge.fileparsing.port.FileParseArtifactRelationRepository relations) {
        resourceRelations = Objects.requireNonNull(relations); return this;
    }
    public DocumentOcrExtractProcessor withResourceCalls(io.saasforge.fileparsing.application.scheduling.FileParseResourceCalls calls,
            io.saasforge.fileparsing.port.FileParseArtifactRelationRepository relations) {
        this.resourceCalls = Objects.requireNonNull(calls); this.resourceRelations = Objects.requireNonNull(relations); return this;
    }

    private OcrProviderResult recognize(FileParseProcessorContext context, String identity, SynchronousOcrCommand command) {
        return recognize(context, identity, command, null);
    }

    private OcrProviderResult recognize(FileParseProcessorContext context, String identity, SynchronousOcrCommand command,
            FileParseNativeOcrSource.Formal source) {
        try {
            if (resourceCalls == null) return ocrRecognitionService.recognize(command);
            var recovered = ocrRecognitionService.recoverNative(command, source == null ? null : new FileParseNativeOcrRecoveryAttempt.Formal(source));
            if (recovered.isPresent()) return recovered.orElseThrow();
            return ocrRecognitionService.recognizeOwned(command, (provider, profile, call) -> resourceCalls.executeOwned(
                    context.tenantId(), context.sourceAppId(), context.requestId(), identity, "ocr", provider,
                    profile == null ? "default" : profile.code() + "." + profile.version(),
                    profile == null ? null : profile.digest(), command.recognitionType().name(),
                    java.time.Duration.ofSeconds(60), attempt -> call.apply(attempt.withNativeOcrSource(source)), ignored -> true));
        } catch (OcrCapabilityException exception) {
            throw new FileParseStageExecutionException(exception.errorCode(), exception.retryable(), exception);
        }
    }

    private FileParseProcessorResult executeWorkspace(
            FileParseProcessorContext context, OcrRecognitionType type, String providerCode,
            OcrExecutionProfile acceptedProfile, Object selection, Function<OcrPageResult, MappedPage> pageMapper) {
        if (artifactPort == null || fileApplicationService == null || appContextResolver == null) {
            throw new IllegalStateException("document OCR workspace requires file and artifact services");
        }
        context.requireWorkspaceWriter();
        FileParseStageExecutionException rejectedProfile = null;
        if (acceptedProfile != null) {
            try {
                FileParseOcrExecutionProfiles.requireCurrent(context, acceptedProfile, executionProfiles);
            } catch (FileParseStageExecutionException rejected) {
                if (context.storageProof() == null) throw rejected;
                rejectedProfile = rejected;
            }
        }
        var unitRoute = nativeUnitRoute(context, providerCode, acceptedProfile, selection);
        List<OcrPageGroup> groups = pageGroups(context);
        Map<Long, OcrPageResult> recognized = new LinkedHashMap<>();
        List<Long> createdArtifactIds = new ArrayList<>();
        FileParseOcrExecutionProfiles.Frozen liveProfile = null;
        List<FileParseCandidateGroupPayloads.GroupCandidate> groupedCandidates = new ArrayList<>();
        Map<String, Object> output = new LinkedHashMap<>(context.safeInputs());
        removeTransientArtifactAccess(output);
        for (OcrPageGroup group : groups) {
            List<OcrPageResult> pages = new ArrayList<>();
            for (FileParseArtifact page : group.pages()) {
                OcrPageResult pageResult = recognized.get(page.artifactId());
                if (pageResult == null) {
                    String callIdentity = "ocr:" + io.saasforge.common.crypto.Sha256Digests.framed(
                            page.artifactId().toString(), page.checksumSha256(), type.name(),
                            Objects.toString(context.safeInputs().get("executionUnitCode"), "stage"),
                            Objects.toString(context.safeInputs().get("profileVersionId"), "profile"),
                            io.saasforge.fileparsing.core.crypto.CanonicalJson.sha256Hex(objectMapper.valueToTree(context.safeParameters())));
                    var original = unitRoute == null ? null : publishedOcr.findReturned(new FileParsePublishedOcrSettlement.FormalSource(
                            context.storageProof(), context.stageCode(), page.artifactId(), unitRoute.provider(),
                            unitRoute.profileDigest(), type.name())).orElse(null);
                    if (rejectedProfile != null && (original == null || original.artifact() == null)) {
                        var matches = matchingRaw(context, callIdentity);
                        if (matches.size() != 1 || !publishedOcr.hasOriginal(new FileParsePublishedOcrSettlement.Formal(
                                context.storageProof(), context.stageCode(), page.artifactId(), matches.getFirst().artifactId(),
                                acceptedProfile.providerCode(), acceptedProfile.digest(), type.name()))) throw rejectedProfile;
                    }
                    pageResult = original != null && original.artifact() != null
                            ? reusePage(context, page, original.artifact()) : reusePage(context, page, callIdentity);
                    if (pageResult != null) {
                        String originalProvider = original == null ? providerCode : unitRoute.provider();
                        if (originalProvider == null && acceptedProfile == null && pageResult.result().nativeEvidence() != null)
                            originalProvider = pageResult.result().nativeEvidence().adapterCode();
                        if (context.storageProof() != null) {
                            publishedOcr.settle(new FileParsePublishedOcrSettlement.Formal(context.storageProof(),context.stageCode(),
                                    page.artifactId(),pageResult.rawArtifact().artifactId(),
                                    acceptedProfile == null ? originalProvider : acceptedProfile.providerCode(),
                                    original == null ? (acceptedProfile == null ? null : acceptedProfile.digest()) : unitRoute.profileDigest(),
                                    type.name()));
                        }
                        recognized.put(page.artifactId(), pageResult);
                        createdArtifactIds.add(pageResult.rawArtifact().artifactId());
                        pages.add(pageResult);
                        continue;
                    }
                    if (liveProfile == null) {
                        liveProfile = FileParseOcrExecutionProfiles.freezeForExtraction(context, selection, executionProfiles, objectMapper, artifactPort, page);
                        if (liveProfile.createdArtifactId() != null) createdArtifactIds.add(liveProfile.createdArtifactId());
                    }
                    InternalFileProcessingUrl access = pageAccess.access(context, page, "file-parse-ocr-extract");
                    boolean knownDimensions = page.width() != null && page.height() != null;
                    var command = new SynchronousOcrCommand(type, access.url(), access.filename(), access.contentType(),
                            knownDimensions ? page.width() : null, knownDimensions ? page.height() : null, providerCode, liveProfile.profile());
                    var source = FileParseNativeOcrSource.formal(context, page, access);
                    var recovery = source == null ? null : new FileParseNativeOcrRecoveryAttempt.Formal(source);
                    OcrProviderResult result = original == null ? recognize(context, callIdentity, command, source)
                            : requireReturnedResult(command, recovery);
                    String publishedIdentity = original == null ? callIdentity : original.callIdentity();
                    FileParseArtifact raw;
                    try {
                        raw = writeArtifact(context, page, FileParseArtifactRole.OCR_RAW,
                                objectMapper.valueToTree(result), Map.of("sourceArtifactId", page.artifactId().toString(), "callIdentity", publishedIdentity),
                                "page-" + page.artifactId(), recovery == null ? null : page.artifactId(),
                                FileParseStorageProof.OcrArtifact.RAW, List.of(page.artifactId()));
                        if (recovery == null) relate(context, page.artifactId(), raw.artifactId(), 0);
                        if (recovery != null) ocrRecognitionService.settleNativeArtifact(command,recovery,raw.artifactId());
                    } catch (DataAccessException | FileStorageException failure) {
                        if (recovery != null && ocrRecognitionService.recoverNative(command, recovery).isPresent())
                            throw FileParseNativeOcrRecoveryAttempt.writebackFailed(failure);
                        throw failure;
                    }
                    createdArtifactIds.add(raw.artifactId());
                    pageResult = new OcrPageResult(result, raw, page);
                    recognized.put(page.artifactId(), pageResult);
                }
                pages.add(pageResult);
            }
            List<MappedPage> mapped = pageMapper == null ? List.of() : mapPages(pages, pageMapper);
            for (int index = 0; index < mapped.size(); index++) {
                if (mapped.get(index).diagnostics().isEmpty()) continue;
                var page = pages.get(index);
                createdArtifactIds.addAll(publishDiagnostics(context, List.of(new io.saasforge.fileparsing.core.layout.FileParsePendingLayoutDiagnostic(
                        page.sourceArtifact().artifactId(), page.rawArtifact().artifactId(), objectMapper.valueToTree(mapped.get(index).diagnostics())))));
            }
            JsonNode candidate = pageMapper == null ? groupCandidate(pages) : mappedGroupCandidate(mapped);
            Map<String, Object> summary = new LinkedHashMap<>();
            summary.put("pageCount", pages.size());
            if (pageMapper != null) summary.put("fieldEvidence", mapped.stream().flatMap(page -> page.fieldEvidence().stream()).toList());
            if (group.groupId() != null) {
                summary.put("groupId", group.groupId().toString());
            }
            FileParseArtifact extracted = writeArtifact(context, null, FileParseArtifactRole.EXTRACTED_JSON,
                    candidate, summary, group.groupId() == null ? "ungrouped" : "group-" + group.groupId(), null,
                    FileParseStorageProof.OcrArtifact.EXTRACTED, pages.stream().map(page -> page.rawArtifact().artifactId()).toList());
            createdArtifactIds.add(extracted.artifactId());
            for (int index = 0; index < pages.size(); index++) {
                relate(context, pages.get(index).rawArtifact().artifactId(), extracted.artifactId(), index);
            }
            if (group.groupId() == null) {
                output.put("extractedCandidate", candidate);
            } else {
                groupedCandidates.add(new FileParseCandidateGroupPayloads.GroupCandidate(group.groupId(), candidate));
            }
        }
        if (!groupedCandidates.isEmpty()) {
            output.put(FileParseCandidateGroupPayloads.EXTRACTED, FileParseCandidateGroupPayloads.write(groupedCandidates));
            output.remove("extractedCandidate");
        }
        output.put("extractedArtifactRole", FileParseArtifactRole.EXTRACTED_JSON.name());
        output.put("ocrPageCount", recognized.size());
        output.put("processedGroupCount", groupedCandidates.size());
        return FileParseProcessorResult.success(output).withCreatedArtifactIds(createdArtifactIds);
    }

    private List<OcrPageGroup> pageGroups(FileParseProcessorContext context) {
        var workspace = context.requireWorkspace();
        Map<Long, FileParseArtifact> pages = workspace.artifacts().stream()
                .filter(artifact -> artifact.artifactRole() == FileParseArtifactRole.PREPROCESS_PAGE)
                .peek(page -> requireScope(context, page.tenantId(), page.sourceAppId(), page.requestId()))
                .collect(Collectors.toMap(FileParseArtifact::artifactId, Function.identity()));
        if (pages.isEmpty()) {
            throw new IllegalArgumentException("document OCR extract requires preprocessed page artifacts");
        }
        if (workspace.groups().isEmpty()) {
            Set<Long> replaced = replacedOriginalPages(context, pages);
            Map<Long, Integer> inputOrder = workspace.inputItems().stream().collect(Collectors.toMap(
                    FileParseInputItem::inputItemId, FileParseInputItem::itemOrder));
            List<FileParseArtifact> ordered = pages.values().stream().filter(page -> !replaced.contains(page.artifactId())).sorted(Comparator
                    .comparingInt((FileParseArtifact page) -> inputOrder.getOrDefault(page.inputItemId(), Integer.MAX_VALUE))
                    .thenComparing(page -> page.pageIndex() == null ? Integer.MAX_VALUE : page.pageIndex())
                    .thenComparing(FileParseArtifact::artifactId)).toList();
            return List.of(new OcrPageGroup(null, ordered));
        }
        List<FileParseGroup> confirmed = workspace.groups().stream()
                .filter(group -> group.state() == FileParseGroupState.CONFIRMED)
                .sorted(Comparator.comparingInt(FileParseGroup::groupOrder).thenComparing(FileParseGroup::groupId))
                .toList();
        if (confirmed.isEmpty()) {
            throw new IllegalArgumentException("document OCR extract requires confirmed groups");
        }
        return confirmed.stream().map(group -> {
            requireScope(context, group.tenantId(), group.sourceAppId(), group.requestId());
            List<FileParseArtifact> ordered = workspace.groupItems().stream()
                    .filter(item -> item.groupId().equals(group.groupId()) && item.roleInGroup() == FileParseGroupItemRole.PAGE)
                    .sorted(Comparator.comparingInt(FileParseGroupItem::itemOrder).thenComparing(FileParseGroupItem::groupItemId))
                    .map(item -> {
                        requireScope(context, item.tenantId(), item.sourceAppId(), item.requestId());
                        FileParseArtifact page = pages.get(workspace.inputArtifactId(item.artifactId()));
                        if (page == null) {
                            throw new IllegalArgumentException("OCR group page is missing from preprocessed artifacts");
                        }
                        return page;
                    }).toList();
            if (ordered.isEmpty()) {
                throw new IllegalArgumentException("OCR group requires preprocessed page artifacts");
            }
            return new OcrPageGroup(group.groupId(), ordered);
        }).toList();
    }

    private static void requireScope(FileParseProcessorContext context, Long tenantId, Long sourceAppId, Long requestId) {
        if (!context.tenantId().equals(tenantId) || !context.sourceAppId().equals(sourceAppId)
                || !context.requestId().equals(requestId)) {
            throw new IllegalArgumentException("OCR workspace reference belongs to another request scope");
        }
    }

    private static Set<Long> replacedOriginalPages(FileParseProcessorContext context, Map<Long, FileParseArtifact> pages) {
        Set<Long> replaced = new java.util.HashSet<>();
        for (FileParseArtifact crop : pages.values()) {
            Object summary = crop.safeSummary().get("geometry");
            if (summary == null) continue;
            if (!(summary instanceof Map<?, ?> geometrySummary)) throw new IllegalArgumentException("Invalid crop geometry summary");
            FileParseRegionGeometry geometry = FileParseRegionGeometry.fromSummary(geometrySummary);
            FileParseArtifact source = FileParseOcrPageAccess.sourceEvidenceArtifacts(context).stream()
                    .filter(artifact -> artifact.artifactId().equals(geometry.sourceArtifactId()))
                    .findFirst().orElse(null);
            if (source == null || !validCropDimensions(source, crop, geometry)) {
                throw new IllegalArgumentException("Crop geometry conflicts with its canonical source page");
            }
            FileParseOcrPageAccess.requireScope(context, source);
            FileParseOcrPageAccess.requireScope(context, crop);
            replaced.add(source.artifactId());
        }
        return replaced;
    }

    private static boolean validCropDimensions(FileParseArtifact source, FileParseArtifact crop, FileParseRegionGeometry geometry) {
        return source.artifactRole() == FileParseArtifactRole.PREPROCESS_PAGE && !source.artifactId().equals(crop.artifactId()) && !source.safeSummary().containsKey("geometry")
                && Objects.equals(source.inputItemId(), crop.inputItemId()) && Objects.equals(source.pageIndex(), crop.pageIndex())
                && Objects.equals(source.pageIndex(), geometry.pageIndex()) && Objects.equals(source.width(), geometry.sourceWidth())
                && Objects.equals(source.height(), geometry.sourceHeight()) && Objects.equals(crop.width(), geometry.pixelBounds().width())
                && Objects.equals(crop.height(), geometry.pixelBounds().height());
    }

    private record NativeUnitRoute(String provider, String profileDigest) { }

    private NativeUnitRoute nativeUnitRoute(FileParseProcessorContext context, String providerCode,
            OcrExecutionProfile accepted, Object selection) {
        if (context.storageProof() == null || context.storageProof().unit() == null || resourceCalls == null) return null;
        var profile = accepted == null && selection != null
                ? FileParseOcrExecutionProfiles.resolveSelection(context, selection, executionProfiles) : accepted;
        if (profile != null && providerCode != null && !providerCode.equals(profile.providerCode())) return null;
        String provider = profile == null ? ocrRecognitionService.selectedNativeProviderCode(providerCode) : profile.providerCode();
        return provider == null ? null : new NativeUnitRoute(provider, profile == null ? null : profile.digest());
    }

    private OcrProviderResult requireReturnedResult(SynchronousOcrCommand command, FileParseNativeOcrRecoveryAttempt.Formal recovery) {
        try {
            return ocrRecognitionService.recoverNative(command, recovery)
                    .orElseThrow(() -> new FileParseStageExecutionException("FILE_PARSE_OCR_CALL_RESULT_INVALID", false));
        } catch (OcrCapabilityException exception) {
            throw new FileParseStageExecutionException(exception.errorCode(), exception.retryable(), exception);
        }
    }

    private List<FileParseArtifact> matchingRaw(FileParseProcessorContext context, String identity) {
        return context.requireWorkspace().sourceEvidenceArtifacts().stream()
                .filter(raw -> raw.artifactRole() == FileParseArtifactRole.OCR_RAW && identity.equals(raw.safeSummary().get("callIdentity"))).toList();
    }

    private OcrPageResult reusePage(FileParseProcessorContext context, FileParseArtifact page, String identity) {
        var matches = matchingRaw(context, identity);
        if (matches.isEmpty()) return null;
        if (matches.size() != 1) throw new IllegalStateException("FILE_PARSE_OCR_CALL_RESULT_CONFLICT");
        return reusePage(context, page, matches.getFirst());
    }

    private OcrPageResult reusePage(FileParseProcessorContext context, FileParseArtifact page, FileParseArtifact raw) {
        if (!raw.tenantId().equals(context.tenantId()) || !raw.sourceAppId().equals(context.sourceAppId())
                || !raw.requestId().equals(context.requestId()) || !page.artifactId().toString().equals(raw.safeSummary().get("sourceArtifactId"))
                || resourceRelations == null || !resourceRelations.exists(context.tenantId(), context.sourceAppId(), context.requestId(),
                        page.artifactId(), raw.artifactId(), FileParseArtifactRelationType.OCR_EXTRACTED_TO)) {
            throw new IllegalStateException("FILE_PARSE_OCR_CALL_SOURCE_INVALID");
        }
        var content = artifactPort.readContent(new io.saasforge.fileparsing.port.ReadFileParseArtifactContentCommand(
                context.tenantId(), context.sourceAppId(), context.requestId(), raw.fileCode(), FileParseArtifactRole.OCR_RAW,
                "OCR_CALL_REUSE", Set.of("application/json"), context.storageProof(),
                context.storageProof() != null && context.storageProof().unit() != null ? raw.artifactId() : null));
        if (content.bytes().length != raw.sizeBytes()
                || !io.saasforge.common.crypto.Sha256Digests.bytes(content.bytes()).equals(raw.checksumSha256())) {
            throw new IllegalStateException("FILE_PARSE_OCR_CALL_RESULT_INVALID");
        }
        return new OcrPageResult(objectMapper.readValue(content.bytes(), OcrProviderResult.class), raw, page);
    }

    List<Long> publishDiagnostics(FileParseProcessorContext context,
            List<io.saasforge.fileparsing.core.layout.FileParsePendingLayoutDiagnostic> diagnostics) {
        List<Long> ids = new ArrayList<>();
        for (var pending : diagnostics) {
            var source = context.requireWorkspace().artifacts().stream().filter(value -> value.artifactId().equals(pending.sourceArtifactId())).findFirst()
                    .orElseThrow(() -> new IllegalArgumentException("diagnostic source outside execution input"));
            var summary = new LinkedHashMap<String,Object>();
            summary.put("schema", "layout-diagnostics-v2"); summary.put("sourceArtifactId", source.artifactId().toString());
            summary.put("rawArtifactId", pending.rawArtifactId().toString());
            for (String field : List.of("executionUnitCode", "_fileParseUnitId", "_fileParseUnitAttempt", "_fileParseUnitGeneration", "_fileParseUnitPlanDigest"))
                if (context.safeInputs().containsKey(field)) summary.put(field, context.safeInputs().get(field));
            String identity="layout-diagnostics-"+pending.rawArtifactId();
            if(summary.containsKey("_fileParseUnitId")) identity += ":unit:"+summary.get("_fileParseUnitId")+":"
                    +summary.get("_fileParseUnitGeneration")+":"+summary.get("_fileParseUnitAttempt")+":receipt:"+context.stageReceiptId();
            var diagnostic = writeArtifact(context, source, FileParseArtifactRole.EVIDENCE, pending.payload(), summary, identity, null,
                    FileParseStorageProof.OcrArtifact.DIAGNOSTICS, List.of(source.artifactId(), pending.rawArtifactId()));
            relate(context, pending.rawArtifactId(), diagnostic.artifactId(), 0); ids.add(diagnostic.artifactId());
        }
        return List.copyOf(ids);
    }

    private FileParseArtifact writeArtifact(FileParseProcessorContext context, FileParseArtifact source,
            FileParseArtifactRole role, JsonNode payload, Map<String, Object> summary, String identity, Long parentArtifactId,
            FileParseStorageProof.OcrArtifact kind, List<Long> sourceArtifactIds) {
        byte[] bytes = objectMapper.writeValueAsBytes(payload);
        if (bytes.length > maximumOutputBytes()) {
            throw new IllegalArgumentException("document OCR output exceeds maximum artifact size");
        }
        String key = "file-parse-ocr:" + io.saasforge.common.crypto.Sha256Digests.framed(
                context.tenantId().toString(), context.sourceAppId().toString(), context.requestId().toString(),
                identity, role.name(), CanonicalJson.sha256Hex(payload));
        var proof = context.storageProof() == null ? null : context.storageProof().ocrOutput(kind, sourceArtifactIds, key, bytes);
        StoredFileParseArtifact stored = artifactPort.storeArtifact(new StoreFileParseArtifactCommand(
                context.tenantId(), context.sourceAppId(), context.requestId(), role, "application/json", bytes, key, proof));
        var write = new FileParseArtifactWrite(
                context.tenantId(), context.sourceAppId(), context.requestId(), source == null ? null : source.inputItemId(),
                context.stageReceiptId(), role, stored.fileCode(), stored.contentType(), stored.sizeBytes(), stored.checksumSha256(),
                source == null ? null : source.pageIndex(), source == null ? null : source.pageLabel(), null, null,
                false, true, summary, "SYSTEM", null, "file-parse-stage:ocr-extract:" + context.stageReceiptId());
        var workspace = context.requireWorkspaceWriter();
        return parentArtifactId == null ? workspace.addArtifact(write)
                : workspace.addRelatedArtifact(write, parentArtifactId, FileParseArtifactRelationType.OCR_EXTRACTED_TO, 0);
    }

    private void relate(FileParseProcessorContext context, Long parentId, Long childId, int order) {
        context.requireWorkspaceWriter().addArtifactRelation(new FileParseArtifactRelationWrite(
                context.tenantId(), context.sourceAppId(), context.requestId(), parentId, childId,
                FileParseArtifactRelationType.OCR_EXTRACTED_TO, order, "SYSTEM", null,
                "file-parse-stage:ocr-extract:" + context.stageReceiptId()));
    }

    private JsonNode groupCandidate(List<OcrPageResult> pages) {
        var saved = new io.saasforge.fileparsing.core.layout.FileParseSavedOcrProjection(objectMapper);
        return saved.group(pages.stream().map(page -> saved.nativePage(page.result(), page.sourceArtifact(), page.rawArtifact().artifactId())).toList(), false);
    }

    private record OcrPageGroup(Long groupId, List<FileParseArtifact> pages) { }

    record OcrPageResult(OcrProviderResult result, FileParseArtifact rawArtifact, FileParseArtifact sourceArtifact) { }

    record MappedPage(JsonNode candidate, List<Map<String, Object>> fieldEvidence, Map<String, Object> diagnostics) {
        MappedPage(JsonNode candidate, List<Map<String, Object>> fieldEvidence) { this(candidate, fieldEvidence, Map.of()); }
        MappedPage { diagnostics = Map.copyOf(diagnostics); candidate = candidate.deepCopy(); fieldEvidence = List.copyOf(fieldEvidence); }
    }

    /** A GROUP attempt must inspect every source before declaring that only content problems remain. */
    private List<MappedPage> mapPages(List<OcrPageResult> pages, Function<OcrPageResult, MappedPage> mapper) {
        List<MappedPage> mapped = new ArrayList<>();
        List<io.saasforge.fileparsing.core.quality.FileParseContentProblem> problems = new ArrayList<>();
        List<io.saasforge.fileparsing.core.layout.FileParsePendingLayoutDiagnostic> diagnostics = new ArrayList<>();
        String firstCode = null;
        for (var page : pages) {
            try {
                var value = mapper.apply(page); mapped.add(value);
                if (!value.diagnostics().isEmpty()) diagnostics.add(new io.saasforge.fileparsing.core.layout.FileParsePendingLayoutDiagnostic(
                        page.sourceArtifact().artifactId(), page.rawArtifact().artifactId(), objectMapper.valueToTree(value.diagnostics())));
            } catch (io.saasforge.fileparsing.core.quality.FileParseContentFailureException content) {
                if (problems.size() + content.problems().size() > 128)
                    throw new FileParseStageExecutionException("FILE_PARSE_CONTENT_PROBLEM_BUDGET_EXCEEDED", false);
                if (firstCode == null) firstCode = content.getMessage();
                problems.addAll(content.problems());
                diagnostics.addAll(content.diagnostics());
            }
            // Ordinary/hard failures propagate immediately and cannot be hidden by an earlier content failure.
        }
        if (firstCode != null) {
            throw new io.saasforge.fileparsing.core.quality.FileParseContentFailureException(firstCode, problems,
                    pages.stream().map(page -> page.sourceArtifact().artifactId()).distinct().toList(),
                    pages.stream().map(page -> page.rawArtifact().artifactId()).distinct().toList(), diagnostics);
        }
        return List.copyOf(mapped);
    }

    private JsonNode mappedGroupCandidate(List<MappedPage> pages) {
        if (pages.size() == 1) return pages.getFirst().candidate();
        return objectMapper.valueToTree(Map.of("pages", pages.stream().map(MappedPage::candidate).toList()));
    }

    private URI fileUrl(FileParseProcessorContext context, Map<String, Object> inputs, String contentType) {
        Object directUrl = firstPresent(inputs, "preprocessedFileUrl", "inputFileUrl", "fileUrl");
        if (directUrl != null && !directUrl.toString().isBlank()) {
            return URI.create(directUrl.toString());
        }
        if (fileApplicationService == null) {
            throw new IllegalArgumentException("document OCR extract requires a file URL or file service");
        }
        String fileCode = requiredText(firstPresent(inputs, "preprocessedFileCode", "inputFileCode"), "fileCode");
        String artifactRole = requiredText(
                firstPresent(inputs, "preprocessedArtifactRole", "inputArtifactRole", "artifactRole"),
                "artifactRole"
        );
        InternalFileProcessingUrl processingUrl = fileApplicationService.createInternalProcessingUrl(
                new CreateInternalFileProcessingUrlCommand(
                        context.tenantId(),
                        fileCode,
                        "file-parse-ocr-extract",
                        Set.of(contentType),
                        new ExpectedFileBinding("FILE_PARSE_REQUEST", context.requestId().toString(), artifactRole)
                ),
                new InternalFileExecutionContext(
                        appContextResolver.requireAppContext(context.sourceAppId()),
                        "FILE_PARSE_REQUEST:" + context.requestId() + ":file-parse-ocr-extract"
                )
        );
        return processingUrl.url();
    }

    private Map<String, Object> extractedCandidate(OcrProviderResult result) {
        return objectMapper.convertValue(new io.saasforge.fileparsing.core.layout.FileParseSavedOcrProjection(objectMapper)
                .nativeCandidate(result), new tools.jackson.core.type.TypeReference<>() { });
    }

    private static JsonNode safeParameterSchema() {
        var schema = tools.jackson.databind.node.JsonNodeFactory.instance.objectNode();
        schema.put("type", "object");
        var properties = schema.putObject("properties");
        var type = properties.putObject("ocrRecognitionType");
        type.put("type", "string");
        var allowedTypes = type.putArray("enum");
        for (OcrRecognitionType value : OcrRecognitionType.values()) {
            allowedTypes.add(value.name());
        }
        properties.putObject("ocrProviderCode")
                .put("type", "string")
                .put("maxLength", 40)
                .put("pattern", "^[a-z0-9][a-z0-9._-]{0,39}$");
        var profile = properties.putObject("executionProfile");
        profile.put("type", "object");
        profile.put("additionalProperties", false);
        profile.putArray("required").add("code").add("version");
        var profileProperties = profile.putObject("properties");
        profileProperties.putObject("code").put("type", "string").put("maxLength", 80);
        profileProperties.putObject("version").put("type", "string").put("maxLength", 80);
        return schema;
    }

    private static String providerCode(FileParseProcessorContext context) {
        if (!context.safeParameters().containsKey("ocrProviderCode")) {
            return null;
        }
        Object configured = context.safeParameters().get("ocrProviderCode");
        if (!(configured instanceof String value) || !PROVIDER_CODE_PATTERN.matcher(value).matches()) {
            throw new IllegalArgumentException("ocrProviderCode must be a canonical provider code");
        }
        return value;
    }

    private static OcrRecognitionType recognitionType(FileParseProcessorContext context) {
        if (context.safeParameters().containsKey("ocrRecognitionType")) {
            Object configured = context.safeParameters().get("ocrRecognitionType");
            if (!(configured instanceof String value)) {
                throw new IllegalArgumentException("ocrRecognitionType must be a supported string value");
            }
            return OcrRecognitionType.valueOf(value);
        }
        return context.workspace() == null ? recognitionType(context.safeInputs()) : OcrRecognitionType.GENERAL_TEXT;
    }

    private static void putOptionalText(Map<String, Object> output, String key, String value) {
        if (value != null) {
            output.put(key, value);
        }
    }

    private static OcrRecognitionType recognitionType(Map<String, Object> inputs) {
        Object value = inputs.get("ocrRecognitionType");
        if (value == null || value.toString().isBlank()) {
            return OcrRecognitionType.GENERAL_TEXT;
        }
        return OcrRecognitionType.valueOf(value.toString().trim().toUpperCase(Locale.ROOT));
    }

    private static String contentType(Map<String, Object> inputs) {
        return requiredText(
                firstPresent(inputs, "preprocessedContentType", "inputContentType"),
                "contentType"
        ).toLowerCase(Locale.ROOT);
    }

    private static void removeTransientArtifactAccess(Map<String, Object> output) {
        output.remove("inputFileUrl");
        output.remove("inputUrlExpiresAt");
        output.remove("preprocessedFileUrl");
        output.remove("preprocessedUrlExpiresAt");
        output.remove("fileUrl");
    }

    private static String filename(Map<String, Object> inputs, String contentType) {
        Object value = firstPresent(inputs, "preprocessedFilename", "inputFilename");
        if (value != null && !value.toString().isBlank()) {
            return value.toString();
        }
        String fileCode = requiredText(firstPresent(inputs, "inputFileCode"), "inputFileCode");
        return fileCode + extension(contentType);
    }

    private static String extension(String contentType) {
        return switch (contentType) {
            case "image/jpeg" -> ".jpg";
            case "image/png" -> ".png";
            case "image/webp" -> ".webp";
            default -> "";
        };
    }

    private static Object firstPresent(Map<String, Object> inputs, String... fieldNames) {
        for (String fieldName : fieldNames) {
            if (inputs.containsKey(fieldName)) {
                return inputs.get(fieldName);
            }
        }
        return null;
    }

    private static String requiredText(Object value, String fieldName) {
        if (value == null || value.toString().isBlank()) {
            throw new IllegalArgumentException(fieldName + " must not be blank");
        }
        return value.toString().trim();
    }
}
