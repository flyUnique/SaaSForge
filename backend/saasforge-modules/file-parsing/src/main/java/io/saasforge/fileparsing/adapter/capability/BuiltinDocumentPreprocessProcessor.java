package io.saasforge.fileparsing.adapter.capability;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;
import io.saasforge.fileparsing.config.FileParsingProperties;
import io.saasforge.fileparsing.adapter.region.ConfiguredGridFileParseRegionDetector;
import io.saasforge.fileparsing.adapter.region.ConfiguredRectanglesFileParseRegionDetector;
import io.saasforge.fileparsing.adapter.region.FileParseRegionCropper;
import io.saasforge.fileparsing.adapter.region.WhitespaceFileParseRegionDetector;
import io.saasforge.fileparsing.adapter.region.QrAnchorFileParseRegionDetector;
import io.saasforge.fileparsing.adapter.region.ChainFileParseRegionDetector;
import io.saasforge.fileparsing.adapter.region.HttpFileParseRegionDetector;
import io.saasforge.fileparsing.port.FileParseRegionDetector;
import io.saasforge.fileparsing.core.region.FileParseRegionDetectorRegistry;
import io.saasforge.fileparsing.core.region.FileParseRegionPolicy;
import io.saasforge.fileparsing.port.FileParseRegionDetectionCommand;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.profile.FileParseSchemaPagePartition;
import io.saasforge.fileparsing.core.stage.FileParseArtifactRelationWrite;
import io.saasforge.fileparsing.core.stage.FileParseArtifactWrite;
import io.saasforge.fileparsing.core.stage.FileParseCheckpointWrite;
import io.saasforge.fileparsing.core.stage.FileParseExecutionTarget;
import io.saasforge.fileparsing.core.stage.FileParseGroupItemsWrite;
import io.saasforge.fileparsing.core.stage.FileParseGroupWrite;
import io.saasforge.fileparsing.core.stage.FileParseInputItemWrite;
import io.saasforge.fileparsing.core.stage.FileParseIssueWrite;
import io.saasforge.fileparsing.core.stage.FileParseProcessorContext;
import io.saasforge.fileparsing.core.stage.FileParsePreprocessStorageProof;
import io.saasforge.fileparsing.core.stage.FileParseProcessorDescriptor;
import io.saasforge.fileparsing.core.stage.FileParseProcessorResult;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.stage.FileParseStageOutcome;
import io.saasforge.fileparsing.core.stage.FileParseWorkspaceWriter;
import io.saasforge.fileparsing.core.workspace.FileParseArtifact;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRelationType;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;
import io.saasforge.fileparsing.core.workspace.FileParseCheckpoint;
import io.saasforge.fileparsing.core.workspace.FileParseCheckpointType;
import io.saasforge.fileparsing.core.workspace.FileParseGroup;
import io.saasforge.fileparsing.core.workspace.FileParseGroupItemRole;
import io.saasforge.fileparsing.core.workspace.FileParseGroupState;
import io.saasforge.fileparsing.core.workspace.FileParseInputItem;
import io.saasforge.fileparsing.core.workspace.FileParseInputItemState;
import io.saasforge.fileparsing.core.workspace.FileParseInputSourceKind;
import io.saasforge.fileparsing.core.workspace.FileParseIssue;
import io.saasforge.fileparsing.core.workspace.FileParseIssueSeverity;
import io.saasforge.fileparsing.core.request.FileParseRequestStatus;
import io.saasforge.fileparsing.port.ExecuteFileParseMultimodalAiCommand;
import io.saasforge.fileparsing.port.FileParseAiExecutionContextResolver;
import io.saasforge.fileparsing.port.FileParseArtifactContent;
import io.saasforge.fileparsing.port.FileParseArtifactPort;
import io.saasforge.fileparsing.port.FileParseArchiveInspector;
import io.saasforge.fileparsing.port.FileParseMultimodalAiResult;
import io.saasforge.fileparsing.port.FileParseMultimodalAiService;
import io.saasforge.fileparsing.port.FileParseWorkloadGuard;
import io.saasforge.fileparsing.port.ReadFileParseArtifactContentCommand;
import io.saasforge.fileparsing.port.StoreFileParseArtifactCommand;
import io.saasforge.fileparsing.port.StoredFileParseArtifact;
import io.saasforge.security.SecurityContext;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.encryption.InvalidPasswordException;
import org.apache.pdfbox.rendering.ImageType;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.apache.pdfbox.text.PDFTextStripper;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.FutureTask;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

public class BuiltinDocumentPreprocessProcessor implements io.saasforge.fileparsing.port.FileParseStageProcessor {

    public static final String PROCESSOR_CODE = "builtin.document-preprocess";
    public static final String PROCESSOR_VERSION = "1";

    private static final Set<String> SUPPORTED_INPUT_CONTENT_TYPES = Set.of(
            "application/pdf",
            "application/zip",
            "image/jpeg",
            "image/png",
            "image/webp",
            "text/plain",
            "application/json",
            "text/csv"
    );
    private static final String OCTET_STREAM = "application/octet-stream";
    private static final int REMOTE_MAXIMUM_ARTIFACTS_CEILING = 64;
    private static final long REMOTE_TIMEOUT_SECONDS_CEILING = 300L;
    private static final String ACTOR_TYPE = "SYSTEM";

    private final io.saasforge.fileparsing.application.preprocess.FileParsePreprocessService preprocessService;
    private final FileParseArtifactPort artifactPort;
    private final FileParseZipInspector zipInspector;
    private final FileParsePdfInspector pdfInspector;
    private final FileParseImageNormalizer imageNormalizer;
    private final FileParsingProperties properties;
    private final FileParseMultimodalAiService preparseSummaryAiService;
    private final FileParseAiExecutionContextResolver aiExecutionContextResolver;
    private final ObjectMapper objectMapper;
    private final FileParseWorkloadGuard workloadGuard;
    private final FileParseRegionCropper regionCropper;

    public BuiltinDocumentPreprocessProcessor(
            FileParseArtifactPort artifactPort,
            FileParseZipInspector zipInspector,
            FileParsePdfInspector pdfInspector,
            FileParseImageNormalizer imageNormalizer,
            FileParsingProperties properties,
            io.saasforge.fileparsing.application.preprocess.FileParsePreprocessService preprocessService
    ) {
        this(artifactPort, zipInspector, pdfInspector, imageNormalizer, properties,
                FileParseWorkloadGuard.unlimited(), preprocessService);
    }

    public BuiltinDocumentPreprocessProcessor(
            FileParseArtifactPort artifactPort,
            FileParseZipInspector zipInspector,
            FileParsePdfInspector pdfInspector,
            FileParseImageNormalizer imageNormalizer,
            FileParsingProperties properties,
            FileParseWorkloadGuard workloadGuard,
            io.saasforge.fileparsing.application.preprocess.FileParsePreprocessService preprocessService
    ) {
        this(artifactPort, zipInspector, pdfInspector, imageNormalizer, properties, workloadGuard, defaultRegionDetectors(artifactPort, new tools.jackson.databind.json.JsonMapper()), preprocessService);
    }

    public BuiltinDocumentPreprocessProcessor(
            FileParseArtifactPort artifactPort,
            FileParseZipInspector zipInspector,
            FileParsePdfInspector pdfInspector,
            FileParseImageNormalizer imageNormalizer,
            FileParsingProperties properties,
            FileParseWorkloadGuard workloadGuard,
            FileParseRegionDetectorRegistry regionDetectors,
            io.saasforge.fileparsing.application.preprocess.FileParsePreprocessService preprocessService
    ) {
        this.preprocessService = Objects.requireNonNull(preprocessService);
        this.artifactPort = Objects.requireNonNull(artifactPort, "artifactPort must not be null");
        this.zipInspector = Objects.requireNonNull(zipInspector, "zipInspector must not be null");
        this.pdfInspector = Objects.requireNonNull(pdfInspector, "pdfInspector must not be null");
        this.imageNormalizer = Objects.requireNonNull(imageNormalizer, "imageNormalizer must not be null");
        this.properties = Objects.requireNonNull(properties, "properties must not be null");
        this.preparseSummaryAiService = null;
        this.aiExecutionContextResolver = null;
        this.objectMapper = new tools.jackson.databind.json.JsonMapper();
        this.workloadGuard = Objects.requireNonNull(workloadGuard, "workloadGuard must not be null");
        this.regionCropper = new FileParseRegionCropper(regionDetectors);
    }

    public BuiltinDocumentPreprocessProcessor(
            FileParseArtifactPort artifactPort,
            FileParseZipInspector zipInspector,
            FileParsePdfInspector pdfInspector,
            FileParseImageNormalizer imageNormalizer,
            FileParsingProperties properties,
            FileParseMultimodalAiService preparseSummaryAiService,
            FileParseAiExecutionContextResolver aiExecutionContextResolver,
            ObjectMapper objectMapper,
            io.saasforge.fileparsing.application.preprocess.FileParsePreprocessService preprocessService
    ) {
        this(artifactPort, zipInspector, pdfInspector, imageNormalizer, properties, preparseSummaryAiService,
                aiExecutionContextResolver, objectMapper, FileParseWorkloadGuard.unlimited(), preprocessService);
    }

    public BuiltinDocumentPreprocessProcessor(
            FileParseArtifactPort artifactPort,
            FileParseZipInspector zipInspector,
            FileParsePdfInspector pdfInspector,
            FileParseImageNormalizer imageNormalizer,
            FileParsingProperties properties,
            FileParseMultimodalAiService preparseSummaryAiService,
            FileParseAiExecutionContextResolver aiExecutionContextResolver,
            ObjectMapper objectMapper,
            FileParseWorkloadGuard workloadGuard,
            io.saasforge.fileparsing.application.preprocess.FileParsePreprocessService preprocessService
    ) {
        this(artifactPort, zipInspector, pdfInspector, imageNormalizer, properties, preparseSummaryAiService,
                aiExecutionContextResolver, objectMapper, workloadGuard, defaultRegionDetectors(artifactPort, objectMapper), preprocessService);
    }

    public BuiltinDocumentPreprocessProcessor(
            FileParseArtifactPort artifactPort,
            FileParseZipInspector zipInspector,
            FileParsePdfInspector pdfInspector,
            FileParseImageNormalizer imageNormalizer,
            FileParsingProperties properties,
            FileParseMultimodalAiService preparseSummaryAiService,
            FileParseAiExecutionContextResolver aiExecutionContextResolver,
            ObjectMapper objectMapper,
            FileParseWorkloadGuard workloadGuard,
            FileParseRegionDetectorRegistry regionDetectors,
            io.saasforge.fileparsing.application.preprocess.FileParsePreprocessService preprocessService
    ) {
        this.preprocessService = Objects.requireNonNull(preprocessService);
        this.artifactPort = Objects.requireNonNull(artifactPort, "artifactPort must not be null");
        this.zipInspector = Objects.requireNonNull(zipInspector, "zipInspector must not be null");
        this.pdfInspector = Objects.requireNonNull(pdfInspector, "pdfInspector must not be null");
        this.imageNormalizer = Objects.requireNonNull(imageNormalizer, "imageNormalizer must not be null");
        this.properties = Objects.requireNonNull(properties, "properties must not be null");
        this.preparseSummaryAiService = Objects.requireNonNull(
                preparseSummaryAiService,
                "preparseSummaryAiService must not be null"
        );
        this.aiExecutionContextResolver = Objects.requireNonNull(
                aiExecutionContextResolver,
                "aiExecutionContextResolver must not be null"
        );
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper must not be null").rebuild().build();
        this.workloadGuard = Objects.requireNonNull(workloadGuard, "workloadGuard must not be null");
        this.regionCropper = new FileParseRegionCropper(regionDetectors);
    }

    private static FileParseRegionDetectorRegistry defaultRegionDetectors(FileParseArtifactPort artifactPort, ObjectMapper mapper) {
        List<FileParseRegionDetector> detectors = new ArrayList<>(List.of(new ConfiguredRectanglesFileParseRegionDetector(),
                new ConfiguredGridFileParseRegionDetector(), new WhitespaceFileParseRegionDetector(), new QrAnchorFileParseRegionDetector(),
                new HttpFileParseRegionDetector(List.of(), mapper, artifactPort)));
        detectors.add(new ChainFileParseRegionDetector(() -> new FileParseRegionDetectorRegistry(detectors), mapper, artifactPort));
        return new FileParseRegionDetectorRegistry(detectors);
    }

    @Override
    public FileParseProcessorDescriptor descriptor() {
        return FileParseProcessorDescriptor.builder(PROCESSOR_CODE, PROCESSOR_VERSION, FileParseStageCode.PREPROCESS)
                .supportedTargets(Set.of(
                        FileParseExecutionTarget.IN_PROCESS,
                        FileParseExecutionTarget.MANAGED_FUNCTION,
                        FileParseExecutionTarget.SANDBOX
                ))
                .inputRoles(Set.of(FileParseArtifactRole.INPUT))
                .outputRoles(Set.of(
                        FileParseArtifactRole.ARCHIVE_MEMBER,
                        FileParseArtifactRole.PREPROCESS_PAGE,
                        FileParseArtifactRole.NATIVE_TEXT,
                        FileParseArtifactRole.OCR_RAW,
                        FileParseArtifactRole.EVIDENCE
                ))
                .safeParameters(safeParameterSchema())
                .checkpointTypes(Set.of(FileParseCheckpointType.GROUP_CONFIRMATION))
                .groups(true)
                .skippable(true)
                .build();
    }

    @Override
    public String processorCode() {
        return PROCESSOR_CODE;
    }

    @Override
    public String processorVersion() {
        return PROCESSOR_VERSION;
    }

    @Override
    public FileParseStageCode stageCode() {
        return FileParseStageCode.PREPROCESS;
    }

    @Override
    public Set<FileParseExecutionTarget> allowedTargets() {
        return Set.of(
                FileParseExecutionTarget.IN_PROCESS,
                FileParseExecutionTarget.MANAGED_FUNCTION,
                FileParseExecutionTarget.SANDBOX
        );
    }

    @Override
    public boolean skippable() {
        return true;
    }

    @Override
    public long maximumInputBytes() {
        return properties.getMaxInputBytes();
    }

    @Override
    public long maximumOutputBytes() {
        return properties.getMaxInputBytes();
    }

    @Override
    public FileParseProcessorResult execute(FileParseProcessorContext context) {
        if (context.stageCode() != stageCode()) {
            throw new IllegalArgumentException("document preprocess processor received wrong stage");
        }
        properties.validate();
        PreprocessRuntimePolicy runtimePolicy = runtimePolicy(context.safeParameters());
        PreprocessGroupingPolicy groupingPolicy = groupingPolicy(context.safeParameters());
        FileParseWorkspaceWriter writer = context.requireWorkspaceWriter();
        List<Long> createdArtifactIds = new ArrayList<>();
        List<FileParseArtifact> createdArtifacts = new ArrayList<>();
        List<FileParseIssue> issues = new ArrayList<>();
        Map<String, Object> output = new LinkedHashMap<>(context.safeInputs());
        removeTransientFields(output);
        int pageCount = 0;
        int archiveMemberCount = 0;
        int nativeTextCount = 0;
        DerivedInputItemOrderAllocator inputItemOrderAllocator = new DerivedInputItemOrderAllocator(
                nextDerivedInputItemOrder(context)
        );
        for (FileParseArtifact inputArtifact : inputArtifacts(context)) {
            FileParseArtifactContent content = readContent(context, inputArtifact);
            try {
                String contentType = canonicalContentType(content.contentType());
                switch (contentType) {
                    case "application/zip" -> archiveMemberCount += preprocessZip(
                            context,
                            writer,
                            inputArtifact,
                            content,
                            createdArtifactIds,
                            createdArtifacts,
                            inputItemOrderAllocator,
                            runtimePolicy
                    );
                    case "application/pdf" -> {
                        PdfPreprocessResult pdfResult = preprocessPdf(
                                context,
                                writer,
                                inputArtifact,
                                content,
                                createdArtifactIds,
                                createdArtifacts,
                                runtimePolicy,
                                inputArtifact.artifactId()
                        );
                        pageCount += pdfResult.pageCount();
                        nativeTextCount += pdfResult.nativeTextCount();
                    }
                    case "image/jpeg", "image/png", "image/webp" -> {
                        preprocessImage(
                                context,
                                writer,
                                inputArtifact,
                                content,
                                createdArtifactIds,
                                createdArtifacts,
                                0,
                                runtimePolicy,
                                inputArtifact.artifactId()
                        );
                        pageCount++;
                    }
                    case "text/plain", "application/json", "text/csv" -> {
                        preprocessNative(context, writer, inputArtifact, content, createdArtifactIds, createdArtifacts);
                        nativeTextCount++;
                    }
                    default -> issues.add(writeBlockingIssue(
                            context,
                            writer,
                            inputArtifact.artifactId(),
                            "FILE_PARSE_PREPROCESS_UNSUPPORTED_CONTENT_TYPE",
                            "file parse preprocess input content type is not supported"
                    ));
                }
            } catch (FileParseInputRejectedException exception) {
                issues.add(writeBlockingIssue(
                        context,
                        writer,
                        inputArtifact.artifactId(),
                        exception.issueCode(),
                        exception.safeMessage()
                ));
            }
        }
        return finishPrepared(withDerivedInputs(context, inputItemOrderAllocator.derivedItems), createdArtifacts,
                createdArtifactIds, issues, archiveMemberCount);
    }

    /** Accept only already published native artifacts. No splitter, renderer or provider executes here. */
    public FileParseProcessorResult finishPublished(FileParseProcessorContext context, List<FileParseArtifact> published) {
        if (context.stageCode() != stageCode() || context.stageReceiptId() == null || published.isEmpty())
            throw new IllegalArgumentException("published preprocessing output is required");
        validatePublishedParameters(context);
        var policy = runtimePolicy(context.safeParameters());
        var ids = new java.util.HashSet<Long>();
        for (var artifact : published) {
            if (!ids.add(artifact.artifactId()) || !context.tenantId().equals(artifact.tenantId())
                    || !context.sourceAppId().equals(artifact.sourceAppId()) || !context.requestId().equals(artifact.requestId())
                    || !context.stageReceiptId().equals(artifact.stageReceiptId())
                    || !Set.of(FileParseArtifactRole.PREPROCESS_PAGE, FileParseArtifactRole.NATIVE_TEXT,
                            FileParseArtifactRole.ARCHIVE_MEMBER).contains(artifact.artifactRole()))
                throw new IllegalArgumentException("published preprocessing artifact scope or role differs");
            if (artifact.width() != null && artifact.height() != null
                    && Math.multiplyExact((long) artifact.width(), artifact.height()) > policy.maxImageSourcePixels())
                throw new IllegalArgumentException("published preprocessing pixel budget exceeded");
        }
        requirePageBudget(published, policy, 0);
        return finishPrepared(context, List.copyOf(published), published.stream().map(FileParseArtifact::artifactId).toList(),
                new ArrayList<>(), (int) published.stream().filter(a -> a.artifactRole() == FileParseArtifactRole.ARCHIVE_MEMBER).count());
    }

    public void validatePublishedParameters(FileParseProcessorContext context) {
        if (context.stageCode() != stageCode()) throw new IllegalArgumentException("published preprocessing stage differs");
        if (context.safeParameters().containsKey("preparseSummaryAiUseCaseCode"))
            throw new IllegalArgumentException("Flow preparse enrichment requires an explicit Tool");
        if (!com.networknt.schema.SchemaRegistry.withDialect(com.networknt.schema.dialect.Draft202012.getInstance())
                .getSchema(descriptor().safeParameterSchema()).validate(new tools.jackson.databind.json.JsonMapper().valueToTree(context.safeParameters())).isEmpty())
            throw new IllegalArgumentException("FLOW_STAGE_CONTRACT_PARAMETERS_INVALID");
        properties.validate();
        runtimePolicy(context.safeParameters()); groupingPolicy(context.safeParameters());
    }

    private FileParseProcessorResult finishPrepared(FileParseProcessorContext context, List<FileParseArtifact> createdArtifacts,
            List<Long> createdArtifactIds, List<FileParseIssue> issues, int archiveMemberCount) {
        var writer = context.requireWorkspaceWriter();
        var output = new LinkedHashMap<String, Object>(context.safeInputs());
        removeTransientFields(output);
        int pageCount = (int) createdArtifacts.stream().filter(artifact -> artifact.artifactRole() == FileParseArtifactRole.PREPROCESS_PAGE).count();
        int nativeTextCount = (int) createdArtifacts.stream().filter(artifact -> artifact.artifactRole() == FileParseArtifactRole.NATIVE_TEXT).count();
        applyImageQualityPolicy(context, writer, createdArtifacts, issues);
        output.put("preprocessedPageCount", pageCount);
        output.put("archiveMemberCount", archiveMemberCount);
        output.put("nativeTextArtifactCount", nativeTextCount);
        if (pageCount > 0) {
            output.put("preprocessedContentType", "image/png");
            output.put("preprocessedArtifactRole", FileParseArtifactRole.PREPROCESS_PAGE.name());
            output.put("preprocessedLocallyProcessable", true);
        }
        FileParseStageOutcome outcome = issues.stream().anyMatch(FileParseIssue::blocking)
                ? FileParseStageOutcome.FAILED
                : FileParseStageOutcome.SUCCEEDED;
        if (outcome == FileParseStageOutcome.FAILED) {
            return new FileParseProcessorResult(outcome, Map.copyOf(output), List.copyOf(issues))
                    .withCreatedArtifactIds(createdArtifactIds);
        }
        PreprocessGroupingResult grouping = applyGrouping(context, writer, createdArtifacts, groupingPolicy(context.safeParameters()));
        output.put("groupCount", grouping.createdGroupIds().size());
        output.put("preparseSummary", grouping.preparseSummary());
        if (grouping.checkpointId().isPresent()) {
            return new FileParseProcessorResult(
                    FileParseStageOutcome.WAITING_CONFIRMATION,
                    Map.copyOf(output),
                    List.copyOf(issues),
                    List.copyOf(createdArtifactIds),
                    grouping.createdGroupIds(),
                    List.of(),
                    grouping.checkpointId()
            );
        }
        return new FileParseProcessorResult(
                outcome,
                Map.copyOf(output),
                List.copyOf(issues),
                List.copyOf(createdArtifactIds),
                grouping.createdGroupIds(),
                List.of(),
                java.util.Optional.empty()
        );
    }

    private Map<String, Object> imageEnhancement(FileParseProcessorContext context) {
        Object configured = context.safeParameters().get("imageEnhancement");
        if (configured == null) return Map.of();
        if (!(configured instanceof Map<?, ?> values)) throw new IllegalArgumentException("imageEnhancement must be an object");
        Map<String, Object> result = new LinkedHashMap<>();
        values.forEach((key, value) -> {
            if (!(key instanceof String name)) throw new IllegalArgumentException("imageEnhancement keys must be strings");
            result.put(name, value);
        });
        return Map.copyOf(result);
    }

    private void applyImageQualityPolicy(FileParseProcessorContext context, FileParseWorkspaceWriter writer,
            List<FileParseArtifact> artifacts, List<FileParseIssue> issues) {
        double minimumContrast = qualityThreshold(context.safeParameters(), "imageMinimumContrast", 0);
        double minimumBrightness = qualityThreshold(context.safeParameters(), "imageMinimumBrightness", 0);
        double maximumBlur = qualityThreshold(context.safeParameters(), "imageMaximumBlurScore", 1);
        String policy = context.safeParameters().getOrDefault("imageQualityPolicy", "REPORT").toString();
        if (!Set.of("REPORT", "REJECT").contains(policy)) throw new IllegalArgumentException("image quality policy is invalid");
        for (var artifact : artifacts) {
            if (!(artifact.safeSummary().get("imageQuality") instanceof Map<?, ?> quality)) continue;
            if (((Number) quality.get("contrast")).doubleValue() >= minimumContrast
                    && ((Number) quality.get("brightness")).doubleValue() >= minimumBrightness
                    && ((Number) quality.get("blurScore")).doubleValue() <= maximumBlur) continue;
            issues.add(writer.addIssue(new FileParseIssueWrite(context.tenantId(), context.sourceAppId(), context.requestId(),
                    context.stageReceiptId(), null, null, artifact.artifactId(), "FILE_PARSE_IMAGE_QUALITY_LOW",
                    "REJECT".equals(policy) ? FileParseIssueSeverity.BLOCKING : FileParseIssueSeverity.WARNING, false,
                    "image quality is below the configured threshold", null, ACTOR_TYPE, null, actorRef(context))));
        }
    }

    private static double qualityThreshold(Map<String, Object> parameters, String key, double fallback) {
        Object value = parameters.get(key);
        if (value == null) return fallback;
        if (!(value instanceof Number number) || !Double.isFinite(number.doubleValue()) || number.doubleValue() < 0 || number.doubleValue() > 1) {
            throw new IllegalArgumentException("image quality threshold must be between zero and one");
        }
        return number.doubleValue();
    }

    private void preprocessNative(FileParseProcessorContext context, FileParseWorkspaceWriter writer,
            FileParseArtifact input, FileParseArtifactContent content, List<Long> createdIds,
            List<FileParseArtifact> createdArtifacts) {
        var plan = preprocessPlan(input, 0, 0, "native-content", FileParseArtifactRole.NATIVE_TEXT,
                FileParseArtifactRelationType.EVIDENCE_OF,
                List.of(new io.saasforge.fileparsing.core.preprocess.FileParsePreprocessRecipe.Step(
                        io.saasforge.fileparsing.adapter.preprocess.LocalNativeContentPreprocessOperation.descriptor(), Map.of())));
        FileParseArtifact artifact = preprocessService.prepare(context, List.of(plan)).getFirst().artifact();
        createdIds.add(artifact.artifactId());
        createdArtifacts.add(artifact);
    }

    private int preprocessZip(
            FileParseProcessorContext context,
            FileParseWorkspaceWriter writer,
            FileParseArtifact inputArtifact,
            FileParseArtifactContent content,
            List<Long> createdArtifactIds,
            List<FileParseArtifact> createdArtifacts,
            DerivedInputItemOrderAllocator inputItemOrderAllocator,
            PreprocessRuntimePolicy runtimePolicy
    ) {
        FileParseArchiveInspector.Inspection inspection = zipInspector.inspect(content.bytes(), zipPolicy(runtimePolicy));
        int created = 0;
        var zipLimits = zipPolicy(runtimePolicy);
        List<io.saasforge.fileparsing.core.preprocess.FileParsePreprocessPlan> plans = new ArrayList<>();
        for (var member : inspection.members()) {
            plans.add(preprocessPlan(inputArtifact, null, inputItemOrderAllocator.next(), "archive-members",
                    FileParseArtifactRole.ARCHIVE_MEMBER, FileParseArtifactRelationType.ARCHIVE_CONTAINS,
                    List.of(new io.saasforge.fileparsing.core.preprocess.FileParsePreprocessRecipe.Step(
                            io.saasforge.fileparsing.adapter.preprocess.ZipMemberPreprocessOperation.descriptor(),
                            Map.of("memberOrder", member.memberOrder(), "maxMembers", zipLimits.maxMembers(),
                                    "maxMemberBytes", zipLimits.maxMemberBytes(), "maxTotalBytes", zipLimits.maxTotalBytes(),
                                    "maxDepth", zipLimits.maxDepth())))));
        }
        var preparedMembers = preprocessService.prepare(context, plans);
        for (int memberIndex = 0; memberIndex < inspection.members().size(); memberIndex++) {
            var member = inspection.members().get(memberIndex);
            var prepared = preparedMembers.get(memberIndex);
            var artifact = prepared.artifact();
            inputItemOrderAllocator.derivedItems.add(prepared.derivedInput());
            createdArtifactIds.add(artifact.artifactId()); createdArtifacts.add(artifact);
            FileParseArtifactContent memberContent = readContent(context, artifact);
            switch (member.contentType()) {
                case "application/pdf" -> preprocessPdf(context, writer, artifact, memberContent, createdArtifactIds, createdArtifacts, runtimePolicy, inputArtifact.artifactId());
                case "image/png", "image/jpeg", "image/webp" -> preprocessImage(context, writer, artifact, memberContent,
                        createdArtifactIds, createdArtifacts, 0, runtimePolicy, inputArtifact.artifactId());
                case "text/plain", "application/json", "text/csv" -> preprocessNative(context, writer, artifact, memberContent,
                        createdArtifactIds, createdArtifacts);
                default -> throw new FileParseInputRejectedException("FILE_PARSE_ARCHIVE_UNSUPPORTED_MEMBER_TYPE",
                        "archive member requires a supported concrete document format");
            }
            created++;
        }
        return created;
    }

    private static FileParseProcessorContext withDerivedInputs(FileParseProcessorContext context, List<FileParseInputItem> derived) {
        if (derived.isEmpty()) return context;
        var workspace = context.requireWorkspace();
        List<FileParseInputItem> inputs = new ArrayList<>(workspace.inputItems());
        inputs.addAll(derived);
        var view = new io.saasforge.fileparsing.application.pipeline.FileParseStageWorkspace(workspace.request(), inputs,
                workspace.artifacts(), workspace.groups(), workspace.groupItems(), workspace.candidateItems(), workspace.issues(), workspace.openCheckpoint());
        return new FileParseProcessorContext(context.tenantId(), context.sourceAppId(), context.requestId(), context.stageCode(),
                context.safeInputs(), context.safeParameters(), view, context.workspaceWriter(), context.stageReceiptId(),
                        context.storageProof());
    }

    private static int nextDerivedInputItemOrder(FileParseProcessorContext context) {
        return context.requireWorkspace().inputItems().stream()
                .filter(item -> item.sourceKind() != FileParseInputSourceKind.ARCHIVE_MEMBER)
                .mapToInt(FileParseInputItem::itemOrder)
                .max()
                .orElse(-1) + 1;
    }

    private static final class DerivedInputItemOrderAllocator {

        private int nextOrder;
        private final List<FileParseInputItem> derivedItems = new ArrayList<>();

        private DerivedInputItemOrderAllocator(int firstOrder) {
            this.nextOrder = Math.max(0, firstOrder);
        }

        private int next() {
            return nextOrder++;
        }
    }

    private PdfPreprocessResult preprocessPdf(
            FileParseProcessorContext context,
            FileParseWorkspaceWriter writer,
            FileParseArtifact inputArtifact,
            FileParseArtifactContent content,
            List<Long> createdArtifactIds,
            List<FileParseArtifact> createdArtifacts,
            PreprocessRuntimePolicy runtimePolicy,
            Long rootArtifactId
    ) {
        FileParsePdfInspector.Inspection inspection = pdfInspector.inspect(content.bytes(), pdfPolicy(runtimePolicy));
        requirePageBudget(createdArtifacts, runtimePolicy, inspection.pageCount());
        if (!runtimePolicy.localPdfRenderingEnabled()) {
            throw new FileParseInputRejectedException(
                    "FILE_PARSE_PDF_RENDER_REQUIRES_REMOTE",
                    "PDF rendering requires managed-function or sandbox execution"
            );
        }
        int nativeTextCount = storeNativeTextIfPresent(
                context,
                writer,
                inputArtifact,
                content,
                createdArtifactIds,
                createdArtifacts
        );
        List<io.saasforge.fileparsing.core.preprocess.FileParsePreprocessPlan> plans = new ArrayList<>();
        for (int i = 0; i < inspection.pageCount(); i++) plans.add(preprocessPlan(inputArtifact, i, i,
                "pdf-pages", FileParseArtifactRole.PREPROCESS_PAGE, FileParseArtifactRelationType.PDF_RENDERED_PAGE,
                List.of(new io.saasforge.fileparsing.core.preprocess.FileParsePreprocessRecipe.Step(
                        io.saasforge.fileparsing.adapter.preprocess.PdfBoxPreprocessOperation.descriptor(false),
                        Map.of("dpi", runtimePolicy.localPdfRenderDpi(), "maxPages", runtimePolicy.maxPages(),
                                "maxPixels", runtimePolicy.maxImageSourcePixels(), "maxOutputBytes", properties.getMaxInputBytes(),
                                "timeoutSeconds", Math.max(1, runtimePolicy.localPdfRenderTimeout().toSeconds()))), imageStep(context, runtimePolicy))));
        var recovery = io.saasforge.fileparsing.core.preprocess.FileParsePdfRecovery.parse(context.safeParameters().get("pdfRecovery"), objectMapper);
        for (var prepared : preprocessService.preparePdf(context, plans, recovery)) {
            FileParseArtifact artifact = prepared.artifact();
            createdArtifactIds.add(artifact.artifactId()); createdArtifacts.add(artifact);
            cropRegions(context, writer, artifact, preparedImage(context, prepared), rootArtifactId, createdArtifactIds, createdArtifacts, runtimePolicy);
        }
        return new PdfPreprocessResult(inspection.pageCount(), nativeTextCount);
    }

    private int storeNativeTextIfPresent(
            FileParseProcessorContext context,
            FileParseWorkspaceWriter writer,
            FileParseArtifact inputArtifact,
            FileParseArtifactContent content,
            List<Long> createdArtifactIds,
            List<FileParseArtifact> createdArtifacts
    ) {
        var plans = preprocessService.frozenPlans(context, inputArtifact.artifactId(), "pdf-native-text");
        if (plans.isEmpty()) {
            try (PDDocument document = pdfInspector.openReadablePdf(content.bytes())) {
                if (new PDFTextStripper().getText(document).trim().isBlank()) return 0;
            } catch (IOException exception) { return 0; }
            plans = List.of(preprocessPlan(inputArtifact, null, 0, "pdf-native-text", FileParseArtifactRole.NATIVE_TEXT,
                    FileParseArtifactRelationType.EVIDENCE_OF, List.of(new io.saasforge.fileparsing.core.preprocess.FileParsePreprocessRecipe.Step(
                            io.saasforge.fileparsing.adapter.preprocess.PdfBoxNativeTextPreprocessOperation.descriptor(), Map.of()))));
        }
        var artifact = preprocessService.prepare(context, plans).getFirst().artifact();
        createdArtifactIds.add(artifact.artifactId()); createdArtifacts.add(artifact);
        return 1;
    }

    private io.saasforge.fileparsing.core.preprocess.FileParsePreprocessRecipe.Step imageStep(
            FileParseProcessorContext context, PreprocessRuntimePolicy policy) {
        var limits = imagePolicy(policy);
        return new io.saasforge.fileparsing.core.preprocess.FileParsePreprocessRecipe.Step(
                io.saasforge.fileparsing.adapter.preprocess.LocalImagePreprocessOperation.descriptor(),
                Map.of("maxWidth", limits.maxWidth(), "maxHeight", limits.maxHeight(), "maxPixels", limits.maxPixels(),
                        "maxSourcePixels", limits.maxSourcePixels(), "maxOutputBytes", Math.min(limits.maxOutputBytes(), 67108864),
                        "enhancement", imageEnhancement(context)));
    }

    private static io.saasforge.fileparsing.core.preprocess.FileParsePreprocessPlan preprocessPlan(
            FileParseArtifact source, Integer page, int order, String recipeCode, FileParseArtifactRole role,
            FileParseArtifactRelationType relation, List<io.saasforge.fileparsing.core.preprocess.FileParsePreprocessRecipe.Step> steps) {
        return new io.saasforge.fileparsing.core.preprocess.FileParsePreprocessPlan(
                recipeCode + ":" + source.artifactId() + ":" + order, source.artifactId(), source.checksumSha256(), page, order,
                new io.saasforge.fileparsing.core.preprocess.FileParsePreprocessRecipe(recipeCode, "1", steps), role, relation);
    }

    private FileParseImageNormalizer.NormalizedImage preparedImage(FileParseProcessorContext context,
            io.saasforge.fileparsing.core.preprocess.FileParsePreprocessResult prepared) {
        var artifact = prepared.artifact();
        return new FileParseImageNormalizer.NormalizedImage(artifact.contentType(), artifact.width(), artifact.height(),
                artifact.sizeBytes(), artifact.checksumSha256(), readContent(context, artifact).bytes(), prepared.geometry());
    }

    private void preprocessImage(
            FileParseProcessorContext context,
            FileParseWorkspaceWriter writer,
            FileParseArtifact inputArtifact,
            FileParseArtifactContent content,
            List<Long> createdArtifactIds,
            List<FileParseArtifact> createdArtifacts,
            int pageIndex,
            PreprocessRuntimePolicy runtimePolicy,
            Long rootArtifactId
    ) {
        requirePageBudget(createdArtifacts, runtimePolicy, 1);
        var plan = preprocessPlan(inputArtifact, pageIndex, pageIndex, "image-pages", FileParseArtifactRole.PREPROCESS_PAGE,
                FileParseArtifactRelationType.IMAGE_NORMALIZED_TO, List.of(imageStep(context, runtimePolicy)));
        var prepared = preprocessService.prepare(context, List.of(plan)).getFirst();
        var artifact = prepared.artifact();
        createdArtifactIds.add(artifact.artifactId()); createdArtifacts.add(artifact);
        cropRegions(context, writer, artifact, preparedImage(context, prepared), rootArtifactId, createdArtifactIds, createdArtifacts, runtimePolicy);
    }

    private void cropRegions(FileParseProcessorContext context, FileParseWorkspaceWriter writer,
            FileParseArtifact source, FileParseImageNormalizer.NormalizedImage normalized, Long rootArtifactId,
            List<Long> createdArtifactIds, List<FileParseArtifact> createdArtifacts, PreprocessRuntimePolicy runtimePolicy) {
        Object configured = context.safeParameters().get("regions");
        if (configured == null) return;
        var plans = preprocessService.frozenPlans(context, source.artifactId(), "page-crops");
        if (plans.isEmpty()) {
            try {
                FileParseRegionPolicy policy = FileParseRegionPolicy.fromParameters(configured,
                        FileParseRegionPolicy.MAXIMUM_REGIONS_CEILING,
                        runtimePolicy.maxImagePixels() * Math.min(runtimePolicy.maxPages(), FileParseRegionPolicy.MAXIMUM_REGIONS_CEILING),
                        properties.getMaxInputBytes(), runtimePolicy.maxImageSourcePixels());
                BufferedImage sourceImage = ImageIO.read(new ByteArrayInputStream(normalized.bytes()));
                var geometries = regionCropper.detectGeometries(new FileParseRegionDetectionCommand(context, source, sourceImage, policy.options()), rootArtifactId, policy);
                plans = new ArrayList<>();
                for (int index = 0; index < geometries.size(); index++) {
                    var plan = preprocessPlan(source, source.pageIndex(), index,
                            "page-crops", FileParseArtifactRole.PREPROCESS_PAGE, FileParseArtifactRelationType.EVIDENCE_OF,
                            List.of(new io.saasforge.fileparsing.core.preprocess.FileParsePreprocessRecipe.Step(
                                    io.saasforge.fileparsing.adapter.preprocess.LocalCropPreprocessOperation.descriptor(),
                                    Map.of("geometry", geometries.get(index).toSummary(), "maxOutputBytes", Math.min(policy.maximumTotalBytes(), 67108864L)))));
                    plans.add(new io.saasforge.fileparsing.core.preprocess.FileParsePreprocessPlan(plan.unitCode(),plan.sourceArtifactId(),
                            plan.inputDigest(),plan.pageIndex(),plan.order(),plan.recipe(),plan.outputRole(),plan.relationType(),policy.maximumTotalBytes()));
                }
            } catch (IOException | IllegalArgumentException exception) {
                throw new FileParseInputRejectedException("FILE_PARSE_REGION_REJECTED", "region detection or crop policy rejected the source page", exception);
            }
        }
        requirePageBudget(createdArtifacts, runtimePolicy, plans.size());
        if (plans.isEmpty()) return;
        for (var prepared : preprocessService.prepare(context, plans)) {
            createdArtifactIds.add(prepared.artifact().artifactId()); createdArtifacts.add(prepared.artifact());
        }
    }

    private static void requirePageBudget(List<FileParseArtifact> artifacts, PreprocessRuntimePolicy policy, int additionalPages) {
        long existing = artifacts.stream().filter(artifact -> artifact.artifactRole() == FileParseArtifactRole.PREPROCESS_PAGE).count();
        if (existing + additionalPages > policy.maxPages()) {
            throw new FileParseInputRejectedException("FILE_PARSE_PAGE_LIMIT_EXCEEDED", "expanded document pages exceed preprocess policy");
        }
    }

    private FileParseArtifact addPageArtifact(
            FileParseProcessorContext context,
            FileParseWorkspaceWriter writer,
            FileParseArtifact inputArtifact,
            StoredFileParseArtifact stored,
            int pageIndex,
            int width,
            int height,
            FileParseArtifactRelationType relationType,
            Map<String, Object> imageQuality
    ) {
        FileParseArtifact artifact = writer.addArtifact(new FileParseArtifactWrite(
                context.tenantId(),
                context.sourceAppId(),
                context.requestId(),
                inputArtifact.inputItemId(),
                context.stageReceiptId(),
                FileParseArtifactRole.PREPROCESS_PAGE,
                stored.fileCode(),
                stored.contentType(),
                stored.sizeBytes(),
                stored.checksumSha256(),
                pageIndex,
                "page-" + (pageIndex + 1),
                width,
                height,
                true,
                true,
                Map.of(
                        "pageIndex", pageIndex,
                        "width", width,
                        "height", height,
                        "contentType", stored.contentType(),
                        "sizeBytes", stored.sizeBytes(),
                        "imageQuality", imageQuality
                ),
                ACTOR_TYPE,
                null,
                actorRef(context)
        ));
        writer.addArtifactRelation(new FileParseArtifactRelationWrite(
                context.tenantId(),
                context.sourceAppId(),
                context.requestId(),
                inputArtifact.artifactId(),
                artifact.artifactId(),
                relationType,
                pageIndex,
                ACTOR_TYPE,
                null,
                actorRef(context)
        ));
        return artifact;
    }

    private FileParseArtifactContent readContent(FileParseProcessorContext context, FileParseArtifact artifact) {
        var proof = context.storageProof() == null ? null
                : new FileParsePreprocessStorageProof.Source(context.storageProof(), artifact.artifactId(), null);
        FileParseArtifactContent content = artifactPort.readContent(ReadFileParseArtifactContentCommand.preprocess(
                context.tenantId(), context.sourceAppId(), context.requestId(), artifact.fileCode(), artifact.artifactRole(),
                FileParsePreprocessStorageProof.INSPECT, inputReadContentTypes(artifact), proof));
        if (content == null) {
            throw new IllegalStateException("file parse artifact content port returned null");
        }
        String contentType = canonicalContentType(content.contentType());
        if (OCTET_STREAM.equals(contentType)) {
            String detectedContentType = canonicalContentType(FileParseZipInspector.detectContentType(content.bytes()));
            if (SUPPORTED_INPUT_CONTENT_TYPES.contains(detectedContentType)) {
                content = new FileParseArtifactContent(
                        content.fileCode(),
                        content.safeFilename(),
                        detectedContentType,
                        content.sizeBytes(),
                        content.checksumSha256(),
                        content.bytes()
                );
                contentType = detectedContentType;
            }
        }
        if (!SUPPORTED_INPUT_CONTENT_TYPES.contains(contentType)) {
            throw new IllegalArgumentException("file parse preprocess input content type is not supported");
        }
        if (!artifact.checksumSha256().equalsIgnoreCase(content.checksumSha256())) {
            throw new IllegalStateException("file parse artifact content checksum conflicts with workspace artifact");
        }
        return content;
    }

    private Set<String> inputReadContentTypes(FileParseArtifact artifact) {
        String contentType = canonicalContentType(artifact.contentType());
        if (!OCTET_STREAM.equals(contentType)) {
            return SUPPORTED_INPUT_CONTENT_TYPES;
        }
        java.util.LinkedHashSet<String> contentTypes = new java.util.LinkedHashSet<>(SUPPORTED_INPUT_CONTENT_TYPES);
        contentTypes.add(OCTET_STREAM);
        return Set.copyOf(contentTypes);
    }

    private List<FileParseArtifact> inputArtifacts(FileParseProcessorContext context) {
        List<FileParseArtifact> artifacts = context.requireWorkspace().artifacts().stream()
                .filter(artifact -> artifact.artifactRole() == FileParseArtifactRole.INPUT)
                .toList();
        if (artifacts.isEmpty()) {
            throw new IllegalStateException("document preprocess v2 requires at least one INPUT artifact");
        }
        return artifacts;
    }

    private Optional<PreparseSummaryPolicy> preparseSummaryPolicy(Map<String, Object> safeParameters) {
        Object aiUseCaseCode = safeParameters.get("preparseSummaryAiUseCaseCode");
        if (aiUseCaseCode == null || aiUseCaseCode.toString().isBlank()) {
            return Optional.empty();
        }
        return Optional.of(new PreparseSummaryPolicy(
                aiUseCaseCode.toString().trim(),
                contextVariables(safeParameters.get("preparseSummaryContextVariables")),
                outputSchema(safeParameters.get("preparseSummaryOutputSchema")),
                preparseSummaryArrayFields(safeParameters.get("preparseSummaryArrayFields"))
        ));
    }

    private Set<String> preparseSummaryArrayFields(Object value) {
        if (value == null) {
            return Set.of();
        }
        if (!(value instanceof Iterable<?> iterable)) {
            throw new IllegalArgumentException("preparseSummaryArrayFields must be a JSON array of field names");
        }
        Set<String> fields = new LinkedHashSet<>();
        for (Object item : iterable) {
            if (!(item instanceof String fieldName) || fieldName.isBlank()) {
                throw new IllegalArgumentException("preparseSummaryArrayFields entries must not be blank");
            }
            fields.add(fieldName.trim());
        }
        return Set.copyOf(fields);
    }

    private Map<String, Object> contextVariables(Object value) {
        if (value == null) {
            return Map.of();
        }
        if (!(value instanceof Map<?, ?> map)) {
            throw new IllegalArgumentException("preparseSummaryContextVariables must be a JSON object");
        }
        Map<String, Object> variables = new LinkedHashMap<>();
        for (Map.Entry<?, ?> entry : map.entrySet()) {
            if (!(entry.getKey() instanceof String key) || key.isBlank()) {
                throw new IllegalArgumentException("preparseSummaryContextVariables keys must not be blank");
            }
            Object variableValue = entry.getValue();
            requireJsonSafe(variableValue, "preparseSummaryContextVariables." + key);
            variables.put(key, variableValue);
        }
        return Map.copyOf(variables);
    }

    private void requireJsonSafe(Object value, String path) {
        if (value == null || value instanceof String || value instanceof Number || value instanceof Boolean) {
            return;
        }
        if (value instanceof Map<?, ?> map) {
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                if (!(entry.getKey() instanceof String key) || key.isBlank()) {
                    throw new IllegalArgumentException(path + " keys must not be blank");
                }
                requireJsonSafe(entry.getValue(), path + "." + key);
            }
            return;
        }
        if (value instanceof Iterable<?> iterable) {
            int index = 0;
            for (Object item : iterable) {
                requireJsonSafe(item, path + "[" + index + "]");
                index++;
            }
            return;
        }
        throw new IllegalArgumentException(path + " must be JSON-safe");
    }

    private JsonNode outputSchema(Object value) {
        if (value == null) {
            throw new IllegalArgumentException("preparseSummaryOutputSchema must not be null");
        }
        JsonNode schema = value instanceof JsonNode node ? node.deepCopy() : objectMapper.valueToTree(value);
        if (!schema.isObject()) {
            throw new IllegalArgumentException("preparseSummaryOutputSchema must be a JSON object");
        }
        return schema;
    }

    private FileParseIssue writeBlockingIssue(
            FileParseProcessorContext context,
            FileParseWorkspaceWriter writer,
            Long artifactId,
            String issueCode,
            String message
    ) {
        return writer.addIssue(new FileParseIssueWrite(
                context.tenantId(),
                context.sourceAppId(),
                context.requestId(),
                context.stageReceiptId(),
                null,
                null,
                artifactId,
                issueCode,
                FileParseIssueSeverity.BLOCKING,
                false,
                safeIssueMessage(issueCode, message),
                null,
                ACTOR_TYPE,
                null,
                actorRef(context)
        ));
    }

    private static byte[] pngBytes(BufferedImage image) throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        if (!ImageIO.write(image, "png", output)) {
            throw new IOException("PNG writer is unavailable");
        }
        return output.toByteArray();
    }

    private FileParseArchiveInspector.Policy zipPolicy(PreprocessRuntimePolicy runtimePolicy) {
        return new FileParseArchiveInspector.Policy(
                runtimePolicy.maxArchiveMembers(),
                runtimePolicy.maxArchiveMemberBytes(),
                runtimePolicy.maxArchiveTotalBytes(),
                runtimePolicy.maxArchiveDepth(),
                runtimePolicy.allowedArchiveMemberContentTypes()
        );
    }

    private FileParsePdfInspector.Policy pdfPolicy(PreprocessRuntimePolicy runtimePolicy) {
        return new FileParsePdfInspector.Policy(runtimePolicy.maxPages());
    }

    private FileParseImageNormalizer.Policy imagePolicy(PreprocessRuntimePolicy runtimePolicy) {
        long maxOutputBytes = properties.getAi().getImageTransferMode() == FileParsingProperties.ImageTransferMode.INLINE
                ? properties.getAi().getMaximumInlineImageBytes()
                : Long.MAX_VALUE;
        return new FileParseImageNormalizer.Policy(
                runtimePolicy.maxImageWidth(),
                runtimePolicy.maxImageHeight(),
                runtimePolicy.maxImagePixels(),
                runtimePolicy.maxImageSourcePixels(),
                maxOutputBytes
        );
    }

    private PreprocessRuntimePolicy runtimePolicy(Map<String, Object> safeParameters) {
        FileParsingProperties.Preprocess preprocess = properties.getPreprocess();
        return new PreprocessRuntimePolicy(
                booleanParameter(safeParameters, "localPdfRenderingEnabled", preprocess.isLocalPdfRenderingEnabled())
                        && preprocess.isLocalPdfRenderingEnabled(),
                (int) cappedPositiveLong(safeParameters, "localPdfRenderDpi", preprocess.getLocalPdfRenderDpi()),
                Duration.ofSeconds(cappedPositiveLong(
                        safeParameters,
                        "localPdfRenderTimeoutSeconds",
                        preprocess.getLocalPdfRenderTimeout().getSeconds()
                )),
                (int) cappedPositiveLong(safeParameters, "maxArchiveMembers", preprocess.getMaxArchiveMembers()),
                cappedPositiveLong(safeParameters, "maxArchiveMemberBytes", preprocess.getMaxArchiveMemberBytes()),
                cappedPositiveLong(safeParameters, "maxArchiveTotalBytes", preprocess.getMaxArchiveTotalBytes()),
                (int) cappedNonNegativeLong(safeParameters, "maxArchiveDepth", preprocess.getMaxArchiveDepth()),
                (int) cappedPositiveLong(safeParameters, "maxImageWidth", preprocess.getMaxImageWidth()),
                (int) cappedPositiveLong(safeParameters, "maxImageHeight", preprocess.getMaxImageHeight()),
                cappedPositiveLong(safeParameters, "maxImagePixels", preprocess.getMaxImagePixels()),
                cappedPositiveLong(safeParameters, "maxImageSourcePixels", preprocess.getMaxImageSourcePixels()),
                allowedArchiveMemberContentTypes(safeParameters, preprocess.getAllowedArchiveMemberContentTypes()),
                (int) cappedPositiveLong(safeParameters, "maximumPages", properties.getMaxPages())
        );
    }

    private PreprocessGroupingPolicy groupingPolicy(Map<String, Object> safeParameters) {
        GroupingMode groupingMode = groupingMode(safeParameters.get("groupingMode"));
        Set<FileParseCheckpointType> checkpointTypes = checkpointTypes(safeParameters.get("checkpointTypes"));
        boolean groupConfirmationRequired = checkpointTypes.contains(FileParseCheckpointType.GROUP_CONFIRMATION);
        if (groupConfirmationRequired && groupingMode == GroupingMode.NONE) {
            throw new IllegalArgumentException("group confirmation requires groupingMode");
        }
        return new PreprocessGroupingPolicy(
                groupingMode,
                optionalText(safeParameters.get("groupType"), "document"),
                groupConfirmationRequired,
                checkpointRejectionStatus(safeParameters.get("checkpointRejectionStatus")),
                cappedPositiveLong(
                        safeParameters,
                        "checkpointDeadlineSeconds",
                        FileParsingProperties.REQUEST_TIMEOUT_CEILING.getSeconds()
                ),
                preparseSummaryPolicy(safeParameters)
        );
    }

    private PreprocessGroupingResult applyGrouping(
            FileParseProcessorContext context,
            FileParseWorkspaceWriter writer,
            List<FileParseArtifact> createdArtifacts,
            PreprocessGroupingPolicy policy
    ) {
        if (policy.groupingMode() == GroupingMode.NONE) {
            return new PreprocessGroupingResult(
                    List.of(),
                    Optional.empty(),
                    preparseSummary(context, createdArtifacts, 0, List.of(), policy.preparseSummaryPolicy())
            );
        }
        Set<String> croppedSourceIds = createdArtifacts.stream()
                .map(FileParseArtifact::safeSummary)
                .map(summary -> summary.get("geometry"))
                .filter(Map.class::isInstance)
                .map(Map.class::cast)
                .map(geometry -> geometry.get("sourceArtifactId"))
                .filter(String.class::isInstance)
                .map(String.class::cast)
                .collect(java.util.stream.Collectors.toSet());
        // A native text companion is evidence for its rendered pages, not another physical page/group.
        Set<Long> renderedInputs = createdArtifacts.stream()
                .filter(artifact -> artifact.artifactRole() == FileParseArtifactRole.PREPROCESS_PAGE)
                .map(FileParseArtifact::inputItemId).filter(Objects::nonNull).collect(java.util.stream.Collectors.toSet());
        List<FileParseArtifact> groupableArtifacts = createdArtifacts.stream()
                .filter(artifact -> !croppedSourceIds.contains(artifact.artifactId().toString()))
                .filter(FileParseArtifact::groupable)
                .filter(artifact -> artifact.artifactRole() != FileParseArtifactRole.NATIVE_TEXT || !renderedInputs.contains(artifact.inputItemId()))
                .filter(artifact -> artifact.artifactRole() == FileParseArtifactRole.PREPROCESS_PAGE
                        || artifact.artifactRole() == FileParseArtifactRole.NATIVE_TEXT)
                .sorted(artifactOrder(context))
                .toList();
        if (groupableArtifacts.isEmpty()) {
            throw new IllegalStateException("file parse preprocess grouping requires groupable artifacts");
        }
        Map<Long, FileParseInputItem> inputItemsById = inputItemsById(context);
        List<PreprocessGroupDraft> drafts = groupDrafts(policy, groupableArtifacts, inputItemsById);
        List<Long> groupIds = new ArrayList<>();
        List<Map<String, Object>> safeGroupSummaries = new ArrayList<>();
        List<PreparseSummaryTarget> preparseTargets = new ArrayList<>();
        FileParseGroupState groupState = policy.groupConfirmationRequired()
                ? FileParseGroupState.DRAFT
                : FileParseGroupState.CONFIRMED;
        for (PreprocessGroupDraft draft : drafts) {
            FileParseGroup group = writer.upsertGroup(new FileParseGroupWrite(
                    context.tenantId(),
                    context.sourceAppId(),
                    context.requestId(),
                    draft.groupCode(),
                    draft.groupType(),
                    draft.groupOrder(),
                    groupState,
                    BigDecimal.ONE,
                    draft.safeSummary(),
                    ACTOR_TYPE,
                    null,
                    actorRef(context)
            ));
            writer.replaceGroupItems(new FileParseGroupItemsWrite(
                    context.tenantId(),
                    context.sourceAppId(),
                    context.requestId(),
                    group.groupId(),
                    groupItems(draft.artifacts()),
                    ACTOR_TYPE,
                    null,
                    actorRef(context)
            ));
            groupIds.add(group.groupId());
            safeGroupSummaries.add(safeGroupSummary(group, draft.artifacts()));
            preparseTargets.add(new PreparseSummaryTarget(group.groupId(), draft.artifacts()));
        }
        Map<String, Object> preparseSummary = preparseSummary(
                context,
                createdArtifacts,
                groupIds.size(),
                preparseTargets,
                policy.preparseSummaryPolicy()
        );
        if (!policy.groupConfirmationRequired()) {
            return new PreprocessGroupingResult(
                    List.copyOf(groupIds),
                    Optional.empty(),
                    preparseSummary
            );
        }
        FileParseCheckpoint checkpoint = writer.openCheckpoint(new FileParseCheckpointWrite(
                context.tenantId(),
                context.sourceAppId(),
                context.requestId(),
                requiredPositiveLong(context.safeInputs().get("asyncJobId"), "asyncJobId"),
                FileParseStageCode.PREPROCESS,
                requiredPositiveInt(context.safeInputs().get("stageOrder"), "stageOrder"),
                requiredPositiveInt(context.safeInputs().get("stageAttempt"), "stageAttempt"),
                FileParseCheckpointType.GROUP_CONFIRMATION,
                checkpointPayload(context, safeGroupSummaries, preparseSummary),
                Map.of(
                        "checkpointType", FileParseCheckpointType.GROUP_CONFIRMATION.name(),
                        "groupCount", groupIds.size(),
                        "checkpointRejectionStatus", policy.checkpointRejectionStatus().name(),
                        "preparseSummary", preparseSummary
                ),
                stageStartedAt(context).plusSeconds(policy.checkpointDeadlineSeconds()),
                ACTOR_TYPE,
                null,
                actorRef(context)
        ));
        return new PreprocessGroupingResult(
                List.copyOf(groupIds),
                Optional.of(checkpoint.checkpointId()),
                preparseSummary
        );
    }

    private static Comparator<FileParseArtifact> artifactOrder(FileParseProcessorContext context) {
        Map<Long, FileParseInputItem> inputItemsById = inputItemsById(context);
        return Comparator
                .comparingInt((FileParseArtifact artifact) -> inputOrder(inputItemsById, artifact.inputItemId()))
                .thenComparing(artifact -> artifact.pageIndex() == null ? Integer.MAX_VALUE : artifact.pageIndex())
                .thenComparing(FileParseArtifact::artifactId);
    }

    private static List<PreprocessGroupDraft> groupDrafts(
            PreprocessGroupingPolicy policy,
            List<FileParseArtifact> artifacts,
            Map<Long, FileParseInputItem> inputItemsById
    ) {
        if (policy.groupingMode() == GroupingMode.PER_REQUEST) {
            List<Long> inputItemIds = artifacts.stream()
                    .map(FileParseArtifact::inputItemId)
                    .distinct()
                    .toList();
            return List.of(new PreprocessGroupDraft(
                    "request-1",
                    policy.groupType(),
                    0,
                    List.copyOf(artifacts),
                    Map.of(
                            "groupingMode", policy.groupingMode().name(),
                            "inputItemCount", inputItemIds.size(),
                            "inputItemIds", inputItemIds.stream().map(String::valueOf).toList(),
                            "artifactCount", artifacts.size(),
                            "artifactIds", artifacts.stream()
                                    .map(artifact -> artifact.artifactId().toString())
                                    .toList()
                    )
            ));
        }
        if (policy.groupingMode() == GroupingMode.PER_PAGE) {
            List<PreprocessGroupDraft> drafts = new ArrayList<>();
            for (int i = 0; i < artifacts.size(); i++) {
                FileParseArtifact artifact = artifacts.get(i);
                drafts.add(new PreprocessGroupDraft(
                        "page-" + (i + 1),
                        policy.groupType(),
                        i,
                        List.of(artifact),
                        Map.of(
                                "groupingMode", policy.groupingMode().name(),
                                "pageIndex", artifact.pageIndex() == null ? i : artifact.pageIndex(),
                                "artifactCount", 1,
                                "artifactIds", List.of(artifact.artifactId().toString())
                        )
                ));
            }
            return List.copyOf(drafts);
        }
        Map<Long, List<FileParseArtifact>> byInputItem = new LinkedHashMap<>();
        for (FileParseArtifact artifact : artifacts) {
            byInputItem.computeIfAbsent(artifact.inputItemId(), ignored -> new ArrayList<>()).add(artifact);
        }
        List<PreprocessGroupDraft> drafts = new ArrayList<>();
        int groupOrder = 0;
        for (Map.Entry<Long, List<FileParseArtifact>> entry : byInputItem.entrySet()) {
            FileParseInputItem inputItem = inputItemsById.get(entry.getKey());
            List<FileParseArtifact> groupArtifacts = List.copyOf(entry.getValue());
            drafts.add(new PreprocessGroupDraft(
                    "input-" + (groupOrder + 1),
                    policy.groupType(),
                    groupOrder,
                    groupArtifacts,
                    Map.of(
                            "groupingMode", policy.groupingMode().name(),
                            "inputItemId", entry.getKey().toString(),
                            "inputFileCode", inputItem == null ? groupArtifacts.getFirst().fileCode() : inputItem.fileCode(),
                            "inputItemOrder", inputItem == null ? groupOrder : inputItem.itemOrder(),
                            "artifactCount", groupArtifacts.size(),
                            "artifactIds", groupArtifacts.stream().map(artifact -> artifact.artifactId().toString()).toList()
                    )
            ));
            groupOrder++;
        }
        return List.copyOf(drafts);
    }

    private static List<FileParseGroupItemsWrite.Item> groupItems(List<FileParseArtifact> artifacts) {
        List<FileParseGroupItemsWrite.Item> items = new ArrayList<>();
        for (int i = 0; i < artifacts.size(); i++) {
            items.add(new FileParseGroupItemsWrite.Item(
                    artifacts.get(i).artifactId(),
                    i,
                    FileParseGroupItemRole.PAGE
            ));
        }
        return List.copyOf(items);
    }

    private static Map<String, Object> safeGroupSummary(FileParseGroup group, List<FileParseArtifact> artifacts) {
        return Map.of(
                "groupId", group.groupId().toString(),
                "groupCode", group.groupCode(),
                "groupType", group.groupType(),
                "groupOrder", group.groupOrder(),
                "artifactCount", artifacts.size(),
                "artifactIds", artifacts.stream().map(artifact -> artifact.artifactId().toString()).toList()
        );
    }

    private JsonNode checkpointPayload(
            FileParseProcessorContext context,
            List<Map<String, Object>> groupSummaries,
            Map<String, Object> preparseSummary
    ) {
        ObjectNode payload = JsonNodeFactory.instance.objectNode();
        payload.put("requestId", context.requestId().toString());
        payload.put("checkpointType", FileParseCheckpointType.GROUP_CONFIRMATION.name());
        payload.set("preparseSummary", objectMapper.valueToTree(preparseSummary));
        var groups = payload.putArray("groups");
        for (Map<String, Object> groupSummary : groupSummaries) {
            ObjectNode group = groups.addObject();
            group.put("groupId", groupSummary.get("groupId").toString());
            group.put("groupCode", groupSummary.get("groupCode").toString());
            group.put("groupType", groupSummary.get("groupType").toString());
            group.put("groupOrder", Integer.parseInt(groupSummary.get("groupOrder").toString()));
            group.put("artifactCount", Integer.parseInt(groupSummary.get("artifactCount").toString()));
            var artifactIds = group.putArray("artifactIds");
            @SuppressWarnings("unchecked")
            List<String> ids = (List<String>) groupSummary.get("artifactIds");
            ids.forEach(artifactIds::add);
        }
        return payload;
    }

    private Map<String, Object> preparseSummary(
            FileParseProcessorContext context,
            List<FileParseArtifact> createdArtifacts,
            int groupCount,
            List<PreparseSummaryTarget> targets,
            Optional<PreparseSummaryPolicy> policy
    ) {
        Map<String, Object> summary = new LinkedHashMap<>();
        int pageCount = (int) createdArtifacts.stream()
                .filter(artifact -> artifact.artifactRole() == FileParseArtifactRole.PREPROCESS_PAGE)
                .count();
        summary.put("inputItemCount", context.requireWorkspace().inputItems().size());
        summary.put("pageCount", pageCount);
        summary.put("preprocessedPageCount", pageCount);
        summary.put("preprocessedArtifactCount", createdArtifacts.size());
        summary.put("groupCount", groupCount);
        summary.put("primaryFilename", optionalText(context.safeInputs().get("inputFilename"), "unknown"));
        summary.put("inputContentType", optionalText(context.safeInputs().get("inputContentType"), "unknown"));
        policy.ifPresent(preparsePolicy -> enrichPreparseSummary(context, targets, preparsePolicy, summary));
        return Map.copyOf(summary);
    }

    private void enrichPreparseSummary(
            FileParseProcessorContext context,
            List<PreparseSummaryTarget> targets,
            PreparseSummaryPolicy policy,
            Map<String, Object> summary
    ) {
        if (targets.isEmpty()) {
            throw new IllegalArgumentException("preparse summary AI requires grouped preprocess artifacts");
        }
        if (preparseSummaryAiService == null || aiExecutionContextResolver == null) {
            throw new IllegalStateException("preparse summary AI service is unavailable");
        }
        SecurityContext securityContext = Objects.requireNonNull(
                aiExecutionContextResolver.resolve(context),
                "AI security context must not be null"
        );
        List<Map<String, Object>> groupSummaries = new ArrayList<>();
        for (PreparseSummaryTarget target : targets) {
            List<FileParseArtifact> orderedArtifacts = target.artifacts().stream()
                    .sorted(artifactOrder(context))
                    .toList();
            JsonNode boundedOutputSchema = FileParseSchemaPagePartition.bind(
                    policy.outputSchema(),
                    orderedArtifacts.size()
            );
            FileParseMultimodalAiResult result = preparseSummaryAiService.execute(new ExecuteFileParseMultimodalAiCommand(
                    securityContext,
                    context.tenantId(),
                    context.sourceAppId(),
                    context.requestId(),
                    target.groupId(),
                    policy.aiUseCaseCode(),
                    policy.contextVariables(),
                    orderedArtifacts,
                    boundedOutputSchema,
                    preparseSummaryIdempotencyKey(context, target, orderedArtifacts, policy),
                    context.storageProof()
            ));
            FileParseSchemaPagePartition.SanitizedOutput sanitized = FileParseSchemaPagePartition.sanitize(
                    result.output(),
                    policy.outputSchema(),
                    orderedArtifacts.size()
            );
            Map<String, Object> extracted = new LinkedHashMap<>(
                    extractedPreparseSummary(sanitized.output(), policy.arrayFields())
            );
            if (sanitized.changed()) {
                extracted.put("preparsePagePartitionStatus", "REQUIRES_REVIEW");
            }
            if (groupSummaries.isEmpty()) {
                summary.putAll(extracted);
                summary.put("preparseAiInvocationId", result.invocationId().toString());
            }
            Map<String, Object> groupSummary = new LinkedHashMap<>(extracted);
            groupSummary.put("groupId", target.groupId().toString());
            groupSummary.put("preparseAiInvocationId", result.invocationId().toString());
            groupSummaries.add(Map.copyOf(groupSummary));
        }
        summary.put("preparseGroups", List.copyOf(groupSummaries));
    }

    private Map<String, Object> extractedPreparseSummary(JsonNode output, Set<String> arrayFields) {
        JsonNode source = output.has("summary") && output.path("summary").isObject()
                ? output.path("summary")
                : output;
        Map<String, Object> values = new LinkedHashMap<>();
        source.properties().forEach(entry -> {
            JsonNode value = entry.getValue();
            if (value == null || value.isNull()) {
                return;
            }
            if (value.isTextual() && !value.asText().isBlank()) {
                values.put(entry.getKey(), value.asText().trim());
                return;
            }
            if (value.isNumber()) {
                values.put(entry.getKey(), value.decimalValue());
                return;
            }
            if (value.isBoolean()) {
                values.put(entry.getKey(), value.booleanValue());
                return;
            }
            if (value.isArray() && arrayFields.contains(entry.getKey())) {
                values.put(entry.getKey(), objectMapper.convertValue(value, Object.class));
            }
        });
        return Map.copyOf(values);
    }

    private String preparseSummaryIdempotencyKey(
            FileParseProcessorContext context,
            PreparseSummaryTarget target,
            List<FileParseArtifact> orderedArtifacts,
            PreparseSummaryPolicy policy
    ) {
        JsonNode digestInput = objectMapper.valueToTree(Map.of(
                "tenantId", context.tenantId().toString(),
                "sourceAppId", context.sourceAppId().toString(),
                "requestId", context.requestId().toString(),
                "groupId", target.groupId().toString(),
                "aiUseCaseCode", policy.aiUseCaseCode(),
                "contextVariables", policy.contextVariables(),
                "outputSchemaDigest", CanonicalJson.sha256Hex(policy.outputSchema()),
                "artifactDigests", orderedArtifacts.stream()
                        .map(artifact -> artifact.artifactId() + ":" + artifact.checksumSha256())
                        .toList()
        ));
        return "file-parse-preparse-summary-ai:"
                + context.tenantId()
                + ":"
                + context.sourceAppId()
                + ":"
                + context.requestId()
                + ":"
                + target.groupId()
                + ":"
                + policy.aiUseCaseCode()
                + ":"
                + CanonicalJson.sha256Hex(digestInput);
    }

    private static Map<Long, FileParseInputItem> inputItemsById(FileParseProcessorContext context) {
        Map<Long, FileParseInputItem> values = new LinkedHashMap<>();
        for (FileParseInputItem inputItem : context.requireWorkspace().inputItems()) {
            values.put(inputItem.inputItemId(), inputItem);
        }
        return Map.copyOf(values);
    }

    private static int inputOrder(Map<Long, FileParseInputItem> inputItemsById, Long inputItemId) {
        FileParseInputItem inputItem = inputItemsById.get(inputItemId);
        return inputItem == null ? Integer.MAX_VALUE : inputItem.itemOrder();
    }

    private static GroupingMode groupingMode(Object value) {
        if (value == null || value.toString().isBlank()) {
            return GroupingMode.NONE;
        }
        return GroupingMode.valueOf(value.toString().trim().toUpperCase(Locale.ROOT));
    }

    private static Set<FileParseCheckpointType> checkpointTypes(Object value) {
        if (value == null) {
            return Set.of();
        }
        if (!(value instanceof Iterable<?> iterable)) {
            throw new IllegalArgumentException("file parse preprocess safeParameters.checkpointTypes must be a collection");
        }
        Set<FileParseCheckpointType> checkpointTypes = new java.util.LinkedHashSet<>();
        for (Object item : iterable) {
            if (item == null || item.toString().isBlank()) {
                throw new IllegalArgumentException("file parse preprocess safeParameters.checkpointTypes must not contain blank");
            }
            checkpointTypes.add(FileParseCheckpointType.valueOf(item.toString().trim().toUpperCase(Locale.ROOT)));
        }
        return Set.copyOf(checkpointTypes);
    }

    private static FileParseRequestStatus checkpointRejectionStatus(Object value) {
        if (value == null || value.toString().isBlank()) {
            return FileParseRequestStatus.CANCELLED;
        }
        FileParseRequestStatus status = FileParseRequestStatus.valueOf(value.toString().trim().toUpperCase(Locale.ROOT));
        if (status != FileParseRequestStatus.CANCELLED && status != FileParseRequestStatus.FAILED) {
            throw new IllegalArgumentException("checkpointRejectionStatus must be CANCELLED or FAILED");
        }
        return status;
    }

    private static String optionalText(Object value, String fallback) {
        if (value == null || value.toString().isBlank()) {
            return fallback;
        }
        return value.toString().trim();
    }

    private static Long requiredPositiveLong(Object value, String fieldName) {
        long parsed = longParameter(value, fieldName);
        if (parsed < 1L) {
            throw new IllegalArgumentException(fieldName + " must be positive");
        }
        return parsed;
    }

    private static int requiredPositiveInt(Object value, String fieldName) {
        long parsed = requiredPositiveLong(value, fieldName);
        if (parsed > Integer.MAX_VALUE) {
            throw new IllegalArgumentException(fieldName + " is too large");
        }
        return (int) parsed;
    }

    private static Instant stageStartedAt(FileParseProcessorContext context) {
        Object value = context.safeInputs().get("stageStartedAt");
        if (value == null || value.toString().isBlank()) {
            return Instant.now();
        }
        return Instant.parse(value.toString());
    }

    private static boolean booleanParameter(Map<String, Object> safeParameters, String key, boolean fallback) {
        Object value = safeParameters.get(key);
        if (value == null) {
            return fallback;
        }
        if (value instanceof Boolean bool) {
            return bool;
        }
        if (value instanceof String text && !text.isBlank()) {
            return Boolean.parseBoolean(text);
        }
        throw new IllegalArgumentException("file parse preprocess safeParameters." + key + " must be a boolean");
    }

    private static long cappedPositiveLong(Map<String, Object> safeParameters, String key, long fallback) {
        Object value = safeParameters.get(key);
        if (value == null) {
            return fallback;
        }
        long parsed = longParameter(value, key);
        if (parsed < 1L) {
            throw new IllegalArgumentException("file parse preprocess safeParameters." + key + " must be positive");
        }
        return Math.min(parsed, fallback);
    }

    private static long cappedNonNegativeLong(Map<String, Object> safeParameters, String key, long fallback) {
        Object value = safeParameters.get(key);
        if (value == null) {
            return fallback;
        }
        long parsed = longParameter(value, key);
        if (parsed < 0L) {
            throw new IllegalArgumentException("file parse preprocess safeParameters." + key + " must not be negative");
        }
        return Math.min(parsed, fallback);
    }

    private static long longParameter(Object value, String key) {
        if (value instanceof Number number) {
            return number.longValue();
        }
        if (value instanceof String text && !text.isBlank()) {
            return Long.parseLong(text);
        }
        throw new IllegalArgumentException("file parse preprocess safeParameters." + key + " must be numeric");
    }

    private static Set<String> allowedArchiveMemberContentTypes(
            Map<String, Object> safeParameters,
            Set<String> fallback
    ) {
        return io.saasforge.fileparsing.adapter.preprocess.FileParseArchivePolicies.allowedTypes(safeParameters.get("allowedArchiveMemberContentTypes"),fallback);
    }

    private static String artifactIdempotencyKey(
            FileParseProcessorContext context,
            FileParseArtifact inputArtifact,
            FileParseArtifactRole role,
            int order,
            String digest
    ) {
        return "file-parse-preprocess-v2:"
                + context.tenantId()
                + ":"
                + context.sourceAppId()
                + ":"
                + context.requestId()
                + ":"
                + (context.stageReceiptId() == null ? "no-receipt" : context.stageReceiptId())
                + ":"
                + inputArtifact.artifactId()
                + ":"
                + role.name()
                + ":"
                + order
                + ":"
                + digest;
    }

    private static String actorRef(FileParseProcessorContext context) {
        return "file-parse-preprocess-v2:"
                + context.requestId()
                + ":"
                + (context.stageReceiptId() == null ? "no-receipt" : context.stageReceiptId());
    }

    private static String safeIssueMessage(String issueCode, String message) {
        String safeMessage = message == null || message.isBlank()
                ? "file parse preprocess rejected the input"
                : message;
        return issueCode + ": " + safeMessage;
    }

    private static void removeTransientFields(Map<String, Object> output) {
        output.remove("inputHeaderBase64");
        output.remove("inputFileUrl");
        output.remove("inputUrlExpiresAt");
        output.remove("preprocessedFileUrl");
        output.remove("preprocessedUrlExpiresAt");
        output.remove("fileUrl");
    }

    private static String canonicalContentType(String value) {
        return io.saasforge.fileparsing.adapter.preprocess.FileParseArchivePolicies.canonicalContentType(value);
    }

    private static JsonNode safeParameterSchema() {
        ObjectNode schema = JsonNodeFactory.instance.objectNode();
        schema.put("type", "object");
        schema.put("additionalProperties", false);
        ObjectNode propertiesNode = schema.putObject("properties");
        propertiesNode.putObject("pdfRecovery").put("type", "object");
        ObjectNode invocationMode = propertiesNode.putObject("invocationMode");
        invocationMode.put("type", "string");
        invocationMode.putArray("enum").add("SYNC").add("ASYNC");
        propertiesNode.putObject("maximumPages")
                .put("type", "integer")
                .put("minimum", 1)
                .put("maximum", FileParsingProperties.MAX_PAGES_CEILING);
        propertiesNode.putObject("maximumArtifacts")
                .put("type", "integer")
                .put("minimum", 1)
                .put("maximum", REMOTE_MAXIMUM_ARTIFACTS_CEILING);
        propertiesNode.putObject("maximumBytes")
                .put("type", "integer")
                .put("minimum", 1)
                .put("maximum", FileParsingProperties.MAX_INPUT_BYTES_CEILING);
        propertiesNode.putObject("timeoutSeconds")
                .put("type", "integer")
                .put("minimum", 1)
                .put("maximum", REMOTE_TIMEOUT_SECONDS_CEILING);
        ObjectNode remoteOutputArtifactRoles = propertiesNode.putObject("remoteOutputArtifactRoles");
        remoteOutputArtifactRoles.put("type", "array");
        remoteOutputArtifactRoles.put("minItems", 1);
        remoteOutputArtifactRoles.put("maxItems", 3);
        remoteOutputArtifactRoles.put("uniqueItems", true);
        ObjectNode remoteOutputArtifactRole = remoteOutputArtifactRoles.putObject("items");
        remoteOutputArtifactRole.put("type", "string");
        remoteOutputArtifactRole.putArray("enum")
                .add(FileParseArtifactRole.ARCHIVE_MEMBER.name())
                .add(FileParseArtifactRole.PREPROCESS_PAGE.name())
                .add(FileParseArtifactRole.NATIVE_TEXT.name());
        propertiesNode.putObject("localPdfRenderingEnabled").put("type", "boolean");
        propertiesNode.putObject("localPdfRenderDpi")
                .put("type", "integer")
                .put("minimum", 1)
                .put("maximum", FileParsingProperties.PREPROCESS_LOCAL_PDF_RENDER_DPI_CEILING);
        propertiesNode.putObject("localPdfRenderTimeoutSeconds")
                .put("type", "integer")
                .put("minimum", 1)
                .put("maximum", FileParsingProperties.PREPROCESS_LOCAL_PDF_RENDER_TIMEOUT_CEILING.getSeconds());
        propertiesNode.putObject("maxArchiveMembers")
                .put("type", "integer")
                .put("minimum", 1)
                .put("maximum", FileParsingProperties.PREPROCESS_MAX_ARCHIVE_MEMBERS_CEILING);
        propertiesNode.putObject("maxArchiveMemberBytes")
                .put("type", "integer")
                .put("minimum", 1)
                .put("maximum", FileParsingProperties.MAX_INPUT_BYTES_CEILING);
        propertiesNode.putObject("maxArchiveTotalBytes")
                .put("type", "integer")
                .put("minimum", 1)
                .put("maximum", FileParsingProperties.MAX_INPUT_BYTES_CEILING);
        propertiesNode.putObject("maxArchiveDepth")
                .put("type", "integer")
                .put("minimum", 0)
                .put("maximum", FileParsingProperties.PREPROCESS_MAX_ARCHIVE_DEPTH_CEILING);
        propertiesNode.putObject("maxImageWidth")
                .put("type", "integer")
                .put("minimum", 1)
                .put("maximum", FileParsingProperties.PREPROCESS_MAX_IMAGE_DIMENSION_CEILING);
        propertiesNode.putObject("maxImageHeight")
                .put("type", "integer")
                .put("minimum", 1)
                .put("maximum", FileParsingProperties.PREPROCESS_MAX_IMAGE_DIMENSION_CEILING);
        propertiesNode.putObject("maxImagePixels")
                .put("type", "integer")
                .put("minimum", 1)
                .put("maximum", FileParsingProperties.MAX_PIXELS_PER_PAGE_CEILING);
        propertiesNode.putObject("maxImageSourcePixels")
                .put("type", "integer")
                .put("minimum", 1)
                .put("maximum", FileParsingProperties.PREPROCESS_MAX_IMAGE_SOURCE_PIXELS_CEILING);
        ObjectNode enhancement = propertiesNode.putObject("imageEnhancement");
        enhancement.put("type", "object").put("additionalProperties", false);
        ObjectNode enhancementProperties = enhancement.putObject("properties");
        enhancementProperties.putObject("denoise").put("type", "boolean");
        enhancementProperties.putObject("contrast").put("type", "number").put("minimum", 0.5).put("maximum", 2);
        enhancementProperties.putObject("sharpen").put("type", "number").put("minimum", 0).put("maximum", 1);
        propertiesNode.putObject("imageQualityPolicy").put("type", "string").putArray("enum").add("REPORT").add("REJECT");
        for (String threshold : Set.of("imageMinimumContrast", "imageMinimumBrightness", "imageMaximumBlurScore")) {
            propertiesNode.putObject(threshold).put("type", "number").put("minimum", 0).put("maximum", 1);
        }
        ObjectNode regions = propertiesNode.putObject("regions");
        regions.put("type", "object").put("additionalProperties", false);
        regions.putArray("required").add("detectorCode");
        ObjectNode regionProperties = regions.putObject("properties");
        regionProperties.putObject("detectorCode").put("type", "string").put("minLength", 1).put("maxLength", 128);
        regionProperties.putObject("options").put("type", "object").put("additionalProperties", true);
        regionProperties.putObject("emptyResultPolicy").put("type", "string").putArray("enum").add("REJECT").add("KEEP_PAGE");
        regionProperties.putObject("overlapPolicy").put("type", "string").putArray("enum").add("REJECT").add("ALLOW");
        regionProperties.putObject("maximumRegions").put("type", "integer").put("minimum", 1)
                .put("maximum", FileParseRegionPolicy.MAXIMUM_REGIONS_CEILING);
        regionProperties.putObject("maximumTotalPixels").put("type", "integer").put("minimum", 1);
        regionProperties.putObject("maximumTotalBytes").put("type", "integer").put("minimum", 1)
                .put("maximum", FileParsingProperties.MAX_INPUT_BYTES_CEILING);
        ObjectNode groupingMode = propertiesNode.putObject("groupingMode");
        groupingMode.put("type", "string");
        groupingMode.putArray("enum").add("NONE").add("PER_INPUT").add("PER_REQUEST").add("PER_PAGE");
        propertiesNode.putObject("groupType")
                .put("type", "string")
                .put("minLength", 1)
                .put("maxLength", 64);
        ObjectNode checkpointTypes = propertiesNode.putObject("checkpointTypes");
        checkpointTypes.put("type", "array");
        checkpointTypes.put("minItems", 1);
        checkpointTypes.put("maxItems", 1);
        checkpointTypes.put("uniqueItems", true);
        checkpointTypes.putObject("items")
                .put("type", "string")
                .putArray("enum")
                .add(FileParseCheckpointType.GROUP_CONFIRMATION.name());
        ObjectNode checkpointRejectionStatus = propertiesNode.putObject("checkpointRejectionStatus");
        checkpointRejectionStatus.put("type", "string");
        checkpointRejectionStatus.putArray("enum")
                .add(FileParseRequestStatus.CANCELLED.name())
                .add(FileParseRequestStatus.FAILED.name());
        propertiesNode.putObject("checkpointDeadlineSeconds")
                .put("type", "integer")
                .put("minimum", 1)
                .put("maximum", FileParsingProperties.REQUEST_TIMEOUT_CEILING.getSeconds());
        propertiesNode.putObject("preparseSummaryAiUseCaseCode")
                .put("type", "string")
                .put("minLength", 1)
                .put("maxLength", 128);
        propertiesNode.putObject("preparseSummaryContextVariables")
                .put("type", "object")
                .put("additionalProperties", true);
        propertiesNode.putObject("preparseSummaryOutputSchema")
                .put("type", "object")
                .put("additionalProperties", true);
        ObjectNode preparseSummaryArrayFields = propertiesNode.putObject("preparseSummaryArrayFields");
        preparseSummaryArrayFields.put("type", "array");
        preparseSummaryArrayFields.put("minItems", 1);
        preparseSummaryArrayFields.put("uniqueItems", true);
        preparseSummaryArrayFields.putObject("items")
                .put("type", "string")
                .put("minLength", 1)
                .put("maxLength", 128);
        ObjectNode contentTypes = propertiesNode.putObject("allowedArchiveMemberContentTypes");
        contentTypes.put("type", "array");
        contentTypes.putObject("items").put("type", "string");
        return schema;
    }

    private record PreprocessRuntimePolicy(
            boolean localPdfRenderingEnabled,
            int localPdfRenderDpi,
            Duration localPdfRenderTimeout,
            int maxArchiveMembers,
            long maxArchiveMemberBytes,
            long maxArchiveTotalBytes,
            int maxArchiveDepth,
            int maxImageWidth,
            int maxImageHeight,
            long maxImagePixels,
            long maxImageSourcePixels,
            Set<String> allowedArchiveMemberContentTypes,
            int maxPages
    ) {
    }

    private record PdfPreprocessResult(int pageCount, int nativeTextCount) {
    }

    private enum GroupingMode {
        NONE,
        PER_INPUT,
        PER_REQUEST,
        PER_PAGE
    }

    private record PreprocessGroupingPolicy(
            GroupingMode groupingMode,
            String groupType,
            boolean groupConfirmationRequired,
            FileParseRequestStatus checkpointRejectionStatus,
            long checkpointDeadlineSeconds,
            Optional<PreparseSummaryPolicy> preparseSummaryPolicy
    ) {
        private PreprocessGroupingPolicy {
            preparseSummaryPolicy = preparseSummaryPolicy == null ? Optional.empty() : preparseSummaryPolicy;
        }
    }

    private record PreparseSummaryPolicy(
            String aiUseCaseCode,
            Map<String, Object> contextVariables,
            JsonNode outputSchema,
            Set<String> arrayFields
    ) {

        private PreparseSummaryPolicy {
            if (aiUseCaseCode == null || aiUseCaseCode.isBlank()) {
                throw new IllegalArgumentException("preparseSummaryAiUseCaseCode must not be blank");
            }
            aiUseCaseCode = aiUseCaseCode.trim();
            contextVariables = contextVariables == null ? Map.of() : Map.copyOf(contextVariables);
            outputSchema = Objects.requireNonNull(outputSchema, "preparseSummaryOutputSchema must not be null")
                    .deepCopy();
            arrayFields = arrayFields == null ? Set.of() : Set.copyOf(arrayFields);
        }

        @Override
        public JsonNode outputSchema() {
            return outputSchema.deepCopy();
        }
    }

    private record PreparseSummaryTarget(
            Long groupId,
            List<FileParseArtifact> artifacts
    ) {

        private PreparseSummaryTarget {
            if (groupId == null || groupId < 1) {
                throw new IllegalArgumentException("groupId must be positive");
            }
            artifacts = artifacts == null ? List.of() : List.copyOf(artifacts);
            if (artifacts.isEmpty()) {
                throw new IllegalArgumentException("preparse summary target artifacts must not be empty");
            }
        }
    }

    private record PreprocessGroupDraft(
            String groupCode,
            String groupType,
            int groupOrder,
            List<FileParseArtifact> artifacts,
            Map<String, Object> safeSummary
    ) {

        private PreprocessGroupDraft {
            artifacts = List.copyOf(artifacts);
            safeSummary = Map.copyOf(safeSummary);
        }
    }

    private record PreprocessGroupingResult(
            List<Long> createdGroupIds,
            Optional<Long> checkpointId,
            Map<String, Object> preparseSummary
    ) {

        private PreprocessGroupingResult {
            createdGroupIds = List.copyOf(createdGroupIds);
            checkpointId = checkpointId == null ? Optional.empty() : checkpointId;
            preparseSummary = preparseSummary == null ? Map.of() : Map.copyOf(preparseSummary);
        }
    }
}
