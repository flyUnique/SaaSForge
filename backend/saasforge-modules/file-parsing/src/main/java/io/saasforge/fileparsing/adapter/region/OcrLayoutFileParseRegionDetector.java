package io.saasforge.fileparsing.adapter.region;

import io.saasforge.fileparsing.port.FileParsePublishedOcrSettlement;
import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.file.application.FileApplicationService;
import io.saasforge.fileparsing.application.scheduling.FileParseResourceCalls;
import io.saasforge.fileparsing.application.scheduling.FileParseNativeOcrSource;
import io.saasforge.fileparsing.application.scheduling.FileParseNativeOcrRecoveryAttempt;
import org.springframework.dao.DataAccessException;
import io.saasforge.file.application.FileStorageException;
import io.saasforge.fileparsing.adapter.capability.FileParseOcrExecutionProfiles;
import io.saasforge.fileparsing.adapter.capability.FileParseOcrPageAccess;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.layout.OcrLayoutBounds;
import io.saasforge.fileparsing.core.region.FileParseNormalizedRectangle;
import io.saasforge.fileparsing.core.region.FileParseRegion;
import io.saasforge.fileparsing.core.region.FileParseRegionPolicy;
import io.saasforge.fileparsing.core.stage.FileParseArtifactRelationWrite;
import io.saasforge.fileparsing.core.stage.FileParseArtifactWrite;
import io.saasforge.fileparsing.core.stage.FileParseStageExecutionException;
import io.saasforge.fileparsing.core.stage.FileParseProcessorContext;
import io.saasforge.fileparsing.core.workspace.FileParseArtifact;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRelationType;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;
import io.saasforge.fileparsing.port.FileParseArtifactPort;
import io.saasforge.fileparsing.port.FileParseArtifactRelationRepository;
import io.saasforge.fileparsing.port.ReadFileParseArtifactContentCommand;
import io.saasforge.fileparsing.port.FileParseRegionDetectionCommand;
import io.saasforge.fileparsing.port.FileParseRegionDetector;
import io.saasforge.fileparsing.port.StoreFileParseArtifactCommand;
import io.saasforge.ocr.application.OcrCapabilityException;
import io.saasforge.ocr.application.OcrExecutionProfileRegistry;
import io.saasforge.ocr.application.SynchronousOcrCommand;
import io.saasforge.ocr.application.SynchronousOcrRecognitionService;
import io.saasforge.ocr.domain.OcrProviderResult;
import io.saasforge.ocr.domain.OcrRecognitionType;
import io.saasforge.security.AppContextResolver;
import tools.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** Uses only native provider layout.groups and known input coordinates; no text/domain heuristics. */
public final class OcrLayoutFileParseRegionDetector implements FileParseRegionDetector {
    private FileParsePublishedOcrSettlement publishedOcr = FileParsePublishedOcrSettlement.none();

    public OcrLayoutFileParseRegionDetector withPublishedOcrSettlement(FileParsePublishedOcrSettlement settlement) {
        publishedOcr = java.util.Objects.requireNonNull(settlement);
        return this;
    }

    public static final String DETECTOR_CODE = "ocr.layout-groups";
    private final SynchronousOcrRecognitionService ocr;
    private final ObjectMapper mapper;
    private final FileParseOcrPageAccess access;
    private final FileParseArtifactPort artifacts;
    private final OcrExecutionProfileRegistry profiles;
    private FileParseResourceCalls resourceCalls;
    private FileParseArtifactRelationRepository relations;

    public OcrLayoutFileParseRegionDetector(SynchronousOcrRecognitionService ocr, ObjectMapper mapper,
            FileApplicationService files, AppContextResolver apps, FileParseArtifactPort artifacts,
            OcrExecutionProfileRegistry profiles) {
        this.ocr = Objects.requireNonNull(ocr);
        this.mapper = Objects.requireNonNull(mapper);
        this.access = new FileParseOcrPageAccess(files, apps);
        this.artifacts = Objects.requireNonNull(artifacts);
        this.profiles = Objects.requireNonNull(profiles);
    }

    public OcrLayoutFileParseRegionDetector withResourceCalls(FileParseResourceCalls calls,
            FileParseArtifactRelationRepository relations) {
        this.resourceCalls = calls;
        this.relations = relations;
        return this;
    }

    @Override public String detectorCode() { return DETECTOR_CODE; }

    @Override
    public List<FileParseRegion> detect(FileParseRegionDetectionCommand command) {
        Map<String, Object> options = command.options();
        if (!Set.of("kind", "providerCode", "executionProfile").containsAll(options.keySet())
                || !(options.get("kind") instanceof String kind) || kind.isBlank() || kind.length() > 128) {
            throw new IllegalArgumentException("OCR region detection requires an explicit bounded kind and provider/profile");
        }
        Object provider = options.get("providerCode");
        if (provider != null && (!(provider instanceof String code) || !code.matches("[a-z0-9][a-z0-9._-]{0,39}"))) {
            throw new IllegalArgumentException("providerCode must be a canonical provider code");
        }
        var context = command.context();
        var selection = options.get("executionProfile");
        var acceptedProfile = FileParseOcrExecutionProfiles.accepted(context,selection,mapper,artifacts);
        var profile = acceptedProfile == null
                ? FileParseOcrExecutionProfiles.freeze(context,selection,profiles,mapper,artifacts,command.sourceArtifact()).profile()
                : acceptedProfile;
        if (provider == null && profile == null) throw new IllegalArgumentException("An explicit OCR provider or profile is required");
        context.requireWorkspaceWriter();
        var source = command.sourceArtifact();
        FileParseOcrPageAccess.requireScope(context, source);
        String callDigest = Sha256Digests.framed(DETECTOR_CODE, source.artifactId().toString(), source.checksumSha256(), kind,
                Objects.toString(provider, ""), profile == null ? "" : profile.digest(),
                Objects.toString(context.safeInputs().get("stageOrder"), context.stageCode().name()));
        FileParseStageExecutionException rejectedProfile = null;
        if (acceptedProfile != null) {
            try {
                FileParseOcrExecutionProfiles.requireCurrent(context, acceptedProfile, profiles);
            } catch (FileParseStageExecutionException rejected) {
                if (context.storageProof() == null) throw rejected;
                rejectedProfile = rejected;
            }
        }
        var matches = relations == null ? List.<FileParseArtifact>of() : matchingRaw(context, callDigest);
        FileParsePublishedOcrSettlement.Formal published = null;
        if (matches.size() == 1 && context.storageProof() != null) {
            published = new FileParsePublishedOcrSettlement.Formal(context.storageProof(), context.stageCode(), source.artifactId(),
                    matches.getFirst().artifactId(), profile == null ? (String) provider : profile.providerCode(),
                    profile == null ? null : profile.digest(), OcrRecognitionType.GENERAL_TEXT.name());
        }
        if (rejectedProfile != null && (published == null || !publishedOcr.hasOriginal(published))) throw rejectedProfile;
        if (!matches.isEmpty()) {
            if (matches.size() != 1) throw new IllegalStateException("FILE_PARSE_REGION_OCR_RESULT_CONFLICT");
            var prior = readCached(context, source, matches.getFirst());
            if (published != null) publishedOcr.settle(published);
            return regions(prior, source, kind);
        }
        var url = access.access(context, source, "file-parse-region-detect");
        var input = new SynchronousOcrCommand(OcrRecognitionType.GENERAL_TEXT, url.url(), url.filename(), url.contentType(),
                source.width(), source.height(), (String) provider, profile);
        var ownedSource = FileParseNativeOcrSource.formal(context, source, url);
        var recovery = ownedSource == null ? null : new FileParseNativeOcrRecoveryAttempt.Formal(ownedSource);
        OcrProviderResult result;
        try {
            result = ocr.recoverNative(input, recovery).orElseGet(() -> resourceCalls == null ? ocr.recognize(input)
                    : ocr.recognizeWithManagedResource(input, (selected, frozen, call) -> resourceCalls.executeOwned(
                            context.tenantId(), context.sourceAppId(), context.requestId(),
                            "ocr-region:" + context.stageReceiptId() + ":" + source.artifactId(), "ocr", selected,
                            frozen == null ? "default" : frozen.code() + "." + frozen.version(),
                            frozen == null ? null : frozen.digest(), input.recognitionType().name(),
                            java.time.Duration.ofSeconds(60), attempt -> call.apply(attempt.withNativeOcrSource(ownedSource)), ignored -> true)));
        } catch (OcrCapabilityException exception) {
            throw new FileParseStageExecutionException(exception.errorCode(), exception.retryable(), exception);
        }
        FileParseArtifact raw;
        try {
            raw = capture(context, source, callDigest, result, recovery != null);
            if (recovery != null) ocr.settleNativeArtifact(input,recovery,raw.artifactId());
        } catch (DataAccessException | FileStorageException failure) {
            if (recovery != null && ocr.recoverNative(input, recovery).isPresent())
                throw FileParseNativeOcrRecoveryAttempt.writebackFailed(failure);
            throw failure;
        }
        return regions(result, source, kind);
    }

    private FileParseArtifact capture(FileParseProcessorContext context, FileParseArtifact source, String callDigest,
            OcrProviderResult result, boolean owned) {
        var payload = mapper.valueToTree(result);
        byte[] bytes = mapper.writeValueAsBytes(payload);
        if (bytes.length > 20 * 1024 * 1024) throw new IllegalArgumentException("OCR detector evidence exceeds artifact budget");
        String key = "file-parse-ocr-region:" + context.tenantId() + ":" + context.sourceAppId() + ":"
                + context.requestId() + ":" + source.artifactId() + ":" + CanonicalJson.sha256Hex(payload);
        var proof = context.storageProof() == null ? null : context.storageProof().ocrOutput(source.artifactId(), key, bytes);
        var stored = artifacts.storeArtifact(new StoreFileParseArtifactCommand(context.tenantId(), context.sourceAppId(),
                context.requestId(), FileParseArtifactRole.OCR_RAW, "application/json", bytes, key, proof));
        String actorRef = "file-parse-stage:ocr-region:" + context.stageReceiptId();
        var workspace = context.requireWorkspaceWriter();
        var write = new FileParseArtifactWrite(context.tenantId(),
                context.sourceAppId(), context.requestId(), source.inputItemId(), context.stageReceiptId(),
                FileParseArtifactRole.OCR_RAW, stored.fileCode(), stored.contentType(), stored.sizeBytes(), stored.checksumSha256(),
                source.pageIndex(), source.pageLabel(), null, null, false, true,
                Map.of("sourceArtifactId", source.artifactId().toString(), "detectorCode", DETECTOR_CODE,
                        "regionCallDigest", callDigest), "SYSTEM", null, actorRef);
        if (owned) return workspace.addRelatedArtifact(write, source.artifactId(), FileParseArtifactRelationType.OCR_EXTRACTED_TO, 0);
        var raw = workspace.addArtifact(write);
        workspace.addArtifactRelation(new FileParseArtifactRelationWrite(context.tenantId(),
                context.sourceAppId(), context.requestId(), source.artifactId(), raw.artifactId(),
                FileParseArtifactRelationType.OCR_EXTRACTED_TO, 0, "SYSTEM", null, actorRef));
        return raw;
    }

    private List<FileParseArtifact> matchingRaw(FileParseProcessorContext context, String callDigest) {
        return FileParseOcrPageAccess.sourceEvidenceArtifacts(context).stream()
                .filter(raw -> raw.artifactRole() == FileParseArtifactRole.OCR_RAW
                        && DETECTOR_CODE.equals(raw.safeSummary().get("detectorCode"))
                        && callDigest.equals(raw.safeSummary().get("regionCallDigest"))).toList();
    }

    private OcrProviderResult readCached(FileParseProcessorContext context, FileParseArtifact source, FileParseArtifact raw) {
        FileParseOcrPageAccess.requireScope(context, raw);
        if (!source.artifactId().toString().equals(raw.safeSummary().get("sourceArtifactId"))
                || !relations.exists(context.tenantId(), context.sourceAppId(), context.requestId(), source.artifactId(),
                        raw.artifactId(), FileParseArtifactRelationType.OCR_EXTRACTED_TO)) {
            throw new IllegalStateException("FILE_PARSE_REGION_OCR_SOURCE_INVALID");
        }
        var bytes = artifacts.readContent(new ReadFileParseArtifactContentCommand(context.tenantId(), context.sourceAppId(),
                context.requestId(), raw.fileCode(), FileParseArtifactRole.OCR_RAW, "OCR_CALL_REUSE", Set.of("application/json"), context.storageProof())).bytes();
        if (bytes.length != raw.sizeBytes() || !Sha256Digests.bytes(bytes).equals(raw.checksumSha256())) {
            throw new IllegalStateException("FILE_PARSE_REGION_OCR_RESULT_INVALID");
        }
        return mapper.readValue(bytes, OcrProviderResult.class);
    }

    private List<FileParseRegion> regions(OcrProviderResult result, FileParseArtifact source, String kind) {
        if (result.nativeEvidence() == null) {
            throw new FileParseStageExecutionException("FILE_PARSE_REGION_NATIVE_EVIDENCE_UNAVAILABLE", false,
                    new IllegalArgumentException("Native OCR evidence is required for replayable region proposals"));
        }
        if (result.layout() == null) return List.of();
        if (result.layout().pages().size() != 1) throw new IllegalArgumentException("OCR region layout must identify one input image page");
        var page = result.layout().pages().getFirst();
        if (!Objects.equals(page.width(), source.width()) || !Objects.equals(page.height(), source.height())) return List.of();
        var nativePayload = mapper.readTree(result.nativeEvidence().payload());
        List<FileParseRegion> regions = new ArrayList<>();
        for (var group : page.groups()) {
            if (!kind.equals(group.kind())) continue;
            var bounds = OcrLayoutBounds.from(page, group.region());
            if (bounds.isEmpty()) continue;
            if (nativePayload.at(group.providerPath()).isMissingNode()) {
                throw new FileParseStageExecutionException("FILE_PARSE_REGION_SOURCE_PATH_INVALID", false,
                        new IllegalArgumentException("Native OCR group evidence cannot be resolved"));
            }
            if (regions.size() >= FileParseRegionPolicy.MAXIMUM_REGIONS_CEILING) {
                throw new IllegalArgumentException("OCR region count exceeds configured ceiling");
            }
            var box = bounds.orElseThrow();
            regions.add(new FileParseRegion("ocr-region-" + (regions.size() + 1), new FileParseNormalizedRectangle(box.left(), box.top(),
                    box.right() - box.left(), box.bottom() - box.top())));
        }
        return List.copyOf(regions);
    }
}
