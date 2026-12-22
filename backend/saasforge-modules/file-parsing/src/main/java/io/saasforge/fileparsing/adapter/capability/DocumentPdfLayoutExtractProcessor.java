package io.saasforge.fileparsing.adapter.capability;

import io.saasforge.common.id.InternalIdStrings;
import io.saasforge.fileparsing.config.FileParsingProperties;
import io.saasforge.fileparsing.core.layout.FileParseLayoutContentPolicy;
import io.saasforge.fileparsing.core.layout.FileParsePdfLayoutEvidence;
import io.saasforge.fileparsing.core.layout.LayoutFieldExtractionEngine;
import io.saasforge.fileparsing.core.quality.FileParseContentFailureException;
import io.saasforge.fileparsing.core.quality.FileParseContentFailureReason;
import io.saasforge.fileparsing.core.quality.FileParseContentProblem;
import io.saasforge.fileparsing.core.stage.FileParseArtifactRelationWrite;
import io.saasforge.fileparsing.core.stage.FileParseArtifactWrite;
import io.saasforge.fileparsing.core.stage.FileParseExecutionTarget;
import io.saasforge.fileparsing.core.stage.FileParseProcessorContext;
import io.saasforge.fileparsing.core.stage.FileParseProcessorDescriptor;
import io.saasforge.fileparsing.core.stage.FileParseProcessorResult;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.stage.FileParseStageExecutionException;
import io.saasforge.fileparsing.core.workspace.FileParseArtifact;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRelationType;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;
import io.saasforge.fileparsing.core.workspace.FileParseGroup;
import io.saasforge.fileparsing.core.workspace.FileParseGroupItem;
import io.saasforge.fileparsing.core.workspace.FileParseGroupItemRole;
import io.saasforge.fileparsing.core.workspace.FileParseGroupState;
import io.saasforge.fileparsing.port.FileParseArtifactPort;
import io.saasforge.fileparsing.port.FileParseStageProcessor;
import io.saasforge.fileparsing.port.FileParseWorkloadGuard;
import io.saasforge.fileparsing.port.ReadFileParseArtifactContentCommand;
import io.saasforge.fileparsing.port.StoreFileParseArtifactCommand;
import io.saasforge.ocr.domain.OcrLayout;
import io.saasforge.pdf.adapter.pdf.PdfBoxPageLayout;
import org.apache.pdfbox.Loader;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/** Projects actual native PDF text into the shared spatial layout engine, with separate PDF evidence. */
public final class DocumentPdfLayoutExtractProcessor implements FileParseStageProcessor {
    private static final String CODE = "document.pdf-layout-extract";
    private static final String PDF = "application/pdf";
    private static final String JSON = "application/json";
    private static final String INVALID_SOURCE = "FILE_PARSE_PDF_LAYOUT_SOURCE_INVALID";
    private static final long MAX_OUTPUT_BYTES = 20L * 1024 * 1024;

    private final FileParseArtifactPort files;
    private final LayoutFieldExtractionEngine engine;
    private final ObjectMapper mapper;
    private final FileParseWorkloadGuard workload;

    public DocumentPdfLayoutExtractProcessor(FileParseArtifactPort files, LayoutFieldExtractionEngine engine,
            ObjectMapper mapper, FileParseWorkloadGuard workload) {
        this.files = Objects.requireNonNull(files);
        this.engine = Objects.requireNonNull(engine);
        this.mapper = Objects.requireNonNull(mapper);
        this.workload = Objects.requireNonNull(workload);
    }

    @Override
    public FileParseProcessorDescriptor descriptor() {
        var schema = mapper.createObjectNode().put("type", "object").put("additionalProperties", false);
        var rules = schema.putObject("properties").putObject("layoutRules").put("type", "object");
        rules.putObject("properties").putObject("version").put("const", "v2");
        rules.putArray("required").add("version");
        schema.putArray("required").add("layoutRules");
        return FileParseProcessorDescriptor.builder(CODE, "1", FileParseStageCode.EXTRACT)
                .supportedTargets(Set.of(FileParseExecutionTarget.IN_PROCESS))
                .inputRoles(Set.of(FileParseArtifactRole.PREPROCESS_PAGE))
                .outputRoles(Set.of(FileParseArtifactRole.EVIDENCE, FileParseArtifactRole.EXTRACTED_JSON))
                .contentFailures(Set.of(FileParseContentFailureReason.FIELD_MISSING))
                .safeParameters(schema).build();
    }

    @Override public long maximumInputBytes() { return FileParsingProperties.MAX_INPUT_BYTES_CEILING; }
    @Override public long maximumOutputBytes() { return MAX_OUTPUT_BYTES; }

    @Override
    public FileParseProcessorResult execute(FileParseProcessorContext context) {
        if (context.stageCode() != FileParseStageCode.EXTRACT || context.stageReceiptId() == null)
            throw invalid(INVALID_SOURCE);
        JsonNode rules = mapper.valueToTree(context.safeParameters().get("layoutRules"));
        LayoutFieldExtractionEngine.validateRules(rules);

        var groups = pageGroups(context);
        var evidence = context.requireWorkspace().sourceEvidenceArtifacts().stream()
                .collect(Collectors.toMap(FileParseArtifact::artifactId, Function.identity()));
        var documents = new LinkedHashMap<FileParseArtifact, List<FileParseArtifact>>();
        groups.values().stream().flatMap(List::stream).distinct().forEach(page ->
                documents.computeIfAbsent(pdfSource(context, page, evidence), ignored -> new ArrayList<>()).add(page));

        var publication = new Publication(context);
        var projections = new LinkedHashMap<Long, ProjectedPage>();
        var empty = new ArrayList<ProjectedPage>();
        for (var document : documents.entrySet()) {
            try (var permit = workload.acquirePdfRenderPermit();
                 var pdf = Loader.loadPDF(readPdf(context, document.getKey()))) {
                if (pdf.isEncrypted() && !pdf.getCurrentAccessPermission().canExtractContent())
                    throw invalid("FILE_PARSE_PDF_LAYOUT_TEXT_ACCESS_DENIED");
                for (var page : document.getValue()) {
                    if (page.pageIndex() >= pdf.getNumberOfPages()) throw invalid(INVALID_SOURCE);
                    var projected = project(publication, document.getKey(), page,
                            PdfBoxPageLayout.extract(pdf, page.pageIndex()), rules);
                    projections.put(page.artifactId(), projected);
                    if (projected.candidate() == null) empty.add(projected);
                }
            } catch (PdfBoxPageLayout.TextClipUnsupportedException e) {
                throw new FileParseStageExecutionException("FILE_PARSE_PDF_LAYOUT_TEXT_CLIP_UNSUPPORTED", false, e);
            } catch (IOException e) {
                throw new FileParseStageExecutionException("FILE_PARSE_PDF_LAYOUT_READ_FAILED", false, e);
            }
        }
        if (!empty.isEmpty()) {
            throw new FileParseContentFailureException("FILE_PARSE_PDF_LAYOUT_EMPTY_PAGE", List.of(
                    new FileParseContentProblem(FileParseContentFailureReason.FIELD_MISSING, "PDF_NATIVE_TEXT_MISSING", "/fields")),
                    empty.stream().map(page -> page.source().artifactId()).toList(),
                    empty.stream().map(page -> page.evidence().artifactId()).toList());
        }

        Map<String, Object> output = new LinkedHashMap<>(context.safeInputs());
        output.remove("extractedCandidate");
        output.remove(FileParseCandidateGroupPayloads.EXTRACTED);
        List<FileParseCandidateGroupPayloads.GroupCandidate> grouped = new ArrayList<>();
        for (var group : groups.entrySet()) {
            var pages = group.getValue().stream().map(page -> projections.get(page.artifactId())).toList();
            JsonNode candidate = pages.size() == 1 ? pages.getFirst().candidate()
                    : mapper.valueToTree(Map.of("pages", pages.stream().map(ProjectedPage::candidate).toList()));
            Map<String, Object> summary = group.getKey() == null ? Map.of("pageCount", pages.size())
                    : Map.of("pageCount", pages.size(), "groupId", group.getKey().toString());
            var extracted = publication.store(FileParseArtifactRole.EXTRACTED_JSON, null, candidate, summary,
                    group.getKey() == null ? "ungrouped" : group.getKey().toString());
            for (int order = 0; order < pages.size(); order++) {
                publication.relate(pages.get(order).evidence(), extracted, order);
            }
            if (group.getKey() == null) output.put("extractedCandidate", candidate);
            else grouped.add(new FileParseCandidateGroupPayloads.GroupCandidate(group.getKey(), candidate));
        }
        if (!grouped.isEmpty()) output.put(FileParseCandidateGroupPayloads.EXTRACTED, FileParseCandidateGroupPayloads.write(grouped));
        output.put("extractedArtifactRole", FileParseArtifactRole.EXTRACTED_JSON.name());
        return FileParseProcessorResult.success(output).withCreatedArtifactIds(publication.created);
    }

    private static Map<Long, List<FileParseArtifact>> pageGroups(FileParseProcessorContext context) {
        var workspace = context.requireWorkspace();
        var pages = workspace.artifacts().stream().filter(a -> a.artifactRole() == FileParseArtifactRole.PREPROCESS_PAGE)
                .collect(Collectors.toMap(FileParseArtifact::artifactId, Function.identity()));
        if (pages.isEmpty()) throw invalid(INVALID_SOURCE);
        Map<Long, List<FileParseArtifact>> groups = new LinkedHashMap<>();
        if (workspace.groups().isEmpty()) {
            groups.put(null, pages.values().stream().sorted(Comparator.comparing(FileParseArtifact::inputItemId,
                            Comparator.nullsLast(Comparator.naturalOrder()))
                    .thenComparing(FileParseArtifact::pageIndex, Comparator.nullsLast(Comparator.naturalOrder()))
                    .thenComparing(FileParseArtifact::artifactId)).toList());
        } else {
            for (var group : workspace.groups().stream().sorted(Comparator.comparingInt(FileParseGroup::groupOrder)
                    .thenComparing(FileParseGroup::groupId)).toList()) {
                if (group.state() != FileParseGroupState.CONFIRMED
                        || !sameScope(context, group.tenantId(), group.sourceAppId(), group.requestId()))
                    throw invalid(INVALID_SOURCE);
                var members = workspace.groupItems().stream().filter(item -> item.groupId().equals(group.groupId()))
                        .sorted(Comparator.comparingInt(FileParseGroupItem::itemOrder)).map(item -> {
                            var page = pages.get(workspace.inputArtifactId(item.artifactId()));
                            if (item.roleInGroup() != FileParseGroupItemRole.PAGE || page == null
                                    || !sameScope(context, item.tenantId(), item.sourceAppId(), item.requestId()))
                                throw invalid(INVALID_SOURCE);
                            return page;
                        }).toList();
                if (members.isEmpty()) throw invalid(INVALID_SOURCE);
                groups.put(group.groupId(), members);
            }
        }
        return groups;
    }

    private FileParseArtifact pdfSource(FileParseProcessorContext context, FileParseArtifact page,
            Map<Long, FileParseArtifact> sources) {
        JsonNode summary = mapper.valueToTree(page.safeSummary());
        JsonNode binding = summary.path("preprocessBinding");
        JsonNode index = summary.path("pdfPageIndex");
        if (!sameScope(context, page.tenantId(), page.sourceAppId(), page.requestId()) || page.pageIndex() == null
                || page.width() == null || page.height() == null || summary.has("geometry")
                || !index.isIntegralNumber() || !index.canConvertToInt() || index.intValue() != page.pageIndex()
                || !binding.path("sourceArtifactId").isString()
                || !page.checksumSha256().equals(binding.path("outputDigest").asText()))
            throw invalid(INVALID_SOURCE);
        Long sourceId = InternalIdStrings.requirePositive(binding.path("sourceArtifactId").asText());
        var pdf = sources.get(sourceId);
        if (pdf == null || !sameScope(context, pdf.tenantId(), pdf.sourceAppId(), pdf.requestId())
                || !Set.of(FileParseArtifactRole.INPUT, FileParseArtifactRole.ARCHIVE_MEMBER).contains(pdf.artifactRole())
                || !PDF.equals(pdf.contentType()) || !Objects.equals(pdf.inputItemId(), page.inputItemId())
                || !pdf.checksumSha256().equals(binding.path("inputDigest").asText())
                || pdf.sizeBytes() < 1 || pdf.sizeBytes() > maximumInputBytes()) throw invalid(INVALID_SOURCE);
        return pdf;
    }

    private byte[] readPdf(FileParseProcessorContext context, FileParseArtifact pdf) {
        var content = files.readContent(new ReadFileParseArtifactContentCommand(context.tenantId(), context.sourceAppId(),
                context.requestId(), pdf.fileCode(), pdf.artifactRole(), "PDF_NATIVE_LAYOUT", Set.of(PDF)));
        if (content == null || !pdf.fileCode().equals(content.fileCode()) || !PDF.equals(content.contentType())
                || pdf.sizeBytes() != content.sizeBytes()) throw invalid(INVALID_SOURCE);
        byte[] bytes = content.bytes();
        if (bytes.length != pdf.sizeBytes() || !pdf.checksumSha256().equals(FileParseContentDigests.sha256Hex(bytes)))
            throw invalid(INVALID_SOURCE);
        return bytes;
    }

    private ProjectedPage project(Publication publication, FileParseArtifact pdf, FileParseArtifact page,
            PdfBoxPageLayout.Page nativePage, JsonNode rules) {
        String pageId = "pdf-page-" + page.artifactId();
        ObjectNode body = mapper.createObjectNode().put("schema", FileParsePdfLayoutEvidence.SCHEMA).put("pageIndex", page.pageIndex())
                .put("sourceArtifactId", page.artifactId().toString()).put("pdfArtifactId", pdf.artifactId().toString())
                .put("pdfChecksumSha256", pdf.checksumSha256()).put("pageId", pageId)
                .put("coordinateSpace", "DISPLAYED_CROP_BOX")
                .put("width", page.width()).put("height", page.height());
        var rawBlocks = body.putArray("blocks");
        List<OcrLayout.Block> blocks = new ArrayList<>();
        for (var block : nativePage.blocks()) {
            int order = blocks.size();
            var points = List.of(new OcrLayout.Point(block.left(), block.top()), new OcrLayout.Point(block.right(), block.top()),
                    new OcrLayout.Point(block.right(), block.bottom()), new OcrLayout.Point(block.left(), block.bottom()));
            var pixels = points.stream().map(point -> new OcrLayout.Point(point.x() * page.width(), point.y() * page.height())).toList();
            var region = new OcrLayout.Region(OcrLayout.Frame.INPUT_IMAGE, pixels, points);
            var entry = new OcrLayout.Block("text-" + order, OcrLayout.BlockKind.TEXT, block.text(), null, region, order, "/blocks/" + order);
            rawBlocks.add(mapper.valueToTree(entry));
            blocks.add(entry);
        }
        var refs = Map.of("sourceArtifactId", page.artifactId().toString(), "pdfArtifactId", pdf.artifactId().toString());
        var summary = new LinkedHashMap<String, Object>(refs);
        summary.put("schema", FileParsePdfLayoutEvidence.SCHEMA);
        var evidence = publication.store(FileParseArtifactRole.EVIDENCE, page, body, summary, page.artifactId().toString());
        publication.relate(pdf, evidence, 0);
        publication.relate(page, evidence, 1);
        if (blocks.isEmpty()) return new ProjectedPage(page, evidence, null);

        var layout = new OcrLayout(1, "pdf-native", List.of(new OcrLayout.Page(pageId, page.width(), page.height(), null,
                blocks, List.of(), List.of())));
        var result = engine.extract(layout, rules);
        if (result.issues().stream().anyMatch(LayoutFieldExtractionEngine.Issue::blocking)) {
            throw invalid("FILE_PARSE_PDF_LAYOUT_" + FileParseLayoutContentPolicy.primaryIssue(result.issues()).code());
        }
        ObjectNode candidate = mapper.createObjectNode();
        candidate.set("fields", mapper.valueToTree(result.fields()));
        var fieldEvidence = candidate.putArray("fieldEvidence");
        for (var field : result.evidence()) {
            ObjectNode entry = mapper.valueToTree(field);
            entry.put("sourceArtifactId", refs.get("sourceArtifactId"))
                    .put("pdfArtifactId", refs.get("pdfArtifactId"))
                    .put("layoutEvidenceArtifactId", evidence.artifactId().toString());
            fieldEvidence.add(entry);
        }
        candidate.putObject("pdfSource").put("sourceArtifactId", refs.get("sourceArtifactId"))
                .put("pdfArtifactId", refs.get("pdfArtifactId")).put("pageIndex", page.pageIndex())
                .put("evidenceArtifactId", evidence.artifactId().toString());
        return new ProjectedPage(page, evidence, candidate);
    }

    private static boolean sameScope(FileParseProcessorContext context, Long tenant, Long app, Long request) {
        return context.tenantId().equals(tenant) && context.sourceAppId().equals(app) && context.requestId().equals(request);
    }

    private static FileParseStageExecutionException invalid(String code) {
        return new FileParseStageExecutionException(code, false);
    }

    private record ProjectedPage(FileParseArtifact source, FileParseArtifact evidence, JsonNode candidate) { }

    private final class Publication {
        private final FileParseProcessorContext context;
        private final String executionRef;
        private final List<Long> created = new ArrayList<>();
        private long remaining = MAX_OUTPUT_BYTES;

        private Publication(FileParseProcessorContext context) {
            this.context = context;
            this.executionRef = FileParsePdfLayoutEvidence.executionRef(context.stageReceiptId());
        }

        private FileParseArtifact store(FileParseArtifactRole role, FileParseArtifact page, JsonNode body,
                Map<String, Object> summary, String key) {
            byte[] bytes = mapper.writeValueAsBytes(body);
            if (bytes.length > remaining) throw invalid("FILE_PARSE_PDF_LAYOUT_OUTPUT_LIMIT");
            remaining -= bytes.length;
            String digest = FileParseContentDigests.sha256Hex(bytes);
            var stored = files.storeArtifact(new StoreFileParseArtifactCommand(context.tenantId(), context.sourceAppId(),
                    context.requestId(), role, JSON, bytes, "pdf-layout:" + context.stageReceiptId() + ":" + role + ":" + key + ":" + digest));
            if (!JSON.equals(stored.contentType()) || !digest.equals(stored.checksumSha256()) || stored.sizeBytes() != bytes.length)
                throw invalid("FILE_PARSE_PDF_LAYOUT_ARTIFACT_INVALID");
            var artifact = context.requireWorkspaceWriter().addArtifact(new FileParseArtifactWrite(context.tenantId(), context.sourceAppId(),
                    context.requestId(), page == null ? null : page.inputItemId(), context.stageReceiptId(), role, stored.fileCode(),
                    JSON, stored.sizeBytes(), stored.checksumSha256(), page == null ? null : page.pageIndex(),
                    page == null ? null : page.pageLabel(), null, null, false, true, summary, "SYSTEM", null, executionRef));
            created.add(artifact.artifactId());
            return artifact;
        }

        private void relate(FileParseArtifact source, FileParseArtifact derived, int order) {
            context.requireWorkspaceWriter().addArtifactRelation(new FileParseArtifactRelationWrite(context.tenantId(),
                    context.sourceAppId(), context.requestId(), source.artifactId(), derived.artifactId(),
                    FileParseArtifactRelationType.EVIDENCE_OF, order, "SYSTEM", null, executionRef));
        }
    }
}
