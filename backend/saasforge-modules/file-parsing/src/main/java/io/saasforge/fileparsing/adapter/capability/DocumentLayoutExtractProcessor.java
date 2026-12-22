package io.saasforge.fileparsing.adapter.capability;

import io.saasforge.fileparsing.core.layout.LayoutFieldExtractionEngine;
import io.saasforge.fileparsing.core.stage.FileParseExecutionTarget;
import io.saasforge.fileparsing.core.stage.FileParseProcessorContext;
import io.saasforge.fileparsing.core.stage.FileParseProcessorDescriptor;
import io.saasforge.fileparsing.core.stage.FileParseProcessorResult;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.stage.FileParseStageExecutionException;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;
import io.saasforge.fileparsing.port.FileParseStageProcessor;
import io.saasforge.ocr.domain.OcrLayout;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

import java.util.List;
import java.util.Objects;
import java.util.Set;

/** OCR-backed spatial extraction; editable candidate data never supplies source artifact identity. */
public final class DocumentLayoutExtractProcessor implements FileParseStageProcessor, io.saasforge.fileparsing.port.FileParseDiagnosticPublisher {
    private final DocumentOcrExtractProcessor ocr;
    private final LayoutFieldExtractionEngine engine;
    private final ObjectMapper mapper;

    public DocumentLayoutExtractProcessor(DocumentOcrExtractProcessor ocr, LayoutFieldExtractionEngine engine, ObjectMapper mapper) {
        this.ocr = Objects.requireNonNull(ocr);
        this.engine = Objects.requireNonNull(engine);
        this.mapper = Objects.requireNonNull(mapper);
    }

    @Override public String processorCode() { return "document.layout-extract"; }
    @Override public String processorVersion() { return "2"; }
    @Override public FileParseStageCode stageCode() { return FileParseStageCode.EXTRACT; }
    @Override public Set<FileParseExecutionTarget> allowedTargets() { return Set.of(FileParseExecutionTarget.IN_PROCESS); }
    @Override public boolean skippable() { return false; }
    @Override public long maximumInputBytes() { return ocr.maximumInputBytes(); }
    @Override public long maximumOutputBytes() { return ocr.maximumOutputBytes(); }

    @Override
    public FileParseProcessorDescriptor descriptor() {
        ObjectNode schema = (ObjectNode) ocr.descriptor().safeParameterSchema().deepCopy();
        ObjectNode layoutRules = ((ObjectNode) schema.path("properties")).putObject("layoutRules").put("type", "object");
        layoutRules.putObject("properties").putObject("version").put("const", "v2");
        layoutRules.putArray("required").add("version");
        schema.putArray("required").add("layoutRules");
        return FileParseProcessorDescriptor.builder(processorCode(), processorVersion(), stageCode())
                .supportedTargets(allowedTargets()).inputRoles(Set.of(FileParseArtifactRole.PREPROCESS_PAGE))
                .contentFailures(Set.of(io.saasforge.fileparsing.core.quality.FileParseContentFailureReason.FIELD_MISSING,
                        io.saasforge.fileparsing.core.quality.FileParseContentFailureReason.AMBIGUOUS_LAYOUT))
                .outputRoles(Set.of(FileParseArtifactRole.OCR_RAW, FileParseArtifactRole.EXTRACTED_JSON, FileParseArtifactRole.EVIDENCE))
                .safeParameters(schema).build();
    }

    @Override
    public FileParseProcessorResult execute(FileParseProcessorContext context) {
        JsonNode rules = mapper.valueToTree(context.safeParameters().get("layoutRules"));
        var validation = engine.extract(new OcrLayout(1, "validation", List.of()), rules);
        if (validation.issues().stream().anyMatch(issue -> "INVALID_RULES".equals(issue.code()) || "BUDGET_EXCEEDED".equals(issue.code()))) {
            throw blocked("FILE_PARSE_LAYOUT_RULES_INVALID");
        }
        context.requireWorkspace();
        var diagnostics = new io.saasforge.fileparsing.core.layout.LayoutDiagnostics.Session();
        return ocr.execute(context, page -> mapPage(page, rules, diagnostics));
    }

    private DocumentOcrExtractProcessor.MappedPage mapPage(DocumentOcrExtractProcessor.OcrPageResult page, JsonNode rules,
            io.saasforge.fileparsing.core.layout.LayoutDiagnostics.Session diagnostics) {
        if (page.result().layout() == null) throw blocked("FILE_PARSE_LAYOUT_UNAVAILABLE");
        if (page.result().nativeEvidence() == null) throw blocked("FILE_PARSE_LAYOUT_NATIVE_EVIDENCE_UNAVAILABLE");
        var result = engine.extract(page.result().layout(), rules, diagnostics);
        if (result.issues().stream().anyMatch(LayoutFieldExtractionEngine.Issue::blocking)) {
            String code = "FILE_PARSE_LAYOUT_" + LayoutContentFailures.primaryIssue(result.issues()).code();
            var failure = LayoutContentFailures.classify(page, result.issues(), code, mapper);
            io.saasforge.fileparsing.core.layout.FileParseSavedOcrProjection.Result saved;
            try { saved = new io.saasforge.fileparsing.core.layout.FileParseSavedOcrProjection(mapper)
                    .project(page.result(), page.sourceArtifact(), page.rawArtifact().artifactId(), result); }
            catch (IllegalArgumentException invalid) { throw blocked(failure.isEmpty() ? code : invalid.getMessage()); }
            var pending = List.of(new io.saasforge.fileparsing.core.layout.FileParsePendingLayoutDiagnostic(
                    page.sourceArtifact().artifactId(), page.rawArtifact().artifactId(), mapper.valueToTree(saved.diagnostics())));
            if (failure.isPresent()) throw failure.get().withDiagnostics(pending);
            throw new io.saasforge.fileparsing.core.layout.FileParseLayoutDiagnosticException(code,pending);
        }
        try {
            var saved = new io.saasforge.fileparsing.core.layout.FileParseSavedOcrProjection(mapper)
                    .project(page.result(), page.sourceArtifact(), page.rawArtifact().artifactId(), result);
            return new DocumentOcrExtractProcessor.MappedPage(saved.value(), saved.evidence(), saved.diagnostics());
        } catch (IllegalArgumentException invalid) {
            throw blocked(invalid.getMessage());
        }
    }

    @Override public List<Long> publishDiagnostics(FileParseProcessorContext context,
            List<io.saasforge.fileparsing.core.layout.FileParsePendingLayoutDiagnostic> diagnostics) {
        return ocr.publishDiagnostics(context, diagnostics);
    }

    private static FileParseStageExecutionException blocked(String code) {
        return new FileParseStageExecutionException(code, false, new IllegalArgumentException("Layout extraction cannot produce an accepted candidate"));
    }
}
